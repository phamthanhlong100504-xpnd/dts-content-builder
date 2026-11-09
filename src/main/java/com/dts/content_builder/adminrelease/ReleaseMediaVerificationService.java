package com.dts.content_builder.adminrelease;

import static com.dts.content_builder.adminrelease.ReleaseMediaVerificationModel.*;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Real media bytes are checked by dts-media under a revalidated Admin JWT.
 * Expected IDs/usages come ONLY from the server's frozen approved snapshot.
 * Proofs are append-only and bound to release + exact snapshot SHA256.
 * Never writes a learner bank, release READY/ACTIVE, or consumer state.
 */
@Service
public class ReleaseMediaVerificationService {
    private final JdbcTemplate jdbc;
    private final ReleaseAccess access;
    private final ReleaseReconciliationService reconciliation;
    private final ReleaseMediaProofLedger ledger;
    private final MediaProofGateway gateway;
    private final TransactionTemplate transaction;

    public ReleaseMediaVerificationService(JdbcTemplate jdbc,ReleaseAccess access,
        ReleaseReconciliationService reconciliation,ReleaseMediaProofLedger ledger,
        MediaProofGateway gateway,PlatformTransactionManager transactionManager) {
        this.jdbc=jdbc;this.access=access;this.reconciliation=reconciliation;
        this.ledger=ledger;this.gateway=gateway;
        this.transaction=new TransactionTemplate(transactionManager);
    }
    private record Snapshot(String sha,String json) {}
    private Snapshot snapshot(UUID releaseId) {
        List<Snapshot> rows=jdbc.query("""
            SELECT snapshot_sha256,snapshot::text FROM admin_release_snapshot_evidence
             WHERE release_id=?
            """,(r,i)->new Snapshot(r.getString(1),r.getString(2)),releaseId);
        if(rows.size()!=1 || rows.get(0).sha()==null) throw ReleaseException.incomplete();
        return rows.get(0);
    }
    private static void requireBearer(String token) {
        if(token==null || !token.startsWith("Bearer ") || token.length()>8192 ||
           token.length()<24 || token.indexOf('\n')>=0 || token.indexOf('\r')>=0)
            throw ReleaseException.denied();
    }
    private Status status(UUID releaseId,Snapshot snap,boolean approved) {
        ReleaseMediaProofLedger.Coverage coverage=ledger.coverage(releaseId,snap.sha(),snap.json());
        // Approval and byte proof are separate from Practice ACK; canPublish is always false.
        boolean verified=approved && coverage.complete();
        return new Status(releaseId,snap.sha(),coverage.expected(),coverage.verified(),
            coverage.pending(),verified,false,false,coverage.pendingIds());
    }
    public Status inspect(UUID releaseId) {
        access.require("content-releases:read");
        access.require("simulation-scenarios:publish");
        if(releaseId==null) throw ReleaseException.invalid("releaseId required");
        var r=reconciliation.reconcile(releaseId);
        return status(releaseId,snapshot(releaseId),r.contentApproved());
    }
    public Batch verifyBatch(UUID releaseId,int limit,String bearerToken) {
        UUID actor=access.require("content-releases:update");
        access.require("content-releases:read");
        access.require("simulation-scenarios:publish");
        requireBearer(bearerToken);
        if(releaseId==null || limit<1 || limit>4)
            throw ReleaseException.invalid("Batch size must be 1 to 4");
        var approval=reconciliation.reconcile(releaseId);
        if(!approval.contentApproved()) throw ReleaseException.notApproved();
        Snapshot snap=snapshot(releaseId);
        // A fresh approved review and exact stored SHA bind the asset set to this release.
        Map<UUID,String> expected=ledger.inventory(snap.json());
        var coverage=ledger.coverage(releaseId,snap.sha(),snap.json());
        int attempted=0,recorded=0,rejected=0;
        List<String> blockers=new ArrayList<>();
        for(UUID id:coverage.pendingIds()) {
            if(attempted>=limit)break;
            attempted++;
            MediaProofGateway.Proof proof;
            try {proof=gateway.verify(id,bearerToken);}
            catch(ReleaseException ex) {rejected++;if(!blockers.contains("MEDIA_PROOF_REMOTE_UNAVAILABLE"))
                blockers.add("MEDIA_PROOF_REMOTE_UNAVAILABLE");continue;}
            String expectedKind=expected.get(id);
            Instant now=Instant.now();
            boolean valid=proof!=null && id.equals(proof.mediaId()) && proof.verified() &&
                expectedKind.equals(proof.targetType()) && proof.sha256()!=null &&
                proof.sha256().matches("[0-9a-f]{64}") && proof.sizeBytes()>=12 &&
                proof.verifiedAt()!=null &&
                !proof.verifiedAt().isAfter(now.plus(Duration.ofMinutes(5))) &&
                !proof.verifiedAt().isBefore(now.minus(Duration.ofMinutes(15)));
            if(!valid) {rejected++;if(!blockers.contains("MEDIA_BYTES_OR_SCOPE_UNVERIFIED"))
                blockers.add("MEDIA_BYTES_OR_SCOPE_UNVERIFIED");continue;}
            // Never hold an open PostgreSQL transaction while downloading a MinIO object.
            Boolean inserted=transaction.execute(tx->{
                var check=reconciliation.reconcile(releaseId);
                if(!check.contentApproved()) throw ReleaseException.notApproved();
                Snapshot latest=snapshot(releaseId);
                if(!snap.sha().equals(latest.sha()) ||
                   !ReleaseManifestEvidenceRules.sha256(latest.json()).equals(snap.sha()))
                    throw ReleaseException.versionConflict();
                String trace=MDC.get("traceId");
                if(trace!=null && trace.length()>128)trace=trace.substring(0,128);
                jdbc.update("""
                    INSERT INTO admin_release_media_object_proofs
                    (release_id,media_id,media_usage,snapshot_sha256,verified_sha256,
                     verified_size_bytes,object_verified_at,checked_by)
                    VALUES (?,?,?,?,?,?,?,?)
                    """,releaseId,id,expectedKind,snap.sha(),proof.sha256(),proof.sizeBytes(),
                    Timestamp.from(proof.verifiedAt()),actor);
                jdbc.update("""
                    INSERT INTO admin_release_audit(release_id,actor_id,action,outcome,reason_code,request_id)
                    VALUES (?,?,'MEDIA_PROOF','SUCCESS','OBJECT_HASH_MATCHED',?)
                    """,releaseId,actor,trace);
                return true;
            });
            if(Boolean.TRUE.equals(inserted))recorded++;
        }
        Status status=status(releaseId,snap,reconciliation.reconcile(releaseId).contentApproved());
        if(!status.mediaStorageVerified()) blockers.add("MEDIA_PROOF_COVERAGE_INCOMPLETE");
        blockers.add("PRACTICE_CONSUMER_NOT_PREPARED_OR_ACKNOWLEDGED");
        return new Batch(releaseId,attempted,recorded,rejected,status,List.copyOf(blockers));
    }
}
