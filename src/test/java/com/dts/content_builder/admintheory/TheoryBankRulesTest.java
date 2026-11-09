package com.dts.content_builder.admintheory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TheoryBankRulesTest {
    final ObjectMapper m=new ObjectMapper();
    @Test void refusesMalformedOptionsAndLicenseRules(){
        ObjectNode p=m.createObjectNode();p.put("sourceQuestionId",1);p.put("questionId","3a2f6d70-c7fd-4e3a-9ad2-5b5ca78f5f24");
        p.put("chapterId",1);p.put("questionText","Question");p.put("isCritical",false);
        p.putArray("applicableLicenses").add("A1");p.putArray("criticalLicenses").add("B1");
        p.putArray("mediaFileIds");p.put("explanation","Explanation");
        p.putArray("options").addObject().put("id","option");
        List<String> errors=TheoryBankRules.questionErrors(p,1);
        assertTrue(errors.contains("OPTIONS_COUNT_INVALID"));
        assertTrue(errors.contains("CRITICAL_LICENSES_INVALID"));
        assertTrue(errors.contains("CRITICAL_FLAG_MISMATCH"));
        assertTrue(TheoryBankRules.questionErrors(p,2).contains("SOURCE_ID_CHANGED"));
    }
    @Test void sourceIdsAndBankPolicyMustNotBeDiluted(){
        assertTrue(TheoryBankRules.checkBank(List.of()).errors().contains("EXPECTED_600_QUESTIONS"));
        assertFalse(TheoryBankRules.validVersion("../../../var/lib"));
        assertTrue(TheoryBankRules.validVersion("dts-2026-600-v2"));
        assertFalse(TheoryBankRules.EDITABLE.contains("sourceQuestionId"));
        assertFalse(TheoryBankRules.EDITABLE.contains("bankVersion"));
    }
}
