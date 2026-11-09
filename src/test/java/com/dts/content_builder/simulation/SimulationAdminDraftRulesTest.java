package com.dts.content_builder.simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
import static org.junit.jupiter.api.Assertions.*;

class SimulationAdminDraftRulesTest {
    private final ObjectMapper mapper=new ObjectMapper();
    private final SimulationSourceCatalog source=new SimulationSourceCatalog(mapper);
    private Snapshot bank(){return source.snapshot(SimulationSourceCatalogTest.request("admin-source-v1"));}
    @Test void previewMatchesTheActualPracticeBoundaryContract() {
        Timeline t=new Timeline(1000,2000,3000,4000,5000,6000);
        assertEquals(0,SimulationAdminDraftRules.preview(t,999));
        assertEquals(5,SimulationAdminDraftRules.preview(t,1000));
        assertEquals(5,SimulationAdminDraftRules.preview(t,1999));
        assertEquals(4,SimulationAdminDraftRules.preview(t,2000));
        assertEquals(3,SimulationAdminDraftRules.preview(t,3000));
        assertEquals(2,SimulationAdminDraftRules.preview(t,4000));
        assertEquals(1,SimulationAdminDraftRules.preview(t,5000));
        assertEquals(1,SimulationAdminDraftRules.preview(t,6000));
        assertEquals(0,SimulationAdminDraftRules.preview(t,6001));
    }
    @Test void invalidTimelineNeverBecomesAValidDraft() {
        assertThrows(SimulationBankException.class,()->SimulationAdminDraftRules.timeline(new Timeline(0,1,1,3,4,5),100));
        assertThrows(SimulationBankException.class,()->SimulationAdminDraftRules.timeline(new Timeline(0,1,2,3,4,101),100));
        assertThrows(SimulationBankException.class,()->SimulationAdminDraftRules.timeline(new Timeline(-1,1,2,3,4,5),100));
    }
    @Test void verifiedSourceCanBeClonedWithoutLosingStableScenarioIds() {
        var original=bank();var draft=SimulationAdminDraftRules.build(mapper,original,"edited-v2",original.chapters(),original.scenarios());
        assertDoesNotThrow(()->SimulationAdminDraftRules.validate(draft));
        assertNotEquals(original.bankVersion(),draft.bankVersion());
        assertNotEquals(original.manifestSha256(),draft.manifestSha256());
        assertEquals(original.scenarios().stream().map(Scenario::scenarioId).toList(),draft.scenarios().stream().map(Scenario::scenarioId).toList());
        assertEquals(120,draft.scenarios().size());
    }
    @Test void missingOrDuplicatedSourceScenarioIsRejected() {
        var original=bank();var rows=new ArrayList<>(original.scenarios());rows.set(1,rows.get(0));
        var modified=new Snapshot(original.bankVersion(),original.contentVersion(),original.assetVersion(),
            original.scoringVersion(),original.sourceSha256(),original.assetManifestSha256(),original.manifestSha256(),
            original.chapters(),rows);
        assertThrows(SimulationBankException.class,()->SimulationAdminDraftRules.validate(modified));
    }
    @Test void chapterQuotasAreValidatedFromRealBankRows() {
        var original=bank();var rows=new ArrayList<>(original.scenarios());Scenario before=rows.get(0);
        rows.set(0,new Scenario(before.scenarioId(),before.scenarioNumber(),2,before.title(),before.durationMs(),
            before.videoMediaId(),before.thumbnailMediaId(),before.hazardSign(),before.recognitionTip(),
            before.scoringTimeline(),before.video(),before.thumbnail()));
        var modified=new Snapshot(original.bankVersion(),original.contentVersion(),original.assetVersion(),
            original.scoringVersion(),original.sourceSha256(),original.assetManifestSha256(),original.manifestSha256(),
            original.chapters(),rows);
        assertThrows(SimulationBankException.class,()->SimulationAdminDraftRules.validate(modified));
    }
}
