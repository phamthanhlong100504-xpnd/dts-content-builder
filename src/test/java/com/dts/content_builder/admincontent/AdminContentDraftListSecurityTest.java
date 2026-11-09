package com.dts.content_builder.admincontent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.UUID;
import java.util.Arrays;

class AdminContentDraftListSecurityTest {
  final JdbcTemplate db=mock(JdbcTemplate.class);
  final AdminContentService service=new AdminContentService(db,new ObjectMapper(),new AdminContentAccess());
  @AfterEach void clear(){SecurityContextHolder.clearContext();}
  void login(String... authorities){
      SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
          UUID.randomUUID().toString(),null,Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
  }
  @Test void anonymousOrLearnerCannotReadDraftCatalog(){
      assertThrows(AdminContentException.class,()->service.listDrafts("CUSTOM_QUESTION",null,0,20));
      login("PERM_questions:read");
      assertThrows(AdminContentException.class,()->service.listDrafts("CUSTOM_QUESTION",null,0,20));
      verifyNoInteractions(db);
  }
  @Test void adminNeedsExactKindGrant(){
      login("ROLE_ADMIN","PERM_questions:read");
      assertThrows(AdminContentException.class,()->service.listDrafts("TRAFFIC_SIGN",null,0,20));
      verifyNoInteractions(db);
  }
  @Test void rejectBadFiltersBeforeQuery(){
      login("ROLE_ADMIN","PERM_questions:read");
      assertThrows(AdminContentException.class,()->service.listDrafts("CUSTOM_QUESTION","PUBLISHED",0,20));
      assertThrows(AdminContentException.class,()->service.listDrafts("CUSTOM_QUESTION",null,-1,20));
      assertThrows(AdminContentException.class,()->service.listDrafts("CUSTOM_QUESTION",null,0,101));
      assertThrows(AdminContentException.class,()->service.listDrafts("CUSTOM_QUESTION",null,Integer.MAX_VALUE,100));
      verifyNoInteractions(db);
  }
}
