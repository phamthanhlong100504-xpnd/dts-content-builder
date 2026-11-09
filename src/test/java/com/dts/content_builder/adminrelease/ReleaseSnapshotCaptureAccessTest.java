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

class ReleaseSnapshotCaptureAccessTest {
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    @Test void anonymousCannotCaptureOrReadBeforeAnyDatabaseAccess() {
        JdbcTemplate db=mock(JdbcTemplate.class);
        var service=new ReleaseSnapshotCaptureService(db,new ReleaseAccess(),null);
        SecurityContextHolder.clearContext();
        assertThrows(ReleaseException.class,()->service.capture(UUID.randomUUID(),
            new ReleaseSnapshotCaptureModel.CaptureRequest(1,"a".repeat(64))));
        assertThrows(ReleaseException.class,()->service.read(UUID.randomUUID()));
        verifyNoInteractions(db);
    }
    @Test void learnerWithReleaseGrantIsStillDenied() {
        JdbcTemplate db=mock(JdbcTemplate.class);
        var service=new ReleaseSnapshotCaptureService(db,new ReleaseAccess(),null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),null,
            java.util.List.of(new SimpleGrantedAuthority("PERM_content-releases:update"),
                new SimpleGrantedAuthority("PERM_content-releases:read"),
                new SimpleGrantedAuthority("PERM_simulation-scenarios:publish"))));
        assertThrows(ReleaseException.class,()->service.capture(UUID.randomUUID(),
            new ReleaseSnapshotCaptureModel.CaptureRequest(1,"a".repeat(64))));
        verifyNoInteractions(db);
    }
    @Test void missingContentPublishGrantIsDenied() {
        JdbcTemplate db=mock(JdbcTemplate.class);
        var service=new ReleaseSnapshotCaptureService(db,new ReleaseAccess(),null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),null,
            java.util.List.of(new SimpleGrantedAuthority("PERM_admin-portal:enter"),
                new SimpleGrantedAuthority("PERM_content-releases:update"),
                new SimpleGrantedAuthority("PERM_content-releases:read"))));
        assertThrows(ReleaseException.class,()->service.capture(UUID.randomUUID(),
            new ReleaseSnapshotCaptureModel.CaptureRequest(1,"a".repeat(64))));
        verifyNoInteractions(db);
    }
}
