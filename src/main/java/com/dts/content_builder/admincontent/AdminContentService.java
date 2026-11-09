package com.dts.content_builder.admincontent;

import static com.dts.content_builder.admincontent.AdminContentModel.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.sql.Timestamp;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Versioned editorial workspace only: never writes to the published or learner tables. */
@Service
public class AdminContentService {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final AdminContentAccess access;
    public AdminContentService(JdbcTemplate db,ObjectMapper mapper,AdminContentAccess access){this.db=db;this.mapper=mapper;this.access=access;}
    private JsonNode json(String value){try{return mapper.readTree(value);}catch(Exception e){throw AdminContentException.invalid("Invalid stored JSON");}}
    private String encode(JsonNode value){try{return mapper.writeValueAsString(value);}catch(Exception e){throw AdminContentException.invalid("Invalid JSON payload");}}
    private String table(String kind){return switch(kind){
      case "CUSTOM_QUESTION"->"questions";
      case "CHAPTER"->"chapters";
      case "LEARNING_PROGRAM"->"learning_programs";
      case "TRAFFIC_SIGN"->"traffic_signs";
      case "MEMORY_TIP"->"memory_tips";
      default -> throw AdminContentException.invalid("Unknown kind");
    };}
    // SQL fragments below are constants selected from a finite whitelist, never user input.
    private String projection(String kind){return switch(kind){
      case "CUSTOM_QUESTION" -> "jsonb_build_object('id',t.id,'type',t.type,'content',t.content,'explanations',t.explanations,'mediaFileIds',t.media_file_ids,'metadata',t.metadata,'status',t.status,'options',COALESCE((SELECT jsonb_agg(jsonb_build_object('id',o.id,'content',o.content,'sortOrder',o.sort_order,'isCorrect',o.is_correct) ORDER BY o.sort_order,o.id) FROM question_options o WHERE o.question_id=t.id AND o.deleted_at IS NULL),'[]'::jsonb))";
      case "CHAPTER" -> "jsonb_build_object('id',t.id,'title',t.title,'status',t.status,'metadata',t.metadata,'blocks',COALESCE((SELECT jsonb_agg(jsonb_build_object('id',b.id,'questionId',b.question_id,'parentId',b.parent_id,'sortOrder',b.sort_order,'title',b.title,'status',b.status) ORDER BY b.sort_order,b.id) FROM question_blocks b WHERE b.chapter_id=t.id AND b.deleted_at IS NULL),'[]'::jsonb))";
      case "LEARNING_PROGRAM" -> "jsonb_build_object('id',t.id,'title',t.title,'code',t.code,'description',t.description,'status',t.status,'metadata',t.metadata,'blocks',COALESCE((SELECT jsonb_agg(jsonb_build_object('id',b.id,'chapterId',b.chapter_id,'parentId',b.parent_id,'sortOrder',b.sort_order,'title',b.title,'status',b.status) ORDER BY b.sort_order,b.id) FROM chapter_blocks b WHERE b.learning_program_id=t.id AND b.deleted_at IS NULL),'[]'::jsonb))";
      case "TRAFFIC_SIGN" -> "jsonb_build_object('id',t.id,'sourceId',t.source_id,'bankVersion',t.content_version,'code',t.code,'name',t.name,'category',t.category,'categoryName',t.category_name,'meaning',t.meaning,'quickTip',t.quick_tip,'sourceImage',t.image_filename,'mediaFileId',t.media_file_id,'applicableLicenses',t.applicable_licenses,'status',t.status)";
      case "MEMORY_TIP" -> "jsonb_build_object('id',t.id,'sourceId',t.source_id,'bankVersion',t.content_version,'sortOrder',t.sort_order,'title',t.title,'quickRule',t.quick_rule,'explanation',t.explanation,'status',t.status)";
      default->throw AdminContentException.invalid("Unknown kind");
    };}
    private String condition(String kind){
       return "CUSTOM_QUESTION".equals(kind)?" AND COALESCE(t.metadata->>'bankVersion','') NOT LIKE 'dts-2026-600-%'":"";
    }
    @Transactional(readOnly=true)
    public Page list(String kind,String status,String keyword,int page,int size){
        access.require(kind,"read");
        if(page<0 || size<1 || size>100)throw AdminContentException.invalid("Invalid pagination");
        if(status!=null && !List.of("DRAFT","PUBLISHED","ARCHIVED","HIDDEN").contains(status))throw AdminContentException.invalid("Invalid status");
        if(keyword!=null && keyword.length()>128)throw AdminContentException.invalid("Search too long");
        String table=table(kind), filter=condition(kind);
        String where=" WHERE t.deleted_at IS NULL"+filter+" AND (CAST(? AS text) IS NULL OR t.status=?) AND (CAST(? AS text) IS NULL OR LOWER("+
             ("TRAFFIC_SIGN".equals(kind)?"t.name":"MEMORY_TIP".equals(kind)?"t.title":
             "CUSTOM_QUESTION".equals(kind)?"t.content":"t.title")+") LIKE ?)";
        String term=keyword==null||keyword.isBlank()?null:"%"+keyword.trim().toLowerCase()+"%";
        Object[] args={status,status,term,term};
        Long total=db.queryForObject("SELECT COUNT(*) FROM "+table+" t"+where,Long.class,args);
        List<Item> items=db.query("SELECT t.id,t.status,("+projection(kind)+")::text AS payload FROM "+table+" t"+where+
              " ORDER BY t.id LIMIT ? OFFSET ?", (rs,n)->new Item((UUID)rs.getObject("id"),kind,rs.getString("status"),json(rs.getString("payload"))),
              status,status,term,term,size,page*size);
        return new Page(items,page,size,total==null?0:total);
    }
    @Transactional(readOnly=true)
    public Item source(String kind,UUID id){
        access.require(kind,"read");return sourceInternal(kind,id);
    }
    private Item sourceInternal(String kind,UUID id){
        if(id==null)throw AdminContentException.invalid("Source ID required");
        String sql="SELECT t.id,t.status,("+projection(kind)+")::text AS payload FROM "+table(kind)+
            " t WHERE t.id=? AND t.deleted_at IS NULL"+condition(kind);
        try{return db.queryForObject(sql,(r,n)->new Item((UUID)r.getObject("id"),kind,r.getString("status"),json(r.getString("payload"))),id);}
        catch(EmptyResultDataAccessException e){throw AdminContentException.missing();}
    }
    @Transactional
    public Draft cloneDraft(String kind,UUID sourceId,Clone request){
        UUID actor=access.require(kind,"create");
        if(request==null || request.proposedVersion()==null || !request.proposedVersion().matches("[A-Za-z0-9][A-Za-z0-9._-]{1,127}"))
            throw AdminContentException.invalid("Proposed version required");
        Item item=sourceInternal(kind,sourceId);
        if(!List.of("DRAFT","PUBLISHED").contains(item.status()))throw AdminContentException.conflict("Source cannot be cloned from this status");
        try{
            UUID id=db.queryForObject("INSERT INTO admin_editor_drafts(content_kind,source_id,source_status,source_payload,draft_payload,proposed_version,created_by,updated_by) VALUES (?,?,?,?::jsonb,?::jsonb,?,?,?) RETURNING draft_id",
                UUID.class,kind,sourceId,item.status(),encode(item.payload()),encode(item.payload()),request.proposedVersion(),actor,actor);
            db.update("INSERT INTO admin_editor_audit(draft_id,actor,action,revision,message) VALUES (?,?,'CLONE',1,'Cloned from immutable source')",id,actor);
            return draftInternal(id);
        }catch(DataAccessException e){throw AdminContentException.conflict("Target version already exists or source is unavailable");}
    }
    private String draftKind(UUID id){
        try{return db.queryForObject("SELECT content_kind FROM admin_editor_drafts WHERE draft_id=?",String.class,id);}
        catch(EmptyResultDataAccessException e){throw AdminContentException.missing();}
    }
    /** Read-only, stable server pagination; no source mutation and no draft payload leak. */
    @Transactional(readOnly=true)
    public DraftPage listDrafts(String kind,String state,int page,int size) {
        access.require(kind,"read");
        if(page<0 || size<1 || size>100 || (long)page*size>Integer.MAX_VALUE)
            throw AdminContentException.invalid("Invalid draft pagination");
        if(state!=null && !List.of("DRAFT","IN_REVIEW","ARCHIVED").contains(state))
            throw AdminContentException.invalid("Invalid draft state");
        String where=" WHERE content_kind=? AND (CAST(? AS text) IS NULL OR state=?)";
        Long total=db.queryForObject("SELECT COUNT(*) FROM admin_editor_drafts"+where,
            Long.class,kind,state,state);
        List<DraftSummary> entries=db.query("""
              SELECT draft_id,content_kind,source_id,proposed_version,state,revision,updated_at
                FROM admin_editor_drafts
             """+where+" ORDER BY updated_at DESC,draft_id DESC LIMIT ? OFFSET ?",
             (r,n)->new DraftSummary(r.getObject("draft_id",UUID.class),r.getString("content_kind"),
                r.getObject("source_id",UUID.class),r.getString("proposed_version"),
                r.getString("state"),r.getLong("revision"),
                r.getTimestamp("updated_at").toInstant()),kind,state,state,size,page*size);
        return new DraftPage(List.copyOf(entries),page,size,total==null?0:total);
    }
    @Transactional(readOnly=true)
    public Draft draft(String kind,UUID id){access.require(kind,"read");return draftInternalChecked(kind,id);}
    private Draft draftInternalChecked(String kind,UUID id){if(!draftKind(id).equals(kind))throw AdminContentException.missing();return draftInternal(id);}
    private Draft draftInternal(UUID id){
       return db.queryForObject("SELECT * FROM admin_editor_drafts WHERE draft_id=?",(r,n)->new Draft(
          (UUID)r.getObject("draft_id"),r.getString("content_kind"),(UUID)r.getObject("source_id"),
          r.getString("source_status"),r.getString("proposed_version"),r.getString("state"),r.getLong("revision"),
          json(r.getString("draft_payload")),false,List.of("AWAITING_INDEPENDENT_REVIEW","BANK_AND_REFERENCES_NOT_VALIDATED","RELEASE_GATEWAY_NOT_ACTIVATED")),id);
    }
    @Transactional
    public Draft patch(String kind,UUID id,Patch request){
        UUID actor=access.require(kind,"update");
        if(request==null || request.expectedRevision()<1 || request.reason()==null || request.reason().isBlank() || request.reason().length()>500)
            throw AdminContentException.invalid("Expected revision and reason required");
        Draft current=draftInternalChecked(kind,id);
        if(!"DRAFT".equals(current.state())||current.revision()!=request.expectedRevision())
            throw AdminContentException.conflict("Stale revision or draft is not editable");
        JsonNode next=AdminContentRules.merged(kind,current.payload(),request.changes());
        int n=db.update("UPDATE admin_editor_drafts SET draft_payload=?::jsonb,revision=revision+1,last_validated_revision=NULL,updated_by=?,updated_at=clock_timestamp() WHERE draft_id=? AND content_kind=? AND revision=? AND state='DRAFT'",
              encode(next),actor,id,kind,request.expectedRevision());
        if(n!=1)throw AdminContentException.conflict("Draft changed concurrently");
        db.update("INSERT INTO admin_editor_audit(draft_id,actor,action,revision,message) VALUES (?,?,'PATCH',?,?)",id,actor,request.expectedRevision()+1,request.reason());
        return draftInternal(id);
    }
    @Transactional
    public Validation validate(String kind,UUID id,Validate request){
        UUID actor=access.require(kind,"update");
        if(request==null || request.expectedRevision()<1)throw AdminContentException.invalid("Expected revision required");
        Draft current=draftInternalChecked(kind,id);
        if(current.revision()!=request.expectedRevision()||!"DRAFT".equals(current.state()))throw AdminContentException.conflict("Stale revision");
        List<String> errors=AdminContentRules.validate(kind,current.payload());
        int n=db.update("UPDATE admin_editor_drafts SET revision=revision+1,last_validated_revision=?,updated_by=?,updated_at=clock_timestamp() WHERE draft_id=? AND revision=? AND state='DRAFT'",
              request.expectedRevision()+1,actor,id,request.expectedRevision());
        if(n!=1)throw AdminContentException.conflict("Concurrent validation");
        db.update("INSERT INTO admin_editor_audit(draft_id,actor,action,revision,message) VALUES (?,?,'VALIDATE',?,?)",
              id,actor,request.expectedRevision()+1,errors.isEmpty()?"Local structural checks passed":"Local structural checks failed");
        return new Validation(id,request.expectedRevision()+1,errors.isEmpty(),false,errors,
            List.of("REQUIRES_BANK_LEVEL_VALIDATION","AWAITING_APPROVAL_AND_MEDIA_PROOF","NO_RELEASE_ACTIVATION"));
    }
    /** Read-only bank-level policy check. Metadata presence is not MinIO evidence. */
    @Transactional(readOnly=true)
    public BankCheck bankCheck(String kind,String version){
        access.require(kind,"read");
        if(!"TRAFFIC_SIGN".equals(kind) && !"MEMORY_TIP".equals(kind))
            throw AdminContentException.invalid("Bank policy is defined for signs/tips only");
        if(version==null || !version.matches("[A-Za-z0-9][A-Za-z0-9._-]{1,127}"))
            throw AdminContentException.invalid("Bank version required");
        String table=table(kind);
        long count=db.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE content_version=? AND status='PUBLISHED' AND deleted_at IS NULL",Long.class,version);
        List<String> errors=new ArrayList<>();
        if("TRAFFIC_SIGN".equals(kind)){
            if(count!=221)errors.add("EXPECTED_221_SIGNS");
            for(String cat:List.of("cam","nguy_hiem","hieu_lenh","chi_dan","phu")){
                long n=db.queryForObject("SELECT COUNT(*) FROM traffic_signs WHERE content_version=? AND status='PUBLISHED' AND deleted_at IS NULL AND category=?",Long.class,version,cat);
                long wanted=switch(cat){case "cam"->59;case "nguy_hiem"->83;case "hieu_lenh"->41;case "chi_dan"->25;default->13;};
                if(n!=wanted)errors.add("SIGN_GROUP_"+cat.toUpperCase()+"_COUNT_MISMATCH");
            }
            long missing=db.queryForObject("SELECT COUNT(*) FROM traffic_signs WHERE content_version=? AND status='PUBLISHED' AND deleted_at IS NULL AND (media_file_id IS NULL OR btrim(code)='' OR btrim(name)='')",Long.class,version);
            if(missing>0)errors.add("SIGN_MEDIA_OR_LABEL_MISSING");
        }else{
            if(count!=12)errors.add("EXPECTED_12_MEMORY_TIPS");
            long missing=db.queryForObject("SELECT COUNT(*) FROM memory_tips WHERE content_version=? AND status='PUBLISHED' AND deleted_at IS NULL AND (btrim(title)='' OR btrim(quick_rule)='' OR btrim(explanation)='' OR sort_order<1)",Long.class,version);
            if(missing>0)errors.add("INVALID_MEMORY_TIP_CONTENT");
        }
        return new BankCheck(kind,version,count,errors.isEmpty(),false,List.copyOf(errors),
             List.of("VERSIONED_DRAFT_NOT_APPROVED","MEDIA_STORAGE_NOT_VERIFIED","PRACTICE_ACK_NOT_VERIFIED"));
    }
    @Transactional(readOnly=true)
    public List<Audit> audit(String kind,UUID id){
        access.require(kind,"read");draftInternalChecked(kind,id);
        return db.query("SELECT id,action,revision,message FROM admin_editor_audit WHERE draft_id=? ORDER BY occurred_at,id LIMIT 500",
             (r,n)->new Audit((UUID)r.getObject("id"),r.getString("action"),r.getLong("revision"),r.getString("message")),id);
    }
}
