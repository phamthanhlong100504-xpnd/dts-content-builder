package com.dts.content_builder.adminrevision;

import static com.dts.content_builder.adminrevision.RevisionModel.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RevisionService {
    private final JdbcTemplate jdbc;
    private final RevisionAccess access;
    public RevisionService(JdbcTemplate jdbc, RevisionAccess access) { this.jdbc = jdbc; this.access = access; }
    private static UUID uuid(ResultSet rs,String key) throws SQLException { return rs.getObject(key,UUID.class); }
    private static Instant instant(ResultSet rs,String key) throws SQLException {
        var t=rs.getTimestamp(key); return t==null?null:t.toInstant();
    }
    private static Revision row(ResultSet rs,int i) throws SQLException {
        long v=rs.getLong("validation_revision"); Long validated=rs.wasNull()?null:v;
        return new Revision(uuid(rs,"version_id"),rs.getString("resource_type"),rs.getString("resource_id"),
            rs.getLong("version_number"),rs.getLong("revision"),rs.getString("status"),rs.getString("change_impact"),
            uuid(rs,"source_version_id"),new DraftMetadata(rs.getString("title"),rs.getString("description"),rs.getString("note")),
            validated,uuid(rs,"created_by"),instant(rs,"created_at"),uuid(rs,"updated_by"),instant(rs,"updated_at"),
            uuid(rs,"approved_by"),instant(rs,"approved_at"),uuid(rs,"published_by"),instant(rs,"published_at"));
    }
    private static Audit auditRow(ResultSet rs,int i) throws SQLException {
        return new Audit(uuid(rs,"audit_id"),uuid(rs,"actor_id"),rs.getString("action"),
           rs.getString("resource_type"),rs.getString("resource_id"),uuid(rs,"version_id"),
           instant(rs,"occurred_at"),rs.getString("reason"),rs.getString("request_id"),rs.getString("result"));
    }
    private static String trim(String s,int max,String name) {
        if (s==null || s.isBlank() || s.length()>max) throw RevisionException.invalid(name+" is required (max "+max+")");
        return s.trim();
    }
    private static DraftMetadata safeContent(DraftMetadata c) {
        if(c==null) throw RevisionException.invalid("Typed draft metadata required");
        String title=trim(c.title(),200,"title");
        if(c.description()!=null && c.description().length()>10000) throw RevisionException.invalid("description too long");
        if(c.note()!=null && c.note().length()>2000) throw RevisionException.invalid("note too long");
        return new DraftMetadata(title,c.description()==null?"":c.description(),c.note()==null?"":c.note());
    }
    private static String impact(String s) {
        if(!List.of("EDITORIAL","SCORING","POLICY").contains(s)) throw RevisionException.invalid("Unsupported changeImpact");
        return s;
    }
    private static int pageSize(int size) { if(size<1||size>100) throw RevisionException.invalid("size must be 1..100");return size; }
    private Revision getForUpdate(UUID id) {
        return jdbc.query("SELECT * FROM admin_content_revisions WHERE version_id=? FOR UPDATE",RevisionService::row,id)
            .stream().findFirst().orElseThrow(RevisionException::notFound);
    }
    public Revision get(UUID id) {
        Revision r = jdbc.query("SELECT * FROM admin_content_revisions WHERE version_id=?",RevisionService::row,id)
            .stream().findFirst().orElseThrow(RevisionException::notFound);
        access.require(r.resourceType(),"read"); return r;
    }
    public Page<Revision> list(String resourceType,String resourceId,String status,int page,int size) {
        String type=trim(resourceType,64,"resourceType"); access.require(type,"read");
        if(page<0) throw RevisionException.invalid("page must be >= 0"); pageSize(size);
        String key=resourceId==null?null:trim(resourceId,128,"resourceId");
        if(status!=null && !List.of("DRAFT","IN_REVIEW","APPROVED","PUBLISHED","ARCHIVED").contains(status)) throw RevisionException.invalid("Invalid status");
        StringBuilder where=new StringBuilder(" WHERE resource_type=?");
        List<Object> params=new ArrayList<>();params.add(type);
        if(key!=null){where.append(" AND resource_id=?");params.add(key);}
        if(status!=null){where.append(" AND status=?");params.add(status);}
        Long total=jdbc.queryForObject("SELECT COUNT(*) FROM admin_content_revisions"+where,Long.class,params.toArray());
        List<Object> limited=new ArrayList<>(params); limited.add(size); limited.add((long)page*size);
        List<Revision> content=jdbc.query("SELECT * FROM admin_content_revisions"+where+
           " ORDER BY updated_at DESC, version_id DESC LIMIT ? OFFSET ?",RevisionService::row,limited.toArray());
        return new PageImpl<>(content,PageRequest.of(page,size),total==null?0:total);
    }
    private void journal(UUID actor,String action,Revision rev,String reason) {
        String safe=reason==null?null:reason.trim();
        if(safe!=null && safe.length()>500) throw RevisionException.invalid("reason too long");
        String trace=MDC.get("traceId");
        if(trace!=null && trace.length()>128) trace=trace.substring(0,128);
        jdbc.update("INSERT INTO admin_revision_audit(actor_id,action,resource_type,resource_id,version_id,reason,request_id,result) VALUES (?,?,?,?,?,?,?,'SUCCESS')",
            actor,action,rev.resourceType(),rev.resourceId(),rev.versionId(),safe,trace);
    }
    @Transactional
    public Revision create(CreateRequest request) {
        if(request==null) throw RevisionException.invalid("Request required");
        String type=trim(request.resourceType(),64,"resourceType");
        String key=trim(request.resourceId(),128,"resourceId");
        UUID actor=access.require(type,"create");
        String imp=impact(request.changeImpact());
        DraftMetadata data=safeContent(request.content());
        // Per-subject transactional advisory lock prevents duplicate version numbers during concurrent creates.
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext(?))", (org.springframework.jdbc.core.RowCallbackHandler) rs -> { },type+":"+key);
        UUID sourceId=request.sourceVersionId();
        if(sourceId!=null) {
            Revision old=getForUpdate(sourceId); access.require(old.resourceType(),"read");
            if(!old.resourceType().equals(type)||!old.resourceId().equals(key)) throw RevisionException.invalid("Source subject mismatch");
        }
        Long max=jdbc.queryForObject("SELECT COALESCE(MAX(version_number),0) FROM admin_content_revisions WHERE resource_type=? AND resource_id=?",Long.class,type,key);
        long number=(max==null?0:max)+1;
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO admin_content_revisions(version_id,resource_type,resource_id,version_number,change_impact,source_version_id,title,description,note,created_by,updated_by) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
            id,type,key,number,imp,sourceId,data.title(),data.description(),data.note(),actor,actor);
        Revision rev=getForUpdate(id);journal(actor,"CREATE",rev,null);return rev;
    }
    @Transactional
    public Revision save(UUID id,SaveRequest request) {
        if(request==null) throw RevisionException.invalid("Request required");
        Revision old=getForUpdate(id); UUID actor=access.require(old.resourceType(),"update");
        if(!"DRAFT".equals(old.status())||old.revision()!=request.expectedRevision()) throw RevisionException.conflict();
        DraftMetadata d=safeContent(request.content());
        jdbc.update("UPDATE admin_content_revisions SET title=?,description=?,note=?,revision=revision+1,validation_revision=NULL,updated_by=?,updated_at=clock_timestamp() WHERE version_id=?",
            d.title(),d.description(),d.note(),actor,id);
        Revision rev=getForUpdate(id);journal(actor,"UPDATE",rev,null);return rev;
    }
    @Transactional
    public Validation validate(UUID id,long expectedRevision) {
        Revision old=getForUpdate(id);UUID actor=access.require(old.resourceType(),"update");
        if(!"DRAFT".equals(old.status())||old.revision()!=expectedRevision) throw RevisionException.conflict();
        // This foundation validates metadata only, never question answer/scoring/bank integrity.
        var errors=new ArrayList<String>();
        if(old.content().title()==null || old.content().title().isBlank()) errors.add("title is required");
        if(errors.isEmpty()) jdbc.update("UPDATE admin_content_revisions SET validation_revision=? WHERE version_id=?",old.revision(),id);
        journal(actor,"VALIDATE",old,errors.isEmpty()?null:"metadata invalid");
        return new Validation(id,old.revision(),old.status(),errors.isEmpty(),Instant.now().toString(),errors);
    }
    @Transactional
    public Revision submit(UUID id,ActionRequest req) {
        if(req==null) throw RevisionException.invalid("Request required");
        Revision old=getForUpdate(id);UUID actor=access.require(old.resourceType(),"submit");
        if(!"DRAFT".equals(old.status())||old.revision()!=req.expectedRevision()||
           old.validationRevision()==null||old.validationRevision()!=old.revision()) throw RevisionException.conflict();
        jdbc.update("UPDATE admin_content_revisions SET status='IN_REVIEW',updated_by=?,updated_at=clock_timestamp() WHERE version_id=?",actor,id);
        Revision rev=getForUpdate(id);journal(actor,"SUBMIT",rev,req.reason());return rev;
    }
    @Transactional
    public Revision approve(UUID id,ActionRequest req) {
        if(req==null) throw RevisionException.invalid("Request required");
        Revision old=getForUpdate(id);UUID actor=access.require(old.resourceType(),"approve");
        if(!"IN_REVIEW".equals(old.status())||old.revision()!=req.expectedRevision()) throw RevisionException.conflict();
        // A different actor submitting the draft must not erase the identities of previous editors.
        if(!"EDITORIAL".equals(old.changeImpact())) {
            Long authorEdits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM admin_revision_audit WHERE version_id=? AND actor_id=? AND action IN ('CREATE','UPDATE')",
                Long.class, id, actor);
            if(actor.equals(old.createdBy()) || (authorEdits!=null && authorEdits>0))
                throw RevisionException.forbidden();
        }
        jdbc.update("UPDATE admin_content_revisions SET status='APPROVED',approved_by=?,approved_at=clock_timestamp(),updated_by=?,updated_at=clock_timestamp() WHERE version_id=?",
            actor,actor,id);
        Revision rev=getForUpdate(id);journal(actor,"APPROVE",rev,req.reason());return rev;
    }
    @Transactional
    public Revision reject(UUID id,ActionRequest req) {
        if(req==null) throw RevisionException.invalid("Request required");
        Revision old=getForUpdate(id);UUID actor=access.require(old.resourceType(),"approve");
        if(!"IN_REVIEW".equals(old.status())||old.revision()!=req.expectedRevision()) throw RevisionException.conflict();
        String reason=trim(req.reason(),500,"reason");
        jdbc.update("UPDATE admin_content_revisions SET status='DRAFT',validation_revision=NULL,revision=revision+1,updated_by=?,updated_at=clock_timestamp(),approved_by=NULL,approved_at=NULL WHERE version_id=?",
            actor,id);
        Revision rev=getForUpdate(id);journal(actor,"REJECT",rev,reason);return rev;
    }
    public Page<Audit> audit(String resourceType,String resourceId,String actorId,String action,
                             String result,String requestId,String from,String to,int page,int size) {
        access.audit();if(page<0) throw RevisionException.invalid("page must be >= 0");pageSize(size);
        StringBuilder where=new StringBuilder(" WHERE 1=1");List<Object> params=new ArrayList<>();
        if(resourceType!=null&&!resourceType.isBlank()){where.append(" AND resource_type=?");params.add(trim(resourceType,64,"resourceType"));}
        if(resourceId!=null&&!resourceId.isBlank()){where.append(" AND resource_id=?");params.add(trim(resourceId,128,"resourceId"));}
        if(actorId!=null&&!actorId.isBlank()){
            try{params.add(UUID.fromString(actorId));}catch(IllegalArgumentException ex){throw RevisionException.invalid("actor must be UUID");}
            where.append(" AND actor_id=?");
        }
        if(action!=null&&!action.isBlank()){where.append(" AND action=?");params.add(trim(action,32,"action"));}
        if(result!=null&&!result.isBlank()){
            if(!Set.of("SUCCESS","DENIED","FAILED").contains(result))throw RevisionException.invalid("Invalid result");
            where.append(" AND result=?");params.add(result);
        }
        if(requestId!=null&&!requestId.isBlank()){where.append(" AND request_id=?");params.add(trim(requestId,128,"requestId"));}
        if(from!=null&&!from.isBlank()){
            try{java.time.LocalDate.parse(from);}catch(Exception ex){throw RevisionException.invalid("Invalid from date");}
            where.append(" AND occurred_at >= (?::date::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')");params.add(from);
        }
        if(to!=null&&!to.isBlank()){
            try{java.time.LocalDate.parse(to);}catch(Exception ex){throw RevisionException.invalid("Invalid to date");}
            where.append(" AND occurred_at < ((?::date + INTERVAL '1 day') AT TIME ZONE 'Asia/Ho_Chi_Minh')");params.add(to);
        }
        if(from!=null&&to!=null&&!from.isBlank()&&!to.isBlank()&&from.compareTo(to)>0)throw RevisionException.invalid("from must not exceed to");
        Long total=jdbc.queryForObject("SELECT COUNT(*) FROM admin_revision_audit"+where,Long.class,params.toArray());
        List<Object> limited=new ArrayList<>(params);limited.add(size);limited.add((long)page*size);
        List<Audit> rows=jdbc.query("SELECT * FROM admin_revision_audit"+where+
            " ORDER BY occurred_at DESC,audit_id DESC LIMIT ? OFFSET ?",RevisionService::auditRow,limited.toArray());
        return new PageImpl<>(rows,PageRequest.of(page,size),total==null?0:total);
    }
    public Audit auditDetail(UUID id) {
        access.audit();return jdbc.query("SELECT * FROM admin_revision_audit WHERE audit_id=?",RevisionService::auditRow,id)
            .stream().findFirst().orElseThrow(RevisionException::notFound);
    }
}
