package com.dts.content_builder.guide;

import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

final class GuideAccess {
    private GuideAccess() { }
    static UUID require(String action) {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if (auth==null || !auth.isAuthenticated() || auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("PERM_"+(action.equals("current")?"simulations:read":"simulation-guides:"+action)))
                || (!action.equals("current") && auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("ROLE_ADMIN"))))
            throw new AccessDeniedException("Guide permission required");
        try { return UUID.fromString(auth.getName()); }
        catch (IllegalArgumentException e) { throw new AccessDeniedException("Invalid guide actor"); }
    }
}
