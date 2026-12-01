package com.dts.content_builder.adminreport;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import java.util.List;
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

    @Test void auditAndSyncReturnCompatibleEmptyResponsesWithoutAdminTables() {
        var db=org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var controller=new AdminContentSummaryController(db);

        var auditReply=controller.audit(0,30,null,null);
        assertEquals("no-store",auditReply.getHeaders().getFirst("Cache-Control"));
        assertEquals(List.of(),auditReply.getBody().get("items"));
        assertEquals(false,auditReply.getBody().get("hasMore"));

        var syncReply=controller.sync();
        assertEquals("no-store",syncReply.getHeaders().getFirst("Cache-Control"));
        assertEquals(List.of(),syncReply.getBody().get("releases"));
        assertEquals(List.of(),syncReply.getBody().get("consumers"));
        org.mockito.Mockito.verifyNoInteractions(db);
    }
}
