package com.dts.content_builder.adminrelease;

import static com.dts.content_builder.adminrelease.ReleaseModel.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stores immutable release intent only. No publishing, sync, migration, or learner content writes. */
@Service
public class ReleaseService {
    private final JdbcTemplate jdbc;
    private final ReleaseAccess access;
    public ReleaseService(JdbcTemplate jdbc, ReleaseAccess access) {this.jdbc=jdbc;this.access=access;}
    private static UUID uuid(ResultSet r,String col) throws SQLException {return r.getObject(col, UUID.class);}
    private static Instant ts(ResultSet r,String col) throws SQLException {
        Timestamp stamp=r.getTimestamp(col);return stamp==null?null:stamp.toInstant();
    }
    private static Audit mapAudit(ResultSet r,int i) throws SQLException {
        return new Audit(uuid(r,"audit_id"),uuid(r,"release_id"),uuid(r,"actor_id"),r.getString("action"),
            r.getString("outcome"),r.getString("reason_code"),r.getString("request_id"),ts(r,"occurred_at"));
    }
    private List<Consumer> consumers(UUID id) {
        return jdbc.query("SELECT * FROM admin_release_consumers WHERE release_id=? ORDER BY consumer",
            (r,i)->new Consumer(r.getString("consumer"),r.getString("status"),r.getString("received_version"),
                r.getBoolean("checksum_verified"),ts(r,"last_attempt_at"),r.getString("last_error_code"),
                ts(r,"synced_at")),id);
    }
    private Release mapRelease(ResultSet r,int i) throws SQLException {
        UUID id=uuid(r,"release_id");
        return new Release(id,r.getString("release_type"),uuid(r,"source_version_id"),
            r.getLong("source_revision"),r.getString("resource_type"),r.getString("resource_id"),
            r.getString("bank_version"),r.getString("policy_version"),r.getString("source_checksum"),
            r.getString("manifest_checksum"),r.getString("validation_status"),r.getString("release_status"),
            uuid(r,"created_by"),uuid(r,"approved_by"),uuid(r,"published_by"),ts(r,"created_at"),
            ts(r,"published_at"),ts(r,"activated_at"),r.getString("last_error_code"),consumers(id));
    }
    private Release read(UUID id) {
        return jdbc.query("SELECT * FROM admin_content_releases WHERE release_id=?",this::mapRelease,id)
            .stream().findFirst().orElseThrow(ReleaseException::notFound);
    }
    @Transactional(readOnly=true)
    public Release detail(UUID id) {access.require("content-releases:read");return read(id);}
    @Transactional(readOnly=true)
    public List<Release> list(int limit) {
        access.require("content-releases:read");
        if(limit<1 || limit>100) throw ReleaseException.invalid("limit must be 1..100");
        return jdbc.query("SELECT * FROM admin_content_releases ORDER BY created_at DESC,release_id DESC LIMIT ?",
            this::mapRelease,limit);
    }
    @Transactional(readOnly=true)
    public List<Audit> audit(UUID releaseId) {
        access.require("content-releases:audit");
        // Never reveal existence of another release without the read grant.
        access.require("content-releases:read");
        read(releaseId);
        return jdbc.query("SELECT * FROM admin_release_audit WHERE release_id=? ORDER BY occurred_at DESC,audit_id DESC LIMIT 200",
            ReleaseService::mapAudit,releaseId);
    }
    @Transactional
    public Release create(CreateRelease request) {
        if(request==null || request.approvedVersionId()==null || request.expectedRevision()<1)
            throw ReleaseException.invalid("approvedVersionId and expectedRevision are required");
        String resourceType=ResourceMapping.resource(request.releaseType());
        UUID actor=access.forCreation(resourceType);
        // Existing ADM01 revision row is locked during source-status check and insert.
        // Release payload remains unbound; never treat this metadata as a verified bank manifest.
        List<ApprovedSource> sources=jdbc.query(
            "SELECT version_id,revision,resource_type,resource_id,status,approved_by " +
            "FROM admin_content_revisions WHERE version_id=? FOR SHARE",
            (r,i)->new ApprovedSource(uuid(r,"version_id"),r.getLong("revision"),r.getString("resource_type"),
                r.getString("resource_id"),r.getString("status"),uuid(r,"approved_by")),request.approvedVersionId());
        if(sources.isEmpty()) throw ReleaseException.notFound();
        ApprovedSource source=sources.get(0);
        if(!"APPROVED".equals(source.status) || source.revision!=request.expectedRevision() ||
            source.approvedBy==null || !resourceType.equals(source.resourceType))
            throw ReleaseException.notApproved();
        // Serialized by version id; same releaseType+sourceVersion must remain one durable release.
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext(?))",
            (org.springframework.jdbc.core.RowCallbackHandler) r->{},request.releaseType()+":"+request.approvedVersionId());
        List<UUID> existing=jdbc.query("SELECT release_id FROM admin_content_releases WHERE release_type=? AND source_version_id=?",
            (r,i)->uuid(r,"release_id"),request.releaseType(),request.approvedVersionId());
        if(!existing.isEmpty()) return read(existing.get(0));
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO admin_content_releases (release_id,release_type,source_version_id,source_revision,resource_type,resource_id,created_by,approved_by) VALUES (?,?,?,?,?,?,?,?)",
            id,request.releaseType(),source.versionId,source.revision,source.resourceType,source.resourceId,actor,source.approvedBy);
        if(ResourceMapping.needsPractice(request.releaseType()))
            jdbc.update("INSERT INTO admin_release_consumers(release_id,consumer,status) VALUES (?,'PRACTICE','PENDING')",id);
        String trace=MDC.get("traceId");
        if(trace!=null && trace.length()>128) trace=trace.substring(0,128);
        jdbc.update("INSERT INTO admin_release_audit(release_id,actor_id,action,outcome,request_id) VALUES (?,?,'CREATE','SUCCESS',?)",
            id,actor,trace);
        return read(id);
    }
    /** Contract guard: neither validate nor publish is exposed until real payload validators exist. */
    static void requireValidatedManifest(boolean verified) {
        if(!verified) throw ReleaseException.incomplete();
    }
    private record ApprovedSource(UUID versionId,long revision,String resourceType,String resourceId,String status,UUID approvedBy) {}
}
