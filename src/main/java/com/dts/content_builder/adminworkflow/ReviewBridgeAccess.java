package com.dts.content_builder.adminworkflow;

import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** No inferred admin grants; require independent resource permissions. */
@Component
public final class ReviewBridgeAccess {
    static final Map<String,String> RESOURCES=Map.of(
        "OFFICIAL_BANK","questions", "CUSTOM_QUESTION","questions", "CHAPTER","chapters",
        "LEARNING_PROGRAM","learning-programs", "TRAFFIC_SIGN","traffic-signs", "MEMORY_TIP","memory-tips");
    String resource(String kind){
        String r=RESOURCES.get(kind);
        if(r==null)throw ReviewBridgeException.invalid("Unsupported content kind");
        return r;
    }
    UUID require(String kind,String... actions){
        String r=resource(kind);
        Authentication a=SecurityContextHolder.getContext().getAuthentication();
        if(a==null||!a.isAuthenticated()||a.getAuthorities().stream().noneMatch(g->
            g.getAuthority().equals("ROLE_ADMIN")||g.getAuthority().equals("PERM_admin-portal:enter")))
            throw ReviewBridgeException.forbidden();
        for(String action:actions)if(a.getAuthorities().stream().noneMatch(g->
            g.getAuthority().equals("PERM_"+r+":"+action)))throw ReviewBridgeException.forbidden();
        try{return UUID.fromString(a.getName());}catch(RuntimeException e){throw ReviewBridgeException.forbidden();}
    }
}
