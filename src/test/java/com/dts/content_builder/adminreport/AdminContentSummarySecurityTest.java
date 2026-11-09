package com.dts.content_builder.adminreport;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import static org.junit.jupiter.api.Assertions.*;

class AdminContentSummarySecurityTest {
    @Test void dedicatedAdminPermissionsRequired() throws Exception {
        var controller=AdminContentSummaryController.class;
        for(var entry:java.util.Map.of("summary","PERM_reports:read",
                "audit","PERM_audit:read","sync","PERM_integrations:read").entrySet()) {
            var method=java.util.Arrays.stream(controller.getDeclaredMethods())
                    .filter(m->m.getName().equals(entry.getKey())).findFirst().orElseThrow();
            PreAuthorize policy=method.getAnnotation(PreAuthorize.class);
            assertNotNull(policy);assertTrue(policy.value().contains("ROLE_ADMIN"));
            assertTrue(policy.value().contains(entry.getValue()));
        }
    }
    @Test void consolidatedAuditMustNotShadowRevisionAuditApi() {
        var existing = java.util.Arrays.stream(
                com.dts.content_builder.adminrevision.RevisionController.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("audit")).findFirst().orElseThrow();
        var consolidated = java.util.Arrays.stream(AdminContentSummaryController.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("audit")).findFirst().orElseThrow();
        assertArrayEquals(new String[]{"/audit-logs"},
                existing.getAnnotation(GetMapping.class).value());
        assertArrayEquals(new String[]{"/audit-streams"},
                consolidated.getAnnotation(GetMapping.class).value());
    }

    @Test void consolidatedAuditReturnsOnlyReasonPresenceNotFreeText() {
        var db=org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.mockito.Mockito.when(db.queryForList(org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.any(Object[].class))).thenReturn(java.util.List.of());
        var reply=new AdminContentSummaryController(db).audit(0,30,null,null);
        assertEquals("no-store",reply.getHeaders().getFirst("Cache-Control"));
        var sql=org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(db).queryForList(sql.capture(),org.mockito.ArgumentMatchers.any(Object[].class));
        assertTrue(sql.getValue().contains("(reason IS NOT NULL) AS \"reasonPresent\""));
        assertFalse(sql.getValue().contains("result,reason,correlation_id,service"));
    }

}
