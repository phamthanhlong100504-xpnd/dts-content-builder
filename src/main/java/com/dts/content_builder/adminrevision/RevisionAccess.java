package com.dts.content_builder.adminrevision;

import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** New endpoints do not weaken legacy ROLE_ADMIN gates. No permission grants are inferred
 * from a role name alone, and every operation is checked again on the backend.
 */
@Component
final class RevisionAccess {
    static final Set<String> RESOURCES = Set.of("questions", "chapters", "learning-programs",
        "traffic-signs", "memory-tips", "simulation-scenarios",
        "simulation-exam-sets", "simulation-guide");
    UUID require(String resourceType, String action) {
        if (!RESOURCES.contains(resourceType)) throw RevisionException.invalid("Unsupported resourceType");
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() ||
                auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("PERM_admin-portal:enter")) ||
                auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("PERM_" + resourceType + ":" + action))) {
            throw RevisionException.forbidden();
        }
        try { return UUID.fromString(auth.getName()); }
        catch (RuntimeException e) { throw RevisionException.forbidden(); }
    }
    UUID audit() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() ||
            auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("PERM_admin-portal:enter")) ||
            auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("PERM_admin-audit:read")))
            throw RevisionException.forbidden();
        try { return UUID.fromString(auth.getName()); }
        catch (RuntimeException e) { throw RevisionException.forbidden(); }
    }
}
