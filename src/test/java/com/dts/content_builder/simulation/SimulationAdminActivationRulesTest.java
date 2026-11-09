package com.dts.content_builder.simulation;

import com.dts.content_builder.adminrelease.ReleasePracticeGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.Test;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
import static com.dts.content_builder.simulation.SimulationPresetModel.*;
import static org.junit.jupiter.api.Assertions.*;

/** Does not touch local/prod DB; verifies publication's independent structural gate. */
class SimulationAdminActivationRulesTest {
    private final ObjectMapper mapper=new ObjectMapper();
    @Test void tenDistinctScenariosAndQuotaMustMatchFrozenBank(){
        var source=new SimulationSourceCatalog(mapper);
        Snapshot bank=source.snapshot(SimulationSourceCatalogTest.request("activation-safe-bank"));
        var catalog=new SimulationPresetCatalog(mapper,source);
        PresetSnapshot preset=catalog.snapshots(new Bank(bank,"PUBLISHED",true,UUID.randomUUID(),
            java.time.Instant.now(),UUID.randomUUID(),java.time.Instant.now())).get(0);
        UUID setId=UUID.randomUUID();
        assertDoesNotThrow(()->SimulationAdminActivationService.validatePreset(preset,bank,setId,setId));
        var bad=new ArrayList<>(preset.scenarios());bad.set(9,bad.get(0));
        var duplicate=new PresetSnapshot(preset.sourceVersion(),preset.sourceSha256(),preset.sourceSetId(),
            preset.code(),preset.title(),preset.displayOrder(),preset.bankVersion(),preset.bankManifestSha256(),
            preset.scoringVersion(),10,50,35,List.copyOf(bad));
        assertEquals(409,assertThrows(SimulationBankException.class,
            ()->SimulationAdminActivationService.validatePreset(duplicate,bank,setId,setId)).status());
        assertThrows(SimulationBankException.class,
            ()->SimulationAdminActivationService.validatePreset(preset,bank,setId,UUID.randomUUID()));
        var badBank=new PresetSnapshot(preset.sourceVersion(),preset.sourceSha256(),preset.sourceSetId(),
            preset.code(),preset.title(),preset.displayOrder(),"stale",preset.bankManifestSha256(),
            preset.scoringVersion(),10,50,35,preset.scenarios());
        assertThrows(SimulationBankException.class,
            ()->SimulationAdminActivationService.validatePreset(badBank,bank,setId,setId));
    }
    @Test void livePracticeAckMustBeExactAndMustNotClaimActive(){
        UUID releaseId=UUID.randomUUID();String bank="bank-activation-02",digest="a".repeat(64),manifest="b".repeat(64);
        // Check all invariants against the same contract used by the signed Practice client.
        var good=new ReleasePracticeGateway.Ack(releaseId,bank,digest,manifest,"PREPARED",true);
        assertTrue(SimulationAdminActivationService.exactAck(good,releaseId,bank,digest,manifest));
        assertFalse(SimulationAdminActivationService.exactAck(good,releaseId,bank,digest,"c".repeat(64)));
        assertFalse(SimulationAdminActivationService.exactAck(good,UUID.randomUUID(),bank,digest,manifest));
        assertFalse(SimulationAdminActivationService.exactAck(null,releaseId,bank,digest,manifest));
        assertNotEquals("ACTIVE",good.status());
        assertNotEquals(new ReleasePracticeGateway.Ack(releaseId,bank,digest,"c".repeat(64),"PREPARED",true),good);
        assertNotEquals(new ReleasePracticeGateway.Ack(releaseId,bank,digest,manifest,"PREPARED",false),good);
    }
}
