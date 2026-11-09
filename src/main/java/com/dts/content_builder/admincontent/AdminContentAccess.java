package com.dts.content_builder.admincontent;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
final class AdminContentAccess {
    UUID require(String kind,String action){
        String resource=AdminContentRules.resource(kind);
        Authentication a=SecurityContextHolder.getContext().getAuthentication();
        if(a==null || !a.isAuthenticated() || a.getAuthorities().stream().noneMatch(g ->
             g.getAuthority().equals("ROLE_ADMIN") || g.getAuthority().equals("PERM_admin-portal:enter")) ||
           a.getAuthorities().stream().noneMatch(g ->g.getAuthority().equals("PERM_"+resource+":"+action)))
            throw AdminContentException.forbidden();
        try {return UUID.fromString(a.getName());}catch(RuntimeException e){throw AdminContentException.forbidden();}
    }
}
