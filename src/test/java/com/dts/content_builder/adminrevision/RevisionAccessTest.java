package com.dts.content_builder.adminrevision;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;

class RevisionAccessTest {
    private final RevisionAccess access = new RevisionAccess();
    private final UUID actor = UUID.randomUUID();
    void auth(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(actor.toString(), null,
                List.of(authorities).stream().map(SimpleGrantedAuthority::new).toList()));
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    @Test void noAuthenticationIsDenied() {
        assertEquals(403, assertThrows(RevisionException.class, () -> access.require("questions", "read")).status.value());
    }
    @Test void adminRoleByItselfDoesNotBypassGrant() {
        auth("ROLE_ADMIN");
        assertEquals(403, assertThrows(RevisionException.class, () -> access.require("questions", "approve")).status.value());
    }
    @Test void preciseResourceAndVerbRequired() {
        auth("ROLE_ADMIN", "PERM_questions:read", "PERM_admin-audit:read");
        assertEquals(actor, access.require("questions", "read"));
        assertEquals(403, assertThrows(RevisionException.class, () -> access.require("questions", "approve")).status.value());
        assertEquals(403, assertThrows(RevisionException.class, () -> access.require("chapters", "read")).status.value());
        assertEquals(actor, access.audit());
    }
    @Test void learnerQuestionReadDoesNotOpenRevisionEndpoints() {
        auth("ROLE_STUDENT", "PERM_questions:read");
        assertEquals(403, assertThrows(RevisionException.class, () -> access.require("questions", "read")).status.value());
    }
    @Test void foreignResourceIsNotRouteToAnotherService() {
        auth("ROLE_ADMIN", "PERM_official-exams:create");
        assertEquals(400, assertThrows(RevisionException.class, () -> access.require("official-exams", "create")).status.value());
    }
}
