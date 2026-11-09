package com.dts.content_builder.simulation;

import com.dts.content_builder.adminrelease.ReleasePracticeGateway;
import com.dts.content_builder.adminrelease.ReleaseReconciliationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimulationAdminActivationAccessTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final ReleasePracticeGateway gateway=mock(ReleasePracticeGateway.class);
    private final SimulationAdminActivationService service=new SimulationAdminActivationService(
        jdbc,new ObjectMapper(),mock(SimulationBankRepository.class),mock(SimulationPresetRepository.class),
        mock(ReleaseReconciliationService.class),gateway,mock(PlatformTransactionManager.class));
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void login(String... permissions){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),"",Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList()));
    }
    @Test void anonymousAndLearnerCannotActivateOrContactPractice(){
        assertThrows(AccessDeniedException.class,()->service.activate(UUID.randomUUID(),UUID.randomUUID()));
        login("PERM_simulation-scenarios:publish","PERM_simulation-exam-sets:publish", "PERM_content-releases:publish");
        assertThrows(AccessDeniedException.class,()->service.activate(UUID.randomUUID(),UUID.randomUUID()));
        verifyNoInteractions(gateway,jdbc);
    }
    @Test void contentPublisherWithoutPresetApprovalCannotActivate(){
        login("ROLE_ADMIN","PERM_simulation-scenarios:publish","PERM_content-releases:publish","PERM_content-releases:read");
        assertThrows(AccessDeniedException.class,()->service.activate(UUID.randomUUID(),UUID.randomUUID()));
        verifyNoInteractions(gateway,jdbc);
    }
    @Test void practiceUnavailableCannotChangeDatabase(){
        login("ROLE_ADMIN","PERM_simulation-scenarios:publish","PERM_simulation-exam-sets:publish",
            "PERM_content-releases:publish","PERM_content-releases:read");
        UUID id=UUID.randomUUID();when(gateway.status(id)).thenThrow(new IllegalStateException("test network unavailable"));
        assertEquals(503,assertThrows(SimulationBankException.class,
            ()->service.activate(UUID.randomUUID(),id)).status());
        verifyNoInteractions(jdbc);
    }
}
