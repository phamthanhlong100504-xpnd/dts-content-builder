package com.dts.content_builder.adminrelease;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ReleasePreparedReceiptRulesTest {
    @Test void onlyExactFullProofPermitsActivation() {
        assertTrue(ReleasePreparedReceiptRules.canActivate(true,true,true,true,true,true,true));
        for(int missing=0;missing<7;missing++){
            boolean[] evidence={true,true,true,true,true,true,true}; evidence[missing]=false;
            assertFalse(ReleasePreparedReceiptRules.canActivate(evidence[0],evidence[1],evidence[2],
                evidence[3],evidence[4],evidence[5],evidence[6]),"missing proof #"+missing);
        }
    }
}
