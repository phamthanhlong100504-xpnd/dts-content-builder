package com.dts.content_builder.simulation;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
class SimulationBankServiceTest {
    final SimulationSourceCatalog source=new SimulationSourceCatalog(new ObjectMapper());
    final SimulationBankRepository repo=mock(SimulationBankRepository.class);
    final SimulationMediaClient media=mock(SimulationMediaClient.class);
    final SimulationBankService service=new SimulationBankService(source,repo,media);final UUID actor=UUID.randomUUID();
    void login(String role,String action) { SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor.toString(),null,List.of(new SimpleGrantedAuthority(role),new SimpleGrantedAuthority("PERM_simulation-scenarios:"+action)))); }
    Bank bank(Snapshot s,String status) { return new Bank(s,status,false,actor,java.time.Instant.now(),null,null); }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    @Test void studentCannotManageAndAdminNeedsExactAction() {
        login("ROLE_STUDENT","create");assertThrows(AccessDeniedException.class,() -> service.resolve("Bearer fixture"));
        login("ROLE_ADMIN","read");assertThrows(AccessDeniedException.class,() -> service.importBank(SimulationSourceCatalogTest.request("v"),"Bearer fixture"));
        assertThrows(AccessDeniedException.class,() -> service.publish("v","Bearer fixture"));verifyNoInteractions(repo,media);
    }
    @Test void mediaFailureCannotCreateDraft() {
        login("ROLE_ADMIN","create");doThrow(SimulationBankException.unavailable()).when(media).verify(any(Snapshot.class),anyString());
        assertThrows(SimulationBankException.class,() -> service.importBank(SimulationSourceCatalogTest.request("v"),"Bearer fixture"));verify(repo,never()).insert(any(),any());
    }
    @Test void duplicateImportIdempotentAndDifferentManifestConflictsWithoutNetwork() {
        login("ROLE_ADMIN","create");var request=SimulationSourceCatalogTest.request("v");Bank existing=bank(source.snapshot(request),"DRAFT");
        when(repo.find("v")).thenReturn(Optional.of(existing));assertEquals(existing,service.importBank(request,"Bearer fixture"));
        assertThrows(SimulationBankException.class,() -> service.importBank(SimulationSourceCatalogTest.request("v"),"Bearer fixture"));verifyNoInteractions(media);
    }
    @Test void mediaRecheckBlocksPublicationAndRepeatNeverReactivatesOldVersion() {
        login("ROLE_ADMIN","publish");var snapshot=source.snapshot(SimulationSourceCatalogTest.request("v"));when(repo.find("v")).thenReturn(Optional.of(bank(snapshot,"DRAFT")));
        doThrow(SimulationBankException.unavailable()).when(media).verify(any(Snapshot.class),anyString());
        assertThrows(SimulationBankException.class,() -> service.publish("v","Bearer fixture"));verify(repo,never()).publish(any(),any());
        when(repo.find("v")).thenReturn(Optional.of(bank(snapshot,"PUBLISHED")));clearInvocations(media);assertFalse(service.publish("v","Bearer fixture").current());verifyNoInteractions(media);
    }
    @Test void sourceNeverReturnsDraftOrMissingCurrent() {
        when(repo.find("draft")).thenReturn(Optional.of(bank(source.snapshot(SimulationSourceCatalogTest.request("draft")),"DRAFT")));
        assertEquals(404,assertThrows(SimulationBankException.class,() -> service.published("draft")).status());
        assertEquals(404,assertThrows(SimulationBankException.class,() -> service.published(null)).status());
    }
}
