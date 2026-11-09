package com.dts.content_builder.simulation;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.dts.content_builder.simulation.SimulationAdminV18SchemaCli.*;

/** No database writes: operator must accept only the two documented historical lineages. */
class SimulationAdminV18SchemaHistoryTest {
    private List<History> lineage(boolean baseline,int last){
        List<History> rows=new ArrayList<>();
        if(baseline)rows.add(new History(1,"BASELINE",true));
        for(int version=baseline?6:2;version<=last;version++)rows.add(new History(version,"SQL",true));
        return rows;
    }
    @Test void baselineOneAndFullHistoryAcceptOnlyV18Pending(){
        assertEquals(17,plan(lineage(true,17)).current());
        assertTrue(plan(lineage(true,17)).baselineOne());
        assertEquals(6,plan(lineage(true,17)).sourceVersions().getFirst());
        assertEquals(18,plan(lineage(true,17)).sourceVersions().getLast());
        assertEquals(17,plan(lineage(false,17)).current());
        assertFalse(plan(lineage(false,17)).baselineOne());
        assertEquals(2,plan(lineage(false,17)).sourceVersions().getFirst());
        assertEquals(18,plan(lineage(true,18)).current());
        assertEquals(18,plan(lineage(false,18)).current());
    }
    @Test void rejectsMissingDuplicateFailedAndFutureHistory(){
        for(boolean baseline:new boolean[]{true,false}){
            var absent=lineage(baseline,17);absent.remove(3);
            assertThrows(IllegalStateException.class,()->plan(absent));
            var repeated=lineage(baseline,17);repeated.add(repeated.get(4));
            assertThrows(IllegalStateException.class,()->plan(repeated));
            var failed=lineage(baseline,17);
            int index=baseline?4:3;
            History h=failed.get(index);
            failed.set(index,new History(h.version(),h.type(),false));
            assertThrows(IllegalStateException.class,()->plan(failed));
            assertThrows(IllegalStateException.class,()->plan(lineage(baseline,19)));
        }
        assertThrows(IllegalStateException.class,()->plan(List.of()));
    }
}
