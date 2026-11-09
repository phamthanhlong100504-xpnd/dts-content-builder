package com.dts.content_builder.simulation;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;
import static com.dts.content_builder.simulation.SimulationBankModel.*;
class SimulationSourceCatalogTest {
    final SimulationSourceCatalog source = new SimulationSourceCatalog(new ObjectMapper());
    static ImportRequest request(String version) { return new ImportRequest(version,IntStream.rangeClosed(1,120).mapToObj(n -> new Binding(n,UUID.randomUUID(),UUID.randomUUID())).toList()); }
    @Test void sixChapters120ScenariosAnd240UniqueAssets() {
        var s = source.source(); assertEquals(120,s.totalScenarios()); assertEquals(240,s.totalAssets());
        assertEquals(List.of(29,14,20,10,17,30),s.chapters().stream().map(Chapter::totalScenarios).toList());
        assertEquals("dts-simulation-120-mp4-v2",s.assetVersion()); assertEquals(SimulationSourceCatalog.SOURCE_SHA,s.sourceSha256());
        assertEquals(120L,IntStream.rangeClosed(1,120).mapToObj(n -> source.asset(n,"thumbnail").sha256()).distinct().count());
    }
    @Test void allTimelinesKeepSourceMillisecondsAndFitActualMp4() {
        var s = source.snapshot(request("fixture-v1"));
        for (var row : s.scenarios()) assertTrue(row.scoringTimeline().t0EndMs() <= Math.min(row.durationMs(),row.video().videoTrackDurationMs()));
        var one=s.scenarios().get(0);assertEquals(17180,one.scoringTimeline().t5StartMs());assertEquals(19850,one.scoringTimeline().t0EndMs());
        var seventy=s.scenarios().get(69);assertEquals(58000,seventy.durationMs());assertEquals(42300,seventy.scoringTimeline().t0EndMs());
    }
    @Test void orderAndGlobalJsonFormattingDoNotChangeManifestOrScoringVersion() {
        var r=request("fixture-v1");var reversed=new ArrayList<>(r.bindings());Collections.reverse(reversed);
        assertEquals(source.snapshot(r),source.snapshot(new ImportRequest(r.bankVersion(),reversed)));
        var pretty=new SimulationSourceCatalog(new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT));
        assertEquals(source.source().scoringVersion(),pretty.source().scoringVersion());assertEquals(source.snapshot(r),pretty.snapshot(r));
        assertNotEquals(source.snapshot(r).manifestSha256(),source.snapshot(request(r.bankVersion())).manifestSha256());
    }
    @Test void scenarioIdsStableAcrossVersionsAndEnvironments() {
        assertEquals(source.snapshot(request("first")).scenarios().stream().map(Scenario::scenarioId).toList(),source.snapshot(request("second")).scenarios().stream().map(Scenario::scenarioId).toList());
    }
    @Test void missingDuplicateCrossKindReusedAndInvalidVersionBindingsRejected() {
        assertThrows(SimulationBankException.class,() -> source.snapshot(null));
        for(String v:List.of("../bad","current","source","imports","resolve-media")) assertThrows(SimulationBankException.class,() -> source.snapshot(new ImportRequest(v,request("x").bindings())));
        var rows=new ArrayList<>(request("x").bindings());rows.remove(0);
        assertThrows(SimulationBankException.class,() -> source.snapshot(new ImportRequest("x",rows)));
        rows.add(rows.get(0));assertThrows(SimulationBankException.class,() -> source.snapshot(new ImportRequest("x",rows)));
        rows.clear();rows.addAll(request("x").bindings());rows.set(1,new Binding(2,rows.get(0).thumbnailMediaId(),UUID.randomUUID()));
        assertThrows(SimulationBankException.class,() -> source.snapshot(new ImportRequest("x",rows)));
    }
}
