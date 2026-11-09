package com.dts.content_builder.admincontent;

import static com.dts.content_builder.admincontent.AdminSourceCreationModel.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class AdminSourceCreationServiceTest {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    AdminSourceCreationService service=new AdminSourceCreationService(jdbc,new ObjectMapper(),new AdminContentAccess());
    static final Request DRAFT=new Request("Chương nguồn thử nghiệm",null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,"admin-new-v2");
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void login(String...grants){SecurityContextHolder.getContext().setAuthentication(
      new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(),null,
        java.util.Arrays.stream(grants).map(SimpleGrantedAuthority::new).toList()));}
    @Test void noAdminGrantMeansNoDatabaseWrites(){
        login("ROLE_STUDENT","PERM_chapters:create");
        assertThrows(AdminContentException.class,()->service.create("CHAPTER",DRAFT));
        verifyNoInteractions(jdbc);
        login("ROLE_ADMIN");
        assertThrows(AdminContentException.class,()->service.create("CHAPTER",DRAFT));
        verifyNoInteractions(jdbc);
    }
    @Test void newChapterIsAlwaysDraft(){
        login("ROLE_ADMIN","PERM_chapters:create");
        var created=service.create("CHAPTER",DRAFT);
        assertEquals("DRAFT",created.state());assertEquals("CHAPTER",created.kind());
        var sql=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc,times(1)).update(sql.capture(),any(Object[].class));
        assertTrue(sql.getValue().contains("INSERT INTO admin_editor_drafts"));
        assertFalse(sql.getValue().contains("INSERT INTO chapters"));
        assertTrue(sql.getValue().contains("'NEW'"));
        assertFalse(sql.getValue().contains("PUBLISHED"));
    }
    @Test void invalidQuestionDoesNotWrite(){
        login("ROLE_ADMIN","PERM_questions:create");
        assertThrows(AdminContentException.class,()->service.create("CUSTOM_QUESTION",DRAFT));
        verifyNoInteractions(jdbc);
    }
}
