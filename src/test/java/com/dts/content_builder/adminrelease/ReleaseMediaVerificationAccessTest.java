package com.dts.content_builder.adminrelease;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;

class ReleaseMediaVerificationAccessTest {
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private final JdbcTemplate db=mock(JdbcTemplate.class);
    private final MediaProofGateway gateway=mock(MediaProofGateway.class);
    private ReleaseMediaVerificationService service(){
        return new ReleaseMediaVerificationService(db,new ReleaseAccess(),
            mock(ReleaseReconciliationService.class),mock(ReleaseMediaProofLedger.class),
            gateway,mock(PlatformTransactionManager.class));
    }
    private void login(String...grants){
        var auth=java.util.Arrays.stream(grants)
            .map(g->new SimpleGrantedAuthority("PERM_"+g)).toList();
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(),null,auth));
    }
    @Test void anonymousRejectedBeforeDatabaseOrNetwork(){
        assertThrows(ReleaseException.class,()->service().verifyBatch(UUID.randomUUID(),4,"Bearer abc.def.ghi.valid-looking-signature"));
        verifyNoInteractions(db,gateway);
    }
    @Test void learnerRejectedEvenWithReleaseGrants(){
        login("content-releases:update","content-releases:read","simulation-scenarios:publish");
        assertThrows(ReleaseException.class,()->service().verifyBatch(UUID.randomUUID(),4,"Bearer abc.def.ghi.valid-looking-signature"));
        verifyNoInteractions(db,gateway);
    }
    @Test void badHeaderAndBatchLimitRejectedBeforeAnyNetwork(){
        login("admin-portal:enter","content-releases:update","content-releases:read","simulation-scenarios:publish");
        assertThrows(ReleaseException.class,()->service().verifyBatch(UUID.randomUUID(),5,"Bearer abc.def.ghi.valid-looking-signature"));
        assertThrows(ReleaseException.class,()->service().verifyBatch(UUID.randomUUID(),1,"Bearer bad\nvalue"));
        verifyNoInteractions(db,gateway);
    }
}
