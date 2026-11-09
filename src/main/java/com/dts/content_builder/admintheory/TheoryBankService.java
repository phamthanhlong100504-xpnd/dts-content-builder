package com.dts.content_builder.admintheory;

import static com.dts.content_builder.admintheory.TheoryBankModel.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Official 600-question content editor. No published learner table is ever written by this service. */
@Service
public class TheoryBankService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TheoryBankAccess access;
    public TheoryBankService(JdbcTemplate jdbc,ObjectMapper mapper,TheoryBankAccess access){
        this.jdbc=jdbc;this.mapper=mapper;this.access=access;
    }
    private record Entry(int sourceId,UUID questionId,JsonNode source,JsonNode payload,long rowRevision,
                         String impact,String version,String status,long bankRevision) {}
    private record DraftHeader(UUID id,String sourceVersion,String targetVersion,String sha,String status,long revision) {}
    private static final String SOURCE_SQL="""
        SELECT q.id,q.content,q.type,q.explanations::text AS explanations,
               q.media_file_ids::text AS media_file_ids,q.metadata::text AS metadata,
               COALESCE((SELECT jsonb_agg(jsonb_build_object(
                 'id',o.id::text,'content',o.content,'sortOrder',o.sort_order,
                 'isCorrect',o.is_correct) ORDER BY o.sort_order,o.id)
                 FROM question_options o WHERE o.question_id=q.id AND o.deleted_at IS NULL
                       AND o.status='PUBLISHED'),'[]'::jsonb)::text AS options
        FROM questions q WHERE q.deleted_at IS NULL AND q.status='PUBLISHED'
          AND q.metadata->>'bankVersion'=?
        ORDER BY q.id
        """;
    private JsonNode json(String value){
        if(value==null)return com.fasterxml.jackson.databind.node.NullNode.getInstance();
        try{return mapper.readTree(value);}catch(Exception e){throw TheoryBankException.conflict("Invalid stored JSON in official bank");}
    }
    private JsonNode sourcePayload(ResultSet r,int i) throws SQLException {
        JsonNode metadata=json(r.getString("metadata"));
        JsonNode options=json(r.getString("options"));
        ObjectNode p=mapper.createObjectNode();
        p.put("sourceQuestionId",metadata.path("sourceQuestionId").asInt(-1));
        p.put("questionId",r.getString("id"));
        p.put("chapterId",metadata.path("chapterId").asInt(-1));
        p.put("questionText",r.getString("content"));
        p.set("options",options);
        int correct=0;
        if(options.isArray())for(int n=0;n<options.size();n++)if(options.get(n).path("isCorrect").asBoolean(false))correct=n+1;
        p.put("correctAnswer",correct);
        JsonNode explanation=json(r.getString("explanations"));
        p.put("explanation",explanation.path("text").asText(""));
        p.put("isCritical",metadata.path("isCritical").asBoolean(false));
        p.set("applicableLicenses",metadata.path("applicableLicenses").deepCopy());
        p.set("criticalLicenses",metadata.path("criticalLicenses").deepCopy());
        JsonNode media=json(r.getString("media_file_ids"));
        p.set("mediaFileIds",media.isNull()?mapper.createArrayNode():media);
        p.put("contentVersion",TheoryBankRules.V1);
        return p;
    }
    private List<Entry> published(String version){
        if(!TheoryBankRules.V1.equals(version))throw TheoryBankException.missing();
        List<JsonNode> raw=jdbc.query(SOURCE_SQL,this::sourcePayload,version);
        List<Entry> out=new ArrayList<>();
        for(JsonNode p:raw){
            UUID id;
            try{id=UUID.fromString(p.path("questionId").asText());}
            catch(RuntimeException e){throw TheoryBankException.conflict("Source contains invalid question UUID");}
            out.add(new Entry(p.path("sourceQuestionId").asInt(-1),id,p,p,1,"NONE",version,"PUBLISHED",1));
        }
        out.sort(Comparator.comparingInt(Entry::sourceId));return out;
    }
    private static DraftHeader header(ResultSet r,int n)throws SQLException {
        return new DraftHeader(r.getObject("draft_id",UUID.class),r.getString("source_bank_version"),
          r.getString("target_bank_version"),r.getString("source_sha256"),r.getString("status"),r.getLong("revision"));
    }
    private DraftHeader findDraft(String version,boolean lock){
        return jdbc.query("SELECT * FROM admin_theory_bank_drafts WHERE target_bank_version=?"+(lock?" FOR UPDATE":""),
            TheoryBankService::header,version).stream().findFirst().orElseThrow(TheoryBankException::missing);
    }
    private DraftHeader findDraft(UUID id,boolean lock){
        return jdbc.query("SELECT * FROM admin_theory_bank_drafts WHERE draft_id=?"+(lock?" FOR UPDATE":""),
            TheoryBankService::header,id).stream().findFirst().orElseThrow(TheoryBankException::missing);
    }
    private Entry row(ResultSet r,int n)throws SQLException {
        return new Entry(r.getInt("source_question_id"),r.getObject("question_id",UUID.class),
            json(r.getString("source_payload")),json(r.getString("payload")),r.getLong("row_revision"),
            r.getString("change_impact"),r.getString("target_bank_version"),r.getString("status"),
            r.getLong("revision"));
    }
    private List<Entry> drafted(String version){
        return jdbc.query("""
            SELECT q.*,d.target_bank_version,d.status,d.revision FROM admin_theory_bank_draft_questions q
            JOIN admin_theory_bank_drafts d ON d.draft_id=q.draft_id
            WHERE d.target_bank_version=? ORDER BY q.source_question_id
            """,this::row,version);
    }
    private List<Entry> entries(String version){
        if(TheoryBankRules.V1.equals(version))return published(version);
        if(!TheoryBankRules.validVersion(version))throw TheoryBankException.invalid("Invalid bankVersion");
        findDraft(version,false);
        return drafted(version);
    }
    private String digest(List<Entry> entries){
        try{
            MessageDigest md=MessageDigest.getInstance("SHA-256");
            for(Entry e:entries){md.update(Integer.toString(e.sourceId()).getBytes(StandardCharsets.UTF_8));
                md.update((byte)0);md.update(e.payload().toString().getBytes(StandardCharsets.UTF_8));md.update((byte)10);}
            return HexFormat.of().formatHex(md.digest());
        }catch(NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
    }
    private static Item item(Entry e){
        JsonNode p=e.payload();List<String> licenses=TheoryBankRules.stringArray(p.path("applicableLicenses"));
        return new Item(e.sourceId(),e.questionId(),e.version(),e.status(),p.path("chapterId").asInt(),
            p.path("questionText").asText(""),p.path("isCritical").asBoolean(false),
            p.path("mediaFileIds").isArray() && !p.path("mediaFileIds").isEmpty(),
            licenses==null?List.of():List.copyOf(licenses),e.rowRevision(),"OFFICIAL_BANK");
    }
    @Transactional(readOnly=true)
    public List<Version> versions(){
        access.require("read");
        Long sourceCount=jdbc.queryForObject("SELECT count(*) FROM questions WHERE status='PUBLISHED' AND deleted_at IS NULL AND metadata->>'bankVersion'=?",Long.class,TheoryBankRules.V1);
        List<Version> versions=new ArrayList<>();
        if(sourceCount!=null&&sourceCount>0)versions.add(new Version(TheoryBankRules.V1,"PUBLISHED",null,null,1,sourceCount,true));
        versions.addAll(jdbc.query("SELECT draft_id,source_bank_version,target_bank_version,status,revision, " +
            "(SELECT count(*) FROM admin_theory_bank_draft_questions q WHERE q.draft_id=d.draft_id) AS count_questions " +
            "FROM admin_theory_bank_drafts d ORDER BY created_at DESC LIMIT 100",
            (r,i)->new Version(r.getString("target_bank_version"),r.getString("status"),
              r.getObject("draft_id",UUID.class),r.getString("source_bank_version"),r.getLong("revision"),
              r.getLong("count_questions"),false)));
        return List.copyOf(versions);
    }
    @Transactional(readOnly=true)
    public Page<Item> list(String version,String keyword,Integer chapter,String license,Boolean critical,
                           Boolean media,int page,int size){
        access.require("read");
        if(page<0||size<1||size>100)throw TheoryBankException.invalid("page/size out of range");
        if(keyword!=null&&keyword.length()>200)throw TheoryBankException.invalid("keyword too long");
        if(chapter!=null&&(chapter<1||chapter>6))throw TheoryBankException.invalid("Invalid chapterId");
        if(license!=null&&!TheoryBankRules.LICENSES.contains(license))throw TheoryBankException.invalid("Invalid licenseClass");
        List<Entry> data=entries(version);
        String term=keyword==null?"":keyword.trim().toLowerCase(Locale.ROOT);
        List<Item> matched=data.stream().map(TheoryBankService::item).filter(x->
            (term.isEmpty()||Integer.toString(x.sourceQuestionId()).contains(term)||x.questionText().toLowerCase(Locale.ROOT).contains(term))&&
            (chapter==null||x.chapterId()==chapter)&&
            (license==null||x.applicableLicenses().contains(license))&&
            (critical==null||x.isCritical()==critical)&&
            (media==null||x.hasMedia()==media)).toList();
        long from=(long)page*size;
        if(from>=matched.size())return new Page<>(List.of(),page,size,matched.size());
        return new Page<>(List.copyOf(matched.subList((int)from,(int)Math.min(from+size,matched.size()))),page,size,matched.size());
    }
    @Transactional(readOnly=true)
    public Detail detail(String version,int sourceId){
        access.require("read");
        if(sourceId<1||sourceId>600)throw TheoryBankException.invalid("sourceQuestionId out of range");
        return entries(version).stream().filter(e->e.sourceId()==sourceId)
            .map(TheoryBankService::detail).findFirst().orElseThrow(TheoryBankException::missing);
    }
    private static Detail detail(Entry e){
        return new Detail(e.sourceId(),e.questionId(),e.version(),e.status(),e.payload(),e.rowRevision(),
            e.bankRevision(),e.impact(),"OFFICIAL_BANK");
    }
    private void audit(UUID draft,UUID actor,String action,Integer sourceId,long revision,Long rowRevision,String reason){
        jdbc.update("INSERT INTO admin_theory_bank_draft_audit(draft_id,actor_id,action,source_question_id,bank_revision,row_revision,reason) VALUES(?,?,?,?,?,?,?)",
            draft,actor,action,sourceId,revision,rowRevision,reason);
    }
    @Transactional
    public Draft cloneDraft(String pathVersion,CreateDraft request){
        UUID actor=access.require("create");
        if(request==null||!TheoryBankRules.V1.equals(pathVersion)||!pathVersion.equals(request.sourceBankVersion())||
           !TheoryBankRules.validVersion(request.targetBankVersion())||pathVersion.equals(request.targetBankVersion()))
            throw TheoryBankException.invalid("Only exact published V1 may be cloned into a new version");
        String target=request.targetBankVersion();
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext(?))",(org.springframework.jdbc.core.RowCallbackHandler) rs->{},"ADM03:"+target);
        Long collision=jdbc.queryForObject("SELECT count(*) FROM admin_theory_bank_drafts WHERE target_bank_version=?",Long.class,target);
        Long other=jdbc.queryForObject("SELECT count(*) FROM questions WHERE status='PUBLISHED' AND metadata->>'bankVersion'=?",Long.class,target);
        if((collision!=null&&collision>0)||(other!=null&&other>0))throw TheoryBankException.conflict("Target bankVersion already exists");
        List<Entry> source=published(pathVersion);
        TheoryBankRules.Stats result=TheoryBankRules.checkBank(source.stream().map(Entry::payload).toList());
        if(!result.errors().isEmpty())throw TheoryBankException.conflict("Source V1 violates frozen 600-question policy: "+result.errors().get(0));
        UUID draft=UUID.randomUUID();String hash=digest(source);
        jdbc.update("INSERT INTO admin_theory_bank_drafts(draft_id,source_bank_version,target_bank_version,source_sha256,created_by,updated_by) VALUES(?,?,?,?,?,?)",
            draft,pathVersion,target,hash,actor,actor);
        List<Object[]> rows=new ArrayList<>();
        for(Entry e:source) {
            JsonNode payload=e.payload();
            ObjectNode next=((ObjectNode)payload).deepCopy();next.put("contentVersion",target);
            rows.add(new Object[]{draft,e.sourceId(),e.questionId(),payload.toString(),next.toString(),actor});
        }
        jdbc.batchUpdate("""
            INSERT INTO admin_theory_bank_draft_questions
            (draft_id,source_question_id,question_id,source_payload,payload,updated_by)
            VALUES(?,?,?,?::jsonb,?::jsonb,?)
            """,rows);
        audit(draft,actor,"CLONE",null,1,null,null);
        return new Draft(draft,pathVersion,target,"DRAFT",1,hash);
    }
    @Transactional
    public Detail patch(UUID draftId,int sourceId,EditQuestion request){
        UUID actor=access.require("update");
        if(sourceId<1||sourceId>600||request==null||request.changes()==null||!request.changes().isObject())
            throw TheoryBankException.invalid("Invalid PATCH payload");
        DraftHeader d=findDraft(draftId,true);
        if(!"DRAFT".equals(d.status())||d.revision()!=request.expectedRevision())
            throw TheoryBankException.conflict("Stale expectedRevision or frozen draft");
        List<Entry> selected=jdbc.query("""
            SELECT q.*,d.target_bank_version,d.status,d.revision FROM admin_theory_bank_draft_questions q
            JOIN admin_theory_bank_drafts d ON d.draft_id=q.draft_id
            WHERE q.draft_id=? AND q.source_question_id=? FOR UPDATE OF q
            """,this::row,draftId,sourceId);
        if(selected.isEmpty())throw TheoryBankException.missing();
        Entry e=selected.get(0);
        ObjectNode next=((ObjectNode)e.payload()).deepCopy();
        Iterator<String> keys=request.changes().fieldNames();
        while(keys.hasNext()){
            String k=keys.next();
            if(!TheoryBankRules.EDITABLE.contains(k))throw TheoryBankException.invalid("Field is immutable: "+k);
            next.set(k,request.changes().get(k));
        }
        ArrayNode options=(next.path("options") instanceof ArrayNode arr)?arr:null;
        if(options!=null){
            List<JsonNode> sorted=new ArrayList<>();options.forEach(sorted::add);
            sorted.sort(Comparator.comparingInt(o->o.path("sortOrder").asInt(Integer.MAX_VALUE)));
            ArrayNode normalized=mapper.createArrayNode();
            int answer=0;
            for(int i=0;i<sorted.size();i++){
                JsonNode option=sorted.get(i);normalized.add(option);
                if(option.path("isCorrect").asBoolean(false))answer=i+1;
            }
            next.set("options",normalized);
            next.put("correctAnswer",answer);
        }
        List<String> errors=TheoryBankRules.questionErrors(next,sourceId);
        if(!errors.isEmpty())throw TheoryBankException.invalid("Invalid edited question: "+String.join(",",errors));
        if(next.equals(e.payload()))return detail(e);
        String impact=TheoryBankRules.impact(e.source(),next);
        jdbc.update("UPDATE admin_theory_bank_draft_questions SET payload=?::jsonb,row_revision=row_revision+1,change_impact=?,updated_by=?,updated_at=clock_timestamp() WHERE draft_id=? AND source_question_id=?",
            next.toString(),impact,actor,draftId,sourceId);
        jdbc.update("UPDATE admin_theory_bank_drafts SET revision=revision+1,validated_revision=NULL,updated_by=?,updated_at=clock_timestamp() WHERE draft_id=?",
            actor,draftId);
        audit(draftId,actor,"PATCH",sourceId,d.revision()+1,e.rowRevision()+1,impact);
        return new Detail(sourceId,e.questionId(),d.targetVersion(),"DRAFT",next,e.rowRevision()+1,d.revision()+1,impact,"OFFICIAL_BANK");
    }
    @Transactional(readOnly=true)
    public List<Change> changes(UUID draftId){
        access.require("read");DraftHeader d=findDraft(draftId,false);
        return drafted(d.targetVersion()).stream().map(e->new Change(e.sourceId(),e.impact(),
             TheoryBankRules.changed(e.source(),e.payload()))).filter(c->!c.fields().isEmpty()).toList();
    }
    @Transactional
    public Validation validate(UUID draftId,CheckRequest request){
        UUID actor=access.require("update");
        if(request==null)throw TheoryBankException.invalid("expectedRevision required");
        DraftHeader d=findDraft(draftId,true);
        if(!"DRAFT".equals(d.status())||d.revision()!=request.expectedRevision())
            throw TheoryBankException.conflict("Stale expectedRevision or draft already frozen");
        List<Entry> all=drafted(d.targetVersion());
        TheoryBankRules.Stats stats=TheoryBankRules.checkBank(all.stream().map(Entry::payload).toList());
        if(stats.errors().isEmpty())jdbc.update("UPDATE admin_theory_bank_drafts SET validated_revision=? WHERE draft_id=?",d.revision(),draftId);
        else jdbc.update("UPDATE admin_theory_bank_drafts SET validated_revision=NULL WHERE draft_id=?",draftId);
        audit(draftId,actor,"VALIDATE",null,d.revision(),null,stats.errors().isEmpty()?null:"STRUCTURE_INVALID");
        // No source-bound approval, Media verification or Practice ACK in G1. Publish must stay denied.
        return new Validation(draftId,d.revision(),stats.errors().isEmpty(),false,stats.questions(),
            stats.critical(),stats.withMedia(),stats.errors(),
            List.of("APPROVAL_NOT_LINKED_TO_SNAPSHOT","MEDIA_NOT_REVERIFIED","PRACTICE_ACK_NOT_RECEIVED"));
    }
}
