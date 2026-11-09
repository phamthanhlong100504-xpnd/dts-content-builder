package com.dts.content_builder.simulation;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;

class SimulationAdminPermissionsTest {
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void actor(String... permissions){
        var roles=java.util.Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(),"",roles));
    }
    @Test void adminRoleAloneDoesNotGrantSimulationWrite(){
        actor("ROLE_ADMIN");
        assertThrows(AccessDeniedException.class,()->SimulationAdminAccess.require("simulation-scenarios","update"));
    }
    @Test void grantWithoutAdminPortalDoesNotGrantSimulationWrite(){
        actor("PERM_simulation-scenarios:update");
        assertThrows(AccessDeniedException.class,()->SimulationAdminAccess.require("simulation-scenarios","update"));
    }
    @Test void readDoesNotImplicitlyGrantPublication(){
        actor("ROLE_ADMIN","PERM_simulation-scenarios:read");
        assertThrows(AccessDeniedException.class,()->SimulationAdminAccess.require("simulation-scenarios","publish"));
    }
    @Test void explicitGrantAllowsOnlyTheSubject(){
        actor("ROLE_ADMIN","PERM_simulation-exam-sets:update");
        assertNotNull(SimulationAdminAccess.require("simulation-exam-sets","update"));
        assertThrows(AccessDeniedException.class,()->SimulationAdminAccess.require("simulation-scenarios","update"));
    }
}
