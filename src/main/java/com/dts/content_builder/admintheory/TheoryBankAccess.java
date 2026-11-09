package com.dts.content_builder.admintheory;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** No access from a learner JWT, nor from ROLE_ADMIN without an explicit grant. */
@Component
final class TheoryBankAccess {
    UUID require(String action) {
        Authentication auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() || auth.getAuthorities().stream().noneMatch(a->
                a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("PERM_admin-portal:enter")) ||
           auth.getAuthorities().stream().noneMatch(a->a.getAuthority().equals("PERM_questions:"+action)))
            throw TheoryBankException.forbidden();
        try {return UUID.fromString(auth.getName());}
        catch(RuntimeException e){throw TheoryBankException.forbidden();}
    }
}
