package com.dts.content_builder.adminreport;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** BE06-09: owner-scoped, no-store operational evidence. No cross-service success is inferred. */
@RestController
public class AdminOperationalStatusController {
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    public AdminOperationalStatusController(org.springframework.jdbc.core.JdbcTemplate jdbc) { this.jdbc=jdbc; }

    @GetMapping("/api/v1/content-builder/admin/operations/status")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') and hasAuthority('PERM_system-status:read')")
    public ResponseEntity<Map<String,Object>> status() {

        Long banks=jdbc.queryForObject("SELECT COUNT(*) FROM simulation_banks WHERE is_current=TRUE AND status='PUBLISHED'",Long.class);
        Long presets=jdbc.queryForObject("SELECT COUNT(*) FROM simulation_preset_versions WHERE is_current=TRUE AND status='PUBLISHED'",Long.class);
        var out=new LinkedHashMap<String,Object>();out.put("sourceService","dts-content-builder");out.put("asOf",Instant.now());
        out.put("dataStatus","PARTIAL");
        out.put("localContentStatus",banks!=null && banks==1 && presets!=null && presets==15?"READY":"PARTIAL");
        out.put("publishedCurrentSimulationBanks",banks);out.put("publishedCurrentSimulationPresets",presets);
        out.put("databaseRead","READY");out.put("practiceConsumerActivation","NOT_CHECKED");
        out.put("warnings",List.of("15 is the verified V1 target, not an invented publication count",
            "Consumer activation must be verified at its owning service"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(out);
    }
}
