package com.dts.content_builder.adminrelease;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Bundled BE02 consumer preparation with durable status, idempotence and guarded retry.
 * POST prepare NEVER publishes a bank, changes current pointers or learner tables.
 */
@Service
public class ReleasePracticeSyncService {
    public record SyncStatus(UUID releaseId,String bankVersion,String releaseStatus,
        String consumerStatus,String snapshotSha256,String consumerVersion,
        boolean checksumVerified,String lastErrorCode,boolean canActivate) {}
    private record Candidate(UUID id,String type,String bankVersion,String releaseStatus,
        String expectedSha,String manifestSha,String snapshotText,String consumerStatus,
        String receivedVersion,boolean verified,java.sql.Timestamp lastAttempt,String lastError) {}
    private final JdbcTemplate jdbc;
    private final ReleaseAccess access;
    private final ReleaseReconciliationService reconciliation;
    private final ReleaseMediaProofLedger proofs;
    private final ReleasePracticeGateway gateway;
    private final TransactionTemplate tx;
    public ReleasePracticeSyncService(JdbcTemplate jdbc,ReleaseAccess access,
        ReleaseReconciliationService reconciliation,ReleaseMediaProofLedger proofs,
        ReleasePracticeGateway gateway,PlatformTransactionManager manager) {
        this.jdbc=jdbc;this.access=access;this.reconciliation=reconciliation;
        this.proofs=proofs;this.gateway=gateway;this.tx=new TransactionTemplate(manager);
    }
    private Candidate candidate(UUID id,boolean lock) {
        List<Candidate> rows=jdbc.query("""
            SELECT r.release_id,r.release_type,r.resource_id,r.release_status,
                   e.snapshot_sha256,e.declared_manifest_sha256,e.snapshot::text,
                   c.status AS consumer_status,c.received_version,c.checksum_verified,c.last_attempt_at,r.last_error_code
              FROM admin_content_releases r
              JOIN admin_release_snapshot_evidence e ON e.release_id=r.release_id
              JOIN admin_release_consumers c ON c.release_id=r.release_id AND c.consumer='PRACTICE'
             WHERE r.release_id=?
            """+(lock?" FOR UPDATE OF r,c":""),
            (r,i)->new Candidate(r.getObject(1,UUID.class),r.getString(2),r.getString(3),
                r.getString(4),r.getString(5),r.getString(6),r.getString(7),
                r.getString(8),r.getString(9),r.getBoolean(10),r.getTimestamp(11),r.getString(12)),id);
        if(rows.size()!=1)throw ReleaseException.notFound();
        Candidate row=rows.get(0);
        if(!"SIMULATION_BANK".equals(row.type()))throw ReleaseException.incomplete();
        if(row.snapshotText()==null || row.snapshotText().length()>16*1024*1024 ||
           !row.expectedSha().equals(ReleaseManifestEvidenceRules.sha256(row.snapshotText())))
           throw ReleaseException.versionConflict();
        return row;
    }
    private static void validStatus(Candidate row) {
        if(!List.of("CREATED","FAILED","DISTRIBUTING","READY").contains(row.releaseStatus()))
            throw ReleaseException.incomplete();
    }
    private boolean coverage(Candidate row) {
        return proofs.coverage(row.id(),row.expectedSha(),row.snapshotText()).complete();
    }
    private void requireApproved(UUID id,Candidate row) {
        var report=reconciliation.reconcile(id);
        if(!report.contentApproved() || !report.mediaStorageVerified() || !coverage(row))
            throw ReleaseException.incomplete();
    }
    private void audit(UUID id,UUID actor,String action,String outcome,String code) {
        String trace=MDC.get("traceId");
        if(trace!=null && trace.length()>128)trace=trace.substring(0,128);
        jdbc.update("INSERT INTO admin_release_audit(release_id,actor_id,action,outcome,reason_code,request_id) VALUES(?,?,?,?,?,?)",
            id,actor,action,outcome,code,trace);
    }
    private static void validateAck(Candidate row,ReleasePracticeGateway.Ack ack) {
        if(ack==null || !row.id().equals(ack.releaseId()) ||
           !row.bankVersion().equals(ack.bankVersion()) ||
           !row.expectedSha().equals(ack.snapshotSha256()) ||
           !row.manifestSha().equals(ack.manifestSha256()) ||
           !"PREPARED".equals(ack.status()) || !ack.checksumVerified())
            throw ReleaseException.versionConflict();
    }
    public SyncStatus status(UUID releaseId) {
        access.require("content-releases:read");access.require("simulation-scenarios:publish");
        if(releaseId==null)throw ReleaseException.invalid("releaseId required");
        Candidate row=tx.execute(t->candidate(releaseId,false));
        return view(row);
    }
    private static SyncStatus view(Candidate c) {
        return new SyncStatus(c.id(),c.bankVersion(),c.releaseStatus(),c.consumerStatus(),
            c.expectedSha(),c.receivedVersion(),c.verified(),c.lastError(),false);
    }
    public SyncStatus prepare(UUID id) {
        UUID actor=access.require("content-releases:update");
        access.require("content-releases:read");access.require("simulation-scenarios:publish");
        if(id==null) throw ReleaseException.invalid("releaseId required");
        Candidate reserved=tx.execute(t->{
            Candidate row=candidate(id,true);validStatus(row);
            if("READY".equals(row.releaseStatus()) && "PREPARED".equals(row.consumerStatus()) &&
               row.verified() && row.bankVersion().equals(row.receivedVersion()))return row;
            if("PREPARING".equals(row.consumerStatus()) && row.lastAttempt()!=null &&
               row.lastAttempt().toInstant().isAfter(Instant.now().minusSeconds(90)))
               throw ReleaseException.incomplete();
            requireApproved(id,row);
            jdbc.update("UPDATE admin_content_releases SET release_status='DISTRIBUTING',last_error_code=NULL WHERE release_id=?",id);
            jdbc.update("UPDATE admin_release_consumers SET status='PREPARING',last_attempt_at=clock_timestamp(),"+
                "last_error_code=NULL WHERE release_id=? AND consumer='PRACTICE'",id);
            audit(id,actor,"PREPARE","SUCCESS",null);
            return row;
        });
        if("READY".equals(reserved.releaseStatus()) && "PREPARED".equals(reserved.consumerStatus()) && reserved.verified())
            return view(reserved);
        try {
            var ack=gateway.prepare(new ReleasePracticeGateway.Prepare(id,reserved.bankVersion(),
                reserved.expectedSha(),reserved.manifestSha(),reserved.snapshotText()));
            validateAck(reserved,ack);
            return tx.execute(t->{
                Candidate fresh=candidate(id,true);
                if(!fresh.expectedSha().equals(reserved.expectedSha()) || !fresh.bankVersion().equals(reserved.bankVersion()))
                    throw ReleaseException.versionConflict();
                if(!coverage(fresh)) throw ReleaseException.incomplete();
                // Source review is immutable; do not let a revoked metadata revision sneak in on retry.
                var report=reconciliation.reconcile(id);
                if(!report.contentApproved())throw ReleaseException.notApproved();
                jdbc.update("UPDATE admin_release_consumers SET status='PREPARED',received_version=?,"+
                    "checksum_verified=true,synced_at=clock_timestamp(),last_error_code=NULL WHERE release_id=? AND consumer='PRACTICE'",
                    reserved.bankVersion(),id);
                jdbc.update("UPDATE admin_content_releases SET release_status='READY',validation_status='PASSED',"+
                    "bank_version=?,source_checksum=?,manifest_checksum=?,last_error_code=NULL WHERE release_id=?",
                    reserved.bankVersion(),reserved.expectedSha(),reserved.manifestSha(),id);
                audit(id,actor,"ACK_PREPARED","SUCCESS",null);
                return view(candidate(id,false));
            });
        } catch(RuntimeException ex) {
            tx.executeWithoutResult(t->{
                Candidate fresh=candidate(id,true);
                if("DISTRIBUTING".equals(fresh.releaseStatus()) && "PREPARING".equals(fresh.consumerStatus())) {
                    jdbc.update("UPDATE admin_release_consumers SET status='FAILED',last_error_code='SYNC_FAILED' WHERE release_id=? AND consumer='PRACTICE'",id);
                    jdbc.update("UPDATE admin_content_releases SET release_status='FAILED',last_error_code='SYNC_FAILED' WHERE release_id=?",id);
                    audit(id,actor,"PREPARE","FAILED","SYNC_FAILED");
                }
            });
            throw ex;
        }
    }
}
