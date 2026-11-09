package com.dts.content_builder.admintheory;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TheoryBankAccessTest {
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void authenticate(String... authorities){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),null,List.of(authorities).stream().map(SimpleGrantedAuthority::new).toList()));
    }
    @Test void anonymousCannotEnumerateBeforeJdbc(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        var service=new TheoryBankService(db,new ObjectMapper(),new TheoryBankAccess());
        assertThrows(TheoryBankException.class,service::versions);
        verifyNoInteractions(db);
    }
    @Test void learnerWithQuestionReadGrantIsDenied(){
        authenticate("PERM_questions:read");
        JdbcTemplate db=mock(JdbcTemplate.class);
        var service=new TheoryBankService(db,new ObjectMapper(),new TheoryBankAccess());
        assertThrows(TheoryBankException.class,service::versions);
        verifyNoInteractions(db);
    }
    @Test void adminRoleWithoutExplicitGrantIsDenied(){
        authenticate("ROLE_ADMIN");
        var service=new TheoryBankService(mock(JdbcTemplate.class),new ObjectMapper(),new TheoryBankAccess());
        assertThrows(TheoryBankException.class,service::versions);
    }
    @Test void adminReaderCannotCreateDraft(){
        authenticate("PERM_admin-portal:enter","PERM_questions:read");
        JdbcTemplate db=mock(JdbcTemplate.class);
        var service=new TheoryBankService(db,new ObjectMapper(),new TheoryBankAccess());
        assertThrows(TheoryBankException.class,()->service.cloneDraft(TheoryBankRules.V1,
            new TheoryBankModel.CreateDraft(TheoryBankRules.V1,"dts-2026-600-v2")));
        verifyNoInteractions(db);
    }
}
