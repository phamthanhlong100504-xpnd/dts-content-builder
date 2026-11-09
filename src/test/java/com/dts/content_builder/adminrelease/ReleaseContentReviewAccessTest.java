package com.dts.content_builder.adminrelease;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class ReleaseContentReviewAccessTest {
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void login(String... grants){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),null,java.util.Arrays.stream(grants)
                .map(g->new SimpleGrantedAuthority("PERM_"+g)).toList()));
    }
    private ReleaseContentReviewService service(JdbcTemplate db){
        return new ReleaseContentReviewService(db,new ReleaseAccess());
    }
    private ReleaseContentReviewModel.ReviewRequest request(){
        return new ReleaseContentReviewModel.ReviewRequest(2,"a".repeat(64),"APPROVED",
            "I reviewed the complete simulation and scoring timeline.",true);
    }
    @Test void anonymousCannotReviewOrReadBeforeDatabaseAccess(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        assertThrows(ReleaseException.class,()->service(db).review(UUID.randomUUID(),request()));
        assertThrows(ReleaseException.class,()->service(db).read(UUID.randomUUID()));
        verifyNoInteractions(db);
    }
    @Test void learnerCannotReviewEvenWithApproveGrants(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        login("content-releases:approve","content-releases:read","simulation-scenarios:approve");
        assertThrows(ReleaseException.class,()->service(db).review(UUID.randomUUID(),request()));
        verifyNoInteractions(db);
    }
    @Test void reviewerNeedsBothReleaseAndSubjectApproval(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        login("admin-portal:enter","content-releases:read","content-releases:approve");
        assertThrows(ReleaseException.class,()->service(db).review(UUID.randomUUID(),request()));
        verifyNoInteractions(db);
        login("admin-portal:enter","content-releases:read","simulation-scenarios:approve");
        assertThrows(ReleaseException.class,()->service(db).review(UUID.randomUUID(),request()));
        verifyNoInteractions(db);
    }
    @Test void approvalRequiresExplicitAttestationAndDetailedNotes(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        login("admin-portal:enter","content-releases:read","content-releases:approve","simulation-scenarios:approve");
        assertThrows(ReleaseException.class,()->service(db).review(UUID.randomUUID(),
            new ReleaseContentReviewModel.ReviewRequest(2,"a".repeat(64),"APPROVED","short",true)));
        assertThrows(ReleaseException.class,()->service(db).review(UUID.randomUUID(),
            new ReleaseContentReviewModel.ReviewRequest(2,"a".repeat(64),"APPROVED",
                "I have checked the entire bank and timeline.",false)));
        verifyNoInteractions(db);
    }
}
