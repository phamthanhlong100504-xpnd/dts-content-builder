package com.dts.content_builder.adminrelease;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class ReleaseReconciliationAccessTest {
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    private ReleaseReconciliationService service(JdbcTemplate db) {
        return new ReleaseReconciliationService(db,new ReleaseAccess());
    }
    private void login(String... grants) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),null,
            java.util.Arrays.stream(grants).map(x->new SimpleGrantedAuthority("PERM_"+x)).toList()));
    }
    @Test void anonymousCannotQueryOrEnumerateReleases() {
        JdbcTemplate db=mock(JdbcTemplate.class);
        assertThrows(ReleaseException.class,()->service(db).reconcile(UUID.randomUUID()));
        verifyNoInteractions(db);
    }
    @Test void learnerGrantWithoutPortalCannotQuery() {
        JdbcTemplate db=mock(JdbcTemplate.class);
        login("content-releases:read","simulation-scenarios:publish");
        assertThrows(ReleaseException.class,()->service(db).reconcile(UUID.randomUUID()));
        verifyNoInteractions(db);
    }
    @Test void adminRoleAloneDoesNotGrantReadAccess() {
        JdbcTemplate db=mock(JdbcTemplate.class);
        login("admin-portal:enter","simulation-scenarios:publish");
        assertThrows(ReleaseException.class,()->service(db).reconcile(UUID.randomUUID()));
        verifyNoInteractions(db);
    }
    @Test void invalidIdIsRejectedAfterGrantWithoutDatabaseRead() {
        JdbcTemplate db=mock(JdbcTemplate.class);
        login("admin-portal:enter","content-releases:read");
        assertThrows(ReleaseException.class,()->service(db).reconcile(null));
        verifyNoInteractions(db);
    }
}
