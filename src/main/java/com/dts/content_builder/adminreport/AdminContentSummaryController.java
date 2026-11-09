package com.dts.content_builder.adminreport;

import java.time.Instant;
import java.util.*;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/content-builder/admin")
public class AdminContentSummaryController {
    private final JdbcTemplate jdbc;
    public AdminContentSummaryController(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private static <T> ResponseEntity<T> ok(T body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    @PreAuthorize("hasAuthority('ROLE_ADMIN') and hasAuthority('PERM_reports:read')")
    @GetMapping("/analytics/content-summary")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Map<String,Object>> summary(){
        var data=new LinkedHashMap<String,Object>();data.put("sourceService","dts-content-builder");data.put("dataStatus","READY");data.put("asOf",Instant.now());
        data.put("standardVsCustomClassification",null);
        data.put("warnings",List.of("Question source classification requires a verified bank mapping; counts are not merged"));
        data.put("questions",jdbc.queryForList("SELECT type::text resource_type,status::text status,COUNT(*)::bigint total FROM questions WHERE deleted_at IS NULL GROUP BY type,status ORDER BY type,status"));
        data.put("chapters",jdbc.queryForList("SELECT status::text status,COUNT(*)::bigint total FROM chapters WHERE deleted_at IS NULL GROUP BY status ORDER BY status"));
        data.put("programs",jdbc.queryForList("SELECT status::text status,COUNT(*)::bigint total FROM learning_programs WHERE deleted_at IS NULL GROUP BY status ORDER BY status"));
        data.put("signs",jdbc.queryForList("SELECT content_version bank_version,status::text status,COUNT(*)::bigint total FROM traffic_signs WHERE deleted_at IS NULL GROUP BY content_version,status ORDER BY content_version,status"));
        data.put("tips",jdbc.queryForList("SELECT content_version bank_version,status::text status,COUNT(*)::bigint total FROM memory_tips WHERE deleted_at IS NULL GROUP BY content_version,status ORDER BY content_version,status"));
        data.put("simulations",jdbc.queryForList("SELECT bank_version,status,is_current,COUNT(*)::bigint total FROM simulation_banks GROUP BY bank_version,status,is_current ORDER BY bank_version"));
        data.put("simulationScenarios",jdbc.queryForList("SELECT bank_version,COUNT(*)::bigint total FROM simulation_scenarios GROUP BY bank_version ORDER BY bank_version"));
        data.put("simulationPresets",jdbc.queryForList("SELECT bank_version,status,COUNT(*)::bigint total FROM simulation_preset_versions GROUP BY bank_version,status ORDER BY bank_version,status"));
        data.put("releases",jdbc.queryForList("SELECT release_type,release_status,COUNT(*)::bigint total FROM admin_content_releases GROUP BY release_type,release_status ORDER BY release_type,release_status"));
        data.put("revisionStates",jdbc.queryForList("SELECT resource_type,status,COUNT(*)::bigint total FROM admin_content_revisions GROUP BY resource_type,status ORDER BY resource_type,status"));
        return ok(data);
    }
    @PreAuthorize("hasAuthority('ROLE_ADMIN') and hasAuthority('PERM_audit:read')")
    @GetMapping("/audit-streams")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Map<String,Object>> audit(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="30") int size,
            @RequestParam(required=false) String resourceType,@RequestParam(required=false) UUID actorId){
        if(page<0||size<1||size>100||page>100000)throw new IllegalArgumentException("Invalid pagination");
        if(resourceType!=null && !resourceType.matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalArgumentException("Invalid resourceType");
        // Homogeneous projection over two existing append-only logs. No audit mutation.
        var rows=jdbc.queryForList("""
            WITH records AS (
              SELECT audit_id,actor_id,action,resource_type,resource_id,version_id,
                   occurred_at,result,reason,request_id correlation_id,'dts-content-builder'::text service
                FROM admin_revision_audit
              UNION ALL
              SELECT a.audit_id,a.actor_id,a.action,r.resource_type,r.resource_id,r.source_version_id,
                   a.occurred_at,a.outcome result,a.reason_code reason,a.request_id correlation_id,'dts-content-builder'::text service
                FROM admin_release_audit a JOIN admin_content_releases r ON r.release_id=a.release_id
              UNION ALL
              SELECT audit_id,actor_id,action,('simulation-'||lower(draft_type))::text,draft_id::text,NULL::uuid,
                    occurred_at,'SUCCESS'::text,NULL::text,correlation_id,'dts-content-builder'::text
                FROM admin_simulation_draft_audit
              UNION ALL
              SELECT audit_id,actor_id,action,'theory-bank-draft'::text,draft_id::text,NULL::uuid,
                    occurred_at,'SUCCESS'::text,reason,NULL::text,'dts-content-builder'::text
                FROM admin_theory_bank_draft_audit
              UNION ALL
              SELECT a.id,a.actor,a.action,d.content_kind::text,a.draft_id::text,NULL::uuid,
                    a.occurred_at,'SUCCESS'::text,a.message,NULL::text,'dts-content-builder'::text
                FROM admin_editor_audit a JOIN admin_editor_drafts d ON d.draft_id=a.draft_id
            ) SELECT audit_id,actor_id,action,resource_type,resource_id,version_id,occurred_at,result,
                (reason IS NOT NULL) AS "reasonPresent",correlation_id,service
            FROM records WHERE (?::text IS NULL OR resource_type=?) AND (?::uuid IS NULL OR actor_id=?)
            ORDER BY occurred_at DESC,audit_id DESC LIMIT ? OFFSET ?
            """,resourceType,resourceType,actorId,actorId,size,(long)page*size);
        var out=new LinkedHashMap<String,Object>();out.put("asOf",Instant.now());out.put("sourceService","dts-content-builder");
        out.put("dataStatus","READY");out.put("page",page);out.put("size",size);out.put("items",rows);
        out.put("coverage",List.of("admin_revision_audit","admin_release_audit", "admin_simulation_draft_audit", "admin_theory_bank_draft_audit", "admin_editor_audit"));
        out.put("warnings",List.of("Other owning services provide their own audit streams"));return ok(out);
    }
    @PreAuthorize("hasAuthority('ROLE_ADMIN') and hasAuthority('PERM_integrations:read') and hasAuthority('PERM_content-releases:read')")
    @GetMapping("/integrations/content-sync")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Map<String,Object>> sync(){
        var info=jdbc.queryForList("""
            SELECT release_type,release_status,COUNT(*)::bigint total,
              COUNT(*) FILTER(WHERE last_error_code IS NOT NULL)::bigint with_error
            FROM admin_content_releases GROUP BY release_type,release_status ORDER BY release_type,release_status
            """);
        var consumers=jdbc.queryForList("""
            SELECT consumer,status,COUNT(*)::bigint total,
               COUNT(*) FILTER(WHERE checksum_verified)::bigint checksum_verified
            FROM admin_release_consumers GROUP BY consumer,status ORDER BY consumer,status
            """);
        var out=new LinkedHashMap<String,Object>();out.put("asOf",Instant.now());out.put("sourceService","dts-content-builder");
        out.put("dataStatus","READY");out.put("releases",info);out.put("consumers",consumers);
        out.put("warnings",List.of("PREPARED or Kafka ACK alone does not prove consumer activation"));return ok(out);
    }
}
