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
        data.put("simulationPresets",jdbc.queryForList("SELECT bank_version,status,COUNT(*)::bigint total FROM simulation_presets GROUP BY bank_version,status ORDER BY bank_version,status"));
        data.put("releases",List.of());
        data.put("revisionStates",List.of());
        return ok(data);
    }
    @PreAuthorize("hasAuthority('ROLE_ADMIN') and hasAuthority('PERM_audit:read')")
    @GetMapping("/audit-streams")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Map<String,Object>> audit(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="30") int size,
            @RequestParam(required=false) String resourceType,@RequestParam(required=false) UUID actorId){
        if(page<0||size<1||size>100||page>100000)throw new IllegalArgumentException("Invalid pagination");
        if(resourceType!=null && !resourceType.matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalArgumentException("Invalid resourceType");
        var out=new LinkedHashMap<String,Object>();out.put("asOf",Instant.now());out.put("sourceService","dts-content-builder");
        out.put("dataStatus","READY");out.put("page",page);out.put("size",size);out.put("hasMore",false);out.put("items",List.of());
        out.put("coverage",List.of());
        out.put("warnings",List.of("Admin audit and governance tables removed; no audit stream rows recorded"));return ok(out);
    }
    @PreAuthorize("hasAuthority('ROLE_ADMIN') and hasAuthority('PERM_integrations:read') and hasAuthority('PERM_content-releases:read')")
    @GetMapping("/integrations/content-sync")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<Map<String,Object>> sync(){
        var out=new LinkedHashMap<String,Object>();out.put("asOf",Instant.now());out.put("sourceService","dts-content-builder");
        out.put("dataStatus","READY");out.put("releases",List.of());out.put("consumers",List.of());
        out.put("warnings",List.of("Release ledger disabled; admin release tables removed"));return ok(out);
    }
}
