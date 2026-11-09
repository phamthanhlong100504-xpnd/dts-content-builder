package com.dts.content_builder.admincontent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdminContentRulesTest {
 final ObjectMapper m=new ObjectMapper();
 @Test void sourceIdentityAndPublishedStateCannotBePatched() throws Exception {
    var old=m.readTree("{\"status\":\"PUBLISHED\",\"title\":\"Original\"}");
    assertThrows(AdminContentException.class,()->AdminContentRules.merged("MEMORY_TIP",old,m.readTree("{\"status\":\"DRAFT\"}")));
    assertThrows(AdminContentException.class,()->AdminContentRules.merged("MEMORY_TIP",old,m.readTree("{\"sourceId\":234}")));
    assertEquals("New",AdminContentRules.merged("MEMORY_TIP",old,m.readTree("{\"title\":\"New\"}")).path("title").asText());
    assertEquals("Original",old.path("title").asText());
 }
 @Test void rejectsBrokenTipsAndSigns() throws Exception {
    assertTrue(AdminContentRules.validate("MEMORY_TIP",m.readTree("{\"title\":\"\",\"quickRule\":\"\",\"sortOrder\":0}")).size()>=3);
    assertTrue(AdminContentRules.validate("TRAFFIC_SIGN",m.readTree("{\"code\":\"P1\",\"name\":\"Stop\",\"category\":\"wrong\"}")).contains("INVALID_SIGN_CATEGORY"));
    assertTrue(AdminContentRules.validate("TRAFFIC_SIGN",m.readTree("{\"code\":\"P1\",\"name\":\"Stop\",\"category\":\"cam\",\"meaning\":\"stop\",\"quickTip\":\"red\",\"applicableLicenses\":[\"B\"]}")).contains("MEDIA_NOT_ATTACHED"));
 }
 @Test void customQuestionRequiresExactlyOneAnswer() throws Exception {
    var x=m.readTree("{\"type\":\"SINGLE_CHOICE\",\"content\":\"Q\",\"options\":[{\"content\":\"A\",\"sortOrder\":1,\"isCorrect\":true},{\"content\":\"B\",\"sortOrder\":2,\"isCorrect\":true}]}");
    assertTrue(AdminContentRules.validate("CUSTOM_QUESTION",x).contains("REQUIRES_ONE_CORRECT_OPTION"));
 }
 @Test void chapterStructureRequiresDistinctBlocks() throws Exception {
    assertTrue(AdminContentRules.validate("CHAPTER",m.readTree("{\"title\":\"C\",\"blocks\":[{\"id\":\"x\",\"sortOrder\":0},{\"id\":\"x\",\"sortOrder\":1}]}")).contains("DUPLICATE_OR_MISSING_BLOCK_ID"));
 }
 @Test void allKindsHaveDedicatedAdminCapability(){
    for(String kind:java.util.List.of("CUSTOM_QUESTION","CHAPTER","LEARNING_PROGRAM","TRAFFIC_SIGN","MEMORY_TIP"))
        assertFalse(AdminContentRules.resource(kind).isBlank());
    assertThrows(AdminContentException.class,()->AdminContentRules.resource("OFFICIAL_BANK"));
 }
}
