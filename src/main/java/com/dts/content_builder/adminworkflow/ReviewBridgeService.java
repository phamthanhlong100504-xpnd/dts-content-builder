package com.dts.content_builder.adminworkflow;

import static com.dts.content_builder.adminworkflow.ReviewBridgeModel.*;
import com.dts.content_builder.adminrevision.RevisionModel;
import com.dts.content_builder.admincontent.AdminContentReviewValidator;
import com.dts.content_builder.adminrevision.RevisionService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * BE03 -> BE01: bind a validated, immutable real content snapshot to the existing
 * metadata review. BE02 -> Practice: deliberately fail closed until its independent
 * theory/sign/tip consumer protocol (including media and version pinning) exists.
 */
@Service
public class ReviewBridgeService {
    private final JdbcTemplate db;
    private final RevisionService revisions;
    private final ReviewBridgeAccess access;
    private final AdminContentReviewValidator editorValidator;
    public ReviewBridgeService(JdbcTemplate db,RevisionService revisions,ReviewBridgeAccess access,
                               AdminContentReviewValidator editorValidator){
        this.db=db;this.revisions=revisions;this.access=access;this.editorValidator=editorValidator;
    }
    private record Source(String resourceId,String state,long revision,Long validated,String payload,String impact){}
    private record Binding(UUID revisionId,String resourceType,String resourceId,String checksum,
                           long revision,long metadataRevision){}
    private static String digest(String payload){
        if(payload==null||payload.length()>16*1024*1024)throw ReviewBridgeException.conflict("Invalid or oversized frozen snapshot");
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception e){throw new IllegalStateException("SHA-256 unavailable",e);}
    }
    private Source source(String kind,UUID id,boolean lock){
        if(id==null)throw ReviewBridgeException.invalid("draftId required");
        if("OFFICIAL_BANK".equals(kind)){
            var rows=db.query("""
                SELECT target_bank_version,status,revision,validated_revision,
                  (SELECT COALESCE(jsonb_agg(payload ORDER BY source_question_id),'[]'::jsonb)::text
                   FROM admin_theory_bank_draft_questions WHERE draft_id=d.draft_id) AS frozen,
                  (SELECT COUNT(*) FROM admin_theory_bank_draft_questions WHERE draft_id=d.draft_id) AS n,
                  (SELECT CASE WHEN bool_or(change_impact='POLICY') THEN 'POLICY'
                    WHEN bool_or(change_impact='SCORING') THEN 'SCORING' ELSE 'EDITORIAL' END
                   FROM admin_theory_bank_draft_questions WHERE draft_id=d.draft_id) AS impact,
                  (SELECT COUNT(*) FROM admin_theory_bank_draft_questions
                   WHERE draft_id=d.draft_id AND change_impact<>'NONE') AS changes
                FROM admin_theory_bank_drafts d WHERE d.draft_id=?
                """+(lock?" FOR UPDATE OF d":""), (r,i)->{
                    if(r.getLong("n")!=600||r.getLong("changes")<1)
                        throw ReviewBridgeException.conflict("600-question snapshot missing or unchanged");
                    long checked=r.getLong("validated_revision"); Long v=r.wasNull()?null:checked;
                    return new Source(r.getString("target_bank_version"),r.getString("status"),r.getLong("revision"),v,
                        r.getString("frozen"),r.getString("impact"));
                },id);
            if(rows.isEmpty())throw ReviewBridgeException.missing();
            return rows.get(0);
        }
        var rows=db.query("""
            SELECT source_id,state,revision,last_validated_revision,
                draft_payload::text AS frozen,source_payload::text AS original
            FROM admin_editor_drafts WHERE draft_id=? AND content_kind=?
            """+(lock?" FOR UPDATE":""), (r,i)->{
                long checked=r.getLong("last_validated_revision");Long v=r.wasNull()?null:checked;
                String raw=r.getString("frozen"), old=r.getString("original");
                if(raw==null||raw.equals(old))throw ReviewBridgeException.conflict("No editorial changes to review");
                String impact=switch(kind){
                    case "CUSTOM_QUESTION"->"SCORING";
                    case "CHAPTER","LEARNING_PROGRAM","TRAFFIC_SIGN"->"POLICY";
                    default->"EDITORIAL";
                };
                return new Source(r.getObject("source_id",UUID.class).toString(),r.getString("state"),
                    r.getLong("revision"),v,raw,impact);
            },id,kind);
        if(rows.isEmpty())throw ReviewBridgeException.missing();
        return rows.get(0);
    }
    private static void requireValidated(Source s,long expected){
        if(!"DRAFT".equals(s.state())||s.revision()!=expected||s.validated()==null||s.validated()!=expected)
            throw ReviewBridgeException.conflict("Stale or unvalidated draft; run full existing validator first");
    }
    private static void requireRequest(Submit req){
        if(req==null||req.expectedRevision()<1||req.title()==null||req.title().isBlank()||req.title().length()>200||
           req.description()!=null&&req.description().length()>10000||
           req.reason()==null||req.reason().isBlank()||req.reason().length()>500)
            throw ReviewBridgeException.invalid("Expected revision, title and review reason required");
    }
    @Transactional
    public ReviewStatus submit(String kind,UUID draftId,Submit req){
        UUID actor=access.require(kind,"read","create","update","submit");
        requireRequest(req);
        Source src=source(kind,draftId,true);
        requireValidated(src,req.expectedRevision());
        // G2 stores last_validated_revision even on structural failure: the flag alone
        // is NOT evidence that the payload passed. Recheck its actual domain rules.
        if(!"OFFICIAL_BANK".equals(kind)){
            var errors=editorValidator.errors(kind,src.payload());
            if(!errors.isEmpty())throw ReviewBridgeException.conflict("Editorial structural validation failed: "+errors.get(0));
        }
        String hash=digest(src.payload());
        String resource=access.resource(kind);
        // The metadata approval alone cannot substitute for this frozen content digest.
        var rev=revisions.create(new RevisionModel.CreateRequest(resource,src.resourceId(),src.impact(),null,
            new RevisionModel.DraftMetadata(req.title().trim(),req.description()==null?"":req.description(),
                "BE03 source-bound review; immutable payload SHA256="+hash)));
        var validation=revisions.validate(rev.versionId(),rev.revision());
        if(!validation.valid())throw ReviewBridgeException.conflict("Metadata validation failed");
        var submitted=revisions.submit(rev.versionId(),new RevisionModel.ActionRequest(rev.revision(),req.reason()));
        long frozenRevision;
        if("OFFICIAL_BANK".equals(kind)){
            int changed=db.update("UPDATE admin_theory_bank_drafts SET status='IN_REVIEW',updated_by=?,updated_at=clock_timestamp() " +
                "WHERE draft_id=? AND status='DRAFT' AND revision=? AND validated_revision=?",
                actor,draftId,src.revision(),src.revision());
            if(changed!=1)throw ReviewBridgeException.conflict("Official draft changed before freeze");
            frozenRevision=src.revision();
        }else{
            int changed=db.update("UPDATE admin_editor_drafts SET state='IN_REVIEW',revision=revision+1,"+
                "last_validated_revision=revision+1,updated_by=?,updated_at=clock_timestamp() "+
                "WHERE draft_id=? AND content_kind=? AND state='DRAFT' AND revision=? AND last_validated_revision=?",
                actor,draftId,kind,src.revision(),src.revision());
            if(changed!=1)throw ReviewBridgeException.conflict("Editorial draft changed before freeze");
            frozenRevision=src.revision()+1;
        }
        db.update("INSERT INTO admin03_review_bindings(content_kind,draft_id,source_revision,revision_id,metadata_revision,resource_type,resource_id,frozen_sha256,created_by) "+
            "VALUES (?,?,?,?,?,?,?,?,?)",kind,draftId,frozenRevision,submitted.versionId(),submitted.revision(),resource,src.resourceId(),hash,actor);
        UUID binding=db.queryForObject("SELECT binding_id FROM admin03_review_bindings WHERE content_kind=? AND draft_id=?",UUID.class,kind,draftId);
        db.update("INSERT INTO admin03_workflow_audit(binding_id,actor_id,action) VALUES (?,?,'FREEZE_SUBMIT')",binding,actor);
        return status(kind,draftId);
    }
    @Transactional(readOnly=true)
    public ReviewStatus status(String kind,UUID draftId){
        access.require(kind,"read");
        List<Binding> rows=db.query("SELECT revision_id,resource_type,resource_id,frozen_sha256,source_revision,metadata_revision FROM admin03_review_bindings "+
            "WHERE content_kind=? AND draft_id=?",(r,i)->new Binding(r.getObject("revision_id",UUID.class),
                r.getString("resource_type"),r.getString("resource_id"),r.getString("frozen_sha256"),r.getLong("source_revision"),
                r.getLong("metadata_revision")),kind,draftId);
        if(rows.isEmpty())throw ReviewBridgeException.missing();
        Binding b=rows.get(0);
        // Recheck stored content on every request: metadata approval cannot hide source drift.
        Source current=source(kind,draftId,false);
        boolean intact=b.revision()==current.revision()&&"IN_REVIEW".equals(current.state())&&
            b.resourceId().equals(current.resourceId())&&b.checksum().equals(digest(current.payload()));
        var revision=db.queryForMap("SELECT status,resource_type,resource_id,approved_by,revision FROM admin_content_revisions WHERE version_id=?",b.revisionId());
        String state=String.valueOf(revision.get("status"));
        boolean approved=intact&&"APPROVED".equals(state)&&revision.get("approved_by")!=null&&
            b.resourceType().equals(revision.get("resource_type"))&&b.resourceId().equals(revision.get("resource_id"))&&
            b.metadataRevision()==((Number)revision.get("revision")).longValue();
        List<String> blockers=new ArrayList<>();
        if(!intact)blockers.add("FROZEN_SOURCE_DRIFT_OR_REVISION_CHANGED");
        if(!approved)blockers.add("INDEPENDENT_METADATA_APPROVAL_PENDING");
        if("TRAFFIC_SIGN".equals(kind))blockers.add("FULL_221_SIGN_BANK_MANIFEST_NOT_PREPARED");
        if("MEMORY_TIP".equals(kind))blockers.add("FULL_12_TIP_BANK_MANIFEST_NOT_PREPARED");
        if("CHAPTER".equals(kind)||"LEARNING_PROGRAM".equals(kind)||"CUSTOM_QUESTION".equals(kind))
            blockers.add("CUSTOM_CONTENT_RELEASE_ADAPTER_NOT_IMPLEMENTED");
        blockers.add("MEDIA_STORAGE_PROOF_NOT_CONFIRMED");
        blockers.add("PRACTICE_VERSIONED_CONSUMER_ACK_UNAVAILABLE");
        blockers.add("PUBLIC_ACTIVATION_DISABLED");
        return new ReviewStatus(kind,draftId,b.revisionId(),b.revision(),state,b.resourceType(),
            b.resourceId(),b.checksum(),intact,approved,false,List.copyOf(blockers));
    }
}
