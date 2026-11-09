package com.dts.content_builder.admincontent;

import static com.dts.content_builder.admincontent.AdminSourceCreationModel.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** New content lives only in the Admin draft ledger until a separate approved publish pipeline exists. */
@Service
public class AdminSourceCreationService {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final AdminContentAccess access;
    public AdminSourceCreationService(JdbcTemplate db,ObjectMapper mapper,AdminContentAccess access){
        this.db=db;this.mapper=mapper;this.access=access;
    }
    @Transactional
    public Created create(String kind,Request req){
        UUID actor=access.require(kind,"create");
        AdminSourceCreationRules.validate(kind,req);
        // Synthetic identity is never sent to learner tables. Future publisher must prove this origin.
        UUID sourceId=UUID.randomUUID();
        ObjectNode payload=mapper.createObjectNode();
        payload.put("id",sourceId.toString());payload.put("status","DRAFT");
        switch(kind){
            case "CUSTOM_QUESTION" -> {
                payload.put("type",req.contentType()==null?"SINGLE_CHOICE":req.contentType());
                payload.put("content",req.title().trim());payload.put("explanations",AdminContentSourceSafeText.explanation(req.explanation()));
                payload.putArray("mediaFileIds");
                ArrayNode options=payload.putArray("options");int i=0;
                for(Option option:req.options()) {
                    ObjectNode row=options.addObject();row.put("id",UUID.randomUUID().toString());
                    row.put("content",option.content().trim());row.put("sortOrder",++i);row.put("isCorrect",option.isCorrect());
                }
            }
            case "CHAPTER" -> {payload.put("title",req.title().trim());payload.putObject("metadata");payload.putArray("blocks");}
            case "LEARNING_PROGRAM" -> {payload.put("title",req.title().trim());payload.put("code",req.code()==null?"":req.code().trim());
                payload.put("description",AdminContentSourceSafeText.optional(req.description()));payload.putArray("blocks");payload.putObject("metadata");}
            case "MEMORY_TIP" -> {payload.put("title",req.title().trim());payload.put("sourceId",req.sourceNumber());payload.put("sortOrder",req.sortOrder());
                payload.put("bankVersion",req.bankVersion());payload.put("quickRule",req.quickRule().trim());payload.put("explanation",req.explanation().trim());}
            case "TRAFFIC_SIGN" -> {payload.put("name",req.title().trim());payload.put("sourceId",req.sourceNumber());payload.put("bankVersion",req.bankVersion());
                payload.put("code",req.code().trim());payload.put("category",req.category());payload.put("categoryName",req.categoryName().trim());
                payload.put("meaning",req.meaning().trim());payload.put("quickTip",req.quickTip().trim());payload.put("sourceImage",req.imageFilename().trim());
                if(req.mediaFileId()!=null)payload.put("mediaFileId",req.mediaFileId().toString());else payload.putNull("mediaFileId");
                ArrayNode licenses=payload.putArray("applicableLicenses");for(String lic:req.applicableLicenses())licenses.add(lic);}
            default -> throw AdminContentException.invalid("Unknown kind");
        }
        UUID draft=UUID.randomUUID();
        try {
            // Only admin_editor_drafts is written. No source table, learner snapshot, or current pointer is touched.
            db.update("INSERT INTO admin_editor_drafts(draft_id,content_kind,source_id,source_status,source_payload,draft_payload,proposed_version,created_by,updated_by) VALUES (?,?,?,'NEW',CAST(? AS jsonb),CAST(? AS jsonb),?,?,?)",
                draft,kind,sourceId,payload.toString(),payload.toString(),req.proposedVersion().trim(),actor,actor);
        } catch(DuplicateKeyException duplicate){throw AdminContentException.conflict("This draft version already exists");}
        return new Created(draft,kind,"DRAFT");
    }
    private static final class AdminContentSourceSafeText {
        static String optional(String s){return s==null?"":s.trim();}
        static String explanation(String s){return optional(s);}
    }
}
