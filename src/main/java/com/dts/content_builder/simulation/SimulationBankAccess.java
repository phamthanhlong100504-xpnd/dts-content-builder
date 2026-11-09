package com.dts.content_builder.simulation;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
final class SimulationBankAccess {
    private SimulationBankAccess() { }
    static UUID require(String action) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !a.isAuthenticated()
                || a.getAuthorities().stream().noneMatch(x -> x.getAuthority().equals("ROLE_ADMIN"))
                || a.getAuthorities().stream().noneMatch(x -> x.getAuthority().equals("PERM_simulation-scenarios:" + action)))
            throw new AccessDeniedException("Simulation bank permission required");
        try { return UUID.fromString(a.getName()); }
        catch (IllegalArgumentException e) { throw new AccessDeniedException("Invalid actor"); }
    }
}
