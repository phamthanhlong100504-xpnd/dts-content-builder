package com.dts.content_builder.simulation;

import com.dts.content_builder.adminrelease.ReleaseReconciliationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimulationAdminPresetReviewAccessTest {
    private final JdbcTemplate db=mock(JdbcTemplate.class);
    private final ReleaseReconciliationService releases=mock(ReleaseReconciliationService.class);
    private final SimulationAdminPresetReviewService service=new SimulationAdminPresetReviewService(db,new ObjectMapper(),releases);
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void actor(String... grants){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            UUID.randomUUID().toString(),"",Arrays.stream(grants).map(SimpleGrantedAuthority::new).toList()));
    }
    @Test void learnerWithApproveGrantCannotReviewAnyPreset(){
        actor("PERM_simulation-exam-sets:approve","PERM_content-releases:approve");
        assertThrows(AccessDeniedException.class,()->service.review(UUID.randomUUID(),null));
        verifyNoInteractions(db,releases);
    }
    @Test void adminNeedsBothSubjectAndReleaseApproveGrants(){
        actor("ROLE_ADMIN","PERM_simulation-exam-sets:approve");
        assertThrows(AccessDeniedException.class,()->service.review(UUID.randomUUID(),null));
        verifyNoInteractions(db,releases);
    }
    @Test void nullDecisionAndWeakAttestationAreRejectedBeforeJdbc(){
        actor("ROLE_ADMIN","PERM_simulation-exam-sets:approve","PERM_content-releases:approve","PERM_content-releases:read");
        var missing=new SimulationAdminPresetReviewService.Request(UUID.randomUUID(),1,"a".repeat(64),null,false,"long enough independent review notes");
        assertEquals(400,assertThrows(SimulationBankException.class,()->service.review(UUID.randomUUID(),missing)).status());
        var unattested=new SimulationAdminPresetReviewService.Request(UUID.randomUUID(),1,"a".repeat(64),"APPROVED",false,"long enough independent review notes");
        var rejected=unattested;
        assertEquals(400,assertThrows(SimulationBankException.class,()->service.review(UUID.randomUUID(),rejected)).status());
        verifyNoInteractions(db,releases);
    }
    @Test void readRequiresBothReviewAndReleaseRead(){
        actor("ROLE_ADMIN","PERM_simulation-exam-sets:read");
        assertThrows(AccessDeniedException.class,()->service.read(UUID.randomUUID()));
        verifyNoInteractions(db,releases);
    }
}
