package com.dts.content_builder.adminrelease;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Every new release endpoint checks both Admin portal membership and the exact grant. */
@Component
final class ReleaseAccess {
    UUID require(String capability) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() ||
            auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("PERM_admin-portal:enter")) ||
            auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("PERM_"+capability)))
            throw ReleaseException.denied();
        try {return UUID.fromString(auth.getName());}
        catch (RuntimeException ex) {throw ReleaseException.denied();}
    }
    UUID forCreation(String resourceType) {
        UUID actor = require("content-releases:create");
        if (!ResourceMapping.isSupportedResource(resourceType)) throw ReleaseException.invalid("Unsupported release resource");
        require(resourceType+":publish");
        return actor;
    }
}
