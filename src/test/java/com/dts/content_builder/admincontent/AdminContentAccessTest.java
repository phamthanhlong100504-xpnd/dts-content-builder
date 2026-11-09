package com.dts.content_builder.admincontent;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;

class AdminContentAccessTest {
 final AdminContentAccess access=new AdminContentAccess();
 @AfterEach void clear(){SecurityContextHolder.clearContext();}
 void login(String... grants){
    SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(),null,
       java.util.Arrays.stream(grants).map(SimpleGrantedAuthority::new).toList()));
 }
 @Test void anonymousCannotRead(){assertThrows(AdminContentException.class,()->access.require("TRAFFIC_SIGN","read"));}
 @Test void learnerGrantCannotEnterAdmin(){login("PERM_traffic-signs:read");assertThrows(AdminContentException.class,()->access.require("TRAFFIC_SIGN","read"));}
 @Test void adminWithoutSpecificGrantCannotRead(){login("ROLE_ADMIN");assertThrows(AdminContentException.class,()->access.require("TRAFFIC_SIGN","read"));}
 @Test void editorNeedsEditGrant(){login("ROLE_ADMIN","PERM_memory-tips:read");assertThrows(AdminContentException.class,()->access.require("MEMORY_TIP","update"));}
 @Test void permittedAdminCanRead(){login("ROLE_ADMIN","PERM_memory-tips:read");assertTrue(access.require("MEMORY_TIP","read")!=null);}
}
