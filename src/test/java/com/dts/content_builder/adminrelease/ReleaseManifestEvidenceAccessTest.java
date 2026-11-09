package com.dts.content_builder.adminrelease;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReleaseManifestEvidenceAccessTest {
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void anonymousCannotQueryCandidateOrRelease() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        var service=new ReleaseManifestEvidenceService(jdbc,new ReleaseAccess(),new ObjectMapper());
        assertEquals(403,assertThrows(ReleaseException.class,()->service.inspect(UUID.randomUUID())).status.value());
        verifyNoInteractions(jdbc);
    }
    @Test void learnerGrantAloneCannotInspect() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),null,List.of(new SimpleGrantedAuthority("PERM_content-releases:read"))));
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        var service=new ReleaseManifestEvidenceService(jdbc,new ReleaseAccess(),new ObjectMapper());
        assertEquals(403,assertThrows(ReleaseException.class,()->service.inspect(UUID.randomUUID())).status.value());
        verifyNoInteractions(jdbc);
    }
    @Test void adminWithoutReadCannotQuery() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),null,List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        var service=new ReleaseManifestEvidenceService(jdbc,new ReleaseAccess(),new ObjectMapper());
        assertEquals(403,assertThrows(ReleaseException.class,()->service.inspect(UUID.randomUUID())).status.value());
        verifyNoInteractions(jdbc);
    }
}
