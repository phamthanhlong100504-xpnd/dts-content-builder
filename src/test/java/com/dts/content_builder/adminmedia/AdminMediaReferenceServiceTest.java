package com.dts.content_builder.adminmedia;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

class AdminMediaReferenceServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AdminMediaReferenceService service = new AdminMediaReferenceService(jdbc);

    @AfterEach void clearSecurity() { SecurityContextHolder.clearContext(); }

    private void auth(String... grants) {
        var authorities = java.util.Arrays.stream(grants).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(UUID.randomUUID(), null, authorities));
    }

    @Test void unauthenticatedIsForbiddenWithoutDatabaseAccess() {
        var err = assertThrows(ResponseStatusException.class,
            () -> service.inspect(UUID.randomUUID()));
        assertEquals(HttpStatus.FORBIDDEN, err.getStatusCode());
        verifyNoInteractions(jdbc);
    }

    @Test void learnerReadPermissionIsNotAnAdminPermission() {
        auth("PERM_media:read", "ROLE_STUDENT");
        assertThrows(ResponseStatusException.class, () -> service.inspect(UUID.randomUUID()));
        verifyNoInteractions(jdbc);
    }

    @Test void adminRoleWithoutMediaReadIsNotEnough() {
        auth("ROLE_ADMIN");
        assertThrows(ResponseStatusException.class, () -> service.inspect(UUID.randomUUID()));
        verifyNoInteractions(jdbc);
    }

    @SuppressWarnings("unchecked")
    @Test void emptyKnownReferencesNeverAuthorizesRetirement() {
        auth("ROLE_ADMIN", "PERM_media:read");
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object.class))).thenReturn(List.of());
        UUID id = UUID.randomUUID();
        var result = service.inspect(id);
        assertEquals(id, result.mediaId());
        assertEquals(0, result.knownReferenceCount());
        assertFalse(result.verified());
        assertFalse(result.canRetire());
        assertFalse(result.truncated());
        assertEquals("HISTORICAL_CONSUMER_REFERENCES_NOT_VERIFIED", result.reasonCode());
        verify(jdbc, times(4)).query(anyString(), any(RowMapper.class), any(Object.class));
    }
}
