package com.dts.content_builder.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SimulationAdminSchemaHistoryTest {
    private static SimulationAdminSchemaCli.History sql(int n) {
        return new SimulationAdminSchemaCli.History(n,"SQL",true);
    }
    private static List<SimulationAdminSchemaCli.History> lineage(int start, int end, boolean baseline) {
        List<SimulationAdminSchemaCli.History> history = new ArrayList<>();
        if (baseline) history.add(new SimulationAdminSchemaCli.History(1,"BASELINE",true));
        for (int n = start; n <= end; n++) history.add(sql(n));
        return history;
    }
    @Test void actualBaselineOneHistoryScopesOutLegacyV2ToV5() {
        var plan = SimulationAdminSchemaCli.plan(lineage(6,16,true));
        assertTrue(plan.baselineOne());
        assertEquals(16,plan.current());
        assertEquals(IntStream.rangeClosed(6,17).boxed().toList(),plan.sourceVersions());
    }
    @Test void completeHistoryRetainsV2ToV5Checksums() {
        var plan = SimulationAdminSchemaCli.plan(lineage(2,16,false));
        assertFalse(plan.baselineOne());
        assertEquals(IntStream.rangeClosed(2,17).boxed().toList(),plan.sourceVersions());
    }
    @Test void alreadyMigratedVersion17RemainsIdempotent() {
        assertEquals(17,SimulationAdminSchemaCli.plan(lineage(6,17,true)).current());
        assertEquals(17,SimulationAdminSchemaCli.plan(lineage(2,17,false)).current());
    }
    @Test void missingOrMisorderedHistoryFailsClosed() {
        var broken = lineage(6,16,true);
        broken.remove(3);
        assertThrows(IllegalStateException.class,()->SimulationAdminSchemaCli.plan(broken));
        assertThrows(IllegalStateException.class,()->SimulationAdminSchemaCli.plan(List.of(sql(16))));
        var duplicate = lineage(6,16,true);
        duplicate.add(sql(16));
        assertThrows(IllegalStateException.class,()->SimulationAdminSchemaCli.plan(duplicate));
    }
    @Test void failedMigrationsAndForgedBaselineAreRejected() {
        var failed = lineage(6,16,true);
        failed.set(6,new SimulationAdminSchemaCli.History(11,"SQL",false));
        assertThrows(IllegalStateException.class,()->SimulationAdminSchemaCli.plan(failed));
        var fake = lineage(6,16,true);
        fake.set(0,new SimulationAdminSchemaCli.History(1,"SQL",true));
        assertThrows(IllegalStateException.class,()->SimulationAdminSchemaCli.plan(fake));
    }
}
