package com.dts.content_builder.simulation;

import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Subject-based capability checks; a role alone never grants a mutating operation. */
final class SimulationAdminAccess {
    private SimulationAdminAccess() {}
    static UUID require(String resource,String action) {
        Authentication auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() ||
           auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("PERM_admin-portal:enter")) ||
           auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("PERM_"+resource+":"+action)))
            throw new AccessDeniedException("Simulation Admin capability required");
        try {return UUID.fromString(auth.getName());}
        catch(RuntimeException ex){throw new AccessDeniedException("Invalid authenticated actor");}
    }
}
