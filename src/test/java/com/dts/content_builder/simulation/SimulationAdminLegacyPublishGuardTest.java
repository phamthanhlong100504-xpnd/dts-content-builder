package com.dts.content_builder.simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SimulationAdminLegacyPublishGuardTest {
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void editedBankCannotBePublishedThroughPortableSourceOnlyEndpoint(){
        UUID actor=UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            actor.toString(),"",List.of(new SimpleGrantedAuthority("ROLE_ADMIN"),
            new SimpleGrantedAuthority("PERM_simulation-scenarios:publish"))));
        var source=new SimulationSourceCatalog(new ObjectMapper());
        var original=source.snapshot(SimulationSourceCatalogTest.request("edited-bank"));
        var updated=new java.util.ArrayList<>(original.scenarios());
        Scenario before=updated.get(0);
        updated.set(0,new Scenario(before.scenarioId(),before.scenarioNumber(),before.chapterId(),
            before.title()+" (edited)",before.durationMs(),before.videoMediaId(),before.thumbnailMediaId(),
            before.hazardSign(),before.recognitionTip(),before.scoringTimeline(),before.video(),before.thumbnail()));
        Snapshot changed=new Snapshot(original.bankVersion(),original.contentVersion(),original.assetVersion(),
            original.scoringVersion(),original.sourceSha256(),original.assetManifestSha256(),
            "f".repeat(64),original.chapters(),List.copyOf(updated));
        var repo=mock(SimulationBankRepository.class);var media=mock(SimulationMediaClient.class);
        when(repo.find(original.bankVersion())).thenReturn(Optional.of(new Bank(changed,"DRAFT",false,actor,java.time.Instant.now(),null,null)));
        var service=new SimulationBankService(source,repo,media);
        var failure=assertThrows(SimulationBankException.class,()->service.publish(original.bankVersion(),"Bearer token"));
        assertEquals(409,failure.status());
        verify(repo,never()).publish(any(),any());verifyNoInteractions(media);
    }
}
