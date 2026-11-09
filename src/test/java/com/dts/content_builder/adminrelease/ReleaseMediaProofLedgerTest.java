package com.dts.content_builder.adminrelease;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class ReleaseMediaProofLedgerTest {
    static String candidate(boolean duplicate) {
        StringBuilder json=new StringBuilder("{\"scenarios\":[");
        UUID first=UUID.randomUUID();
        for(int i=1;i<=120;i++) {
            if(i>1)json.append(',');
            UUID video=duplicate?first:UUID.randomUUID();
            json.append("{\"scenarioNumber\":").append(i)
                .append(",\"videoMediaId\":\"").append(video)
                .append("\",\"thumbnailMediaId\":\"").append(UUID.randomUUID()).append("\"}");
        }
        return json.append("]}").toString();
    }
    @Test void derivesExact240UniqueMediaIdsFromFrozenServerSnapshot() {
        var ledger=new ReleaseMediaProofLedger(mock(JdbcTemplate.class),new ObjectMapper());
        assertEquals(240,ledger.inventory(candidate(false)).size());
        assertTrue(ledger.inventory(candidate(false)).values().contains("SIMULATION_THUMBNAIL"));
    }
    @Test void duplicateMediaOrInvalidSnapshotCannotBeProven() {
        var ledger=new ReleaseMediaProofLedger(mock(JdbcTemplate.class),new ObjectMapper());
        assertThrows(ReleaseException.class,()->ledger.inventory(candidate(true)));
        assertThrows(ReleaseException.class,()->ledger.inventory("{\"scenarios\":[]}"));
        assertThrows(ReleaseException.class,()->ledger.inventory("{}"));
    }
}
