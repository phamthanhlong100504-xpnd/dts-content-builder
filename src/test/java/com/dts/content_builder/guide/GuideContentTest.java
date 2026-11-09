package com.dts.content_builder.guide;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.dts.content_builder.guide.GuideModel.*;

class GuideContentTest {
    final ObjectMapper mapper=new ObjectMapper();final GuideContent content=new GuideContent(mapper);
    ObjectNode template() { return (ObjectNode)content.template(); }
    @Test void seedHasAllSevenFixedSectionsAndEveryRequiredText() {
        var seed=content.validate(template(),true);assertEquals(7,SECTIONS.size());assertEquals(4,seed.path("steps").path("items").size());assertEquals(3,seed.path("scoring").path("items").size());assertEquals(2,seed.path("recognition").path("items").size());assertEquals(4,seed.path("notes").path("items").size());
    }
    @Test void blanksCanBeSavedAsDraftButCannotBePublished() {
        var draft=template();draft.put("title","");assertEquals("",content.validate(draft,false).path("title").textValue());assertEquals(400,assertThrows(GuideException.class,()->content.validate(draft,true)).status());
    }
    @ParameterizedTest @ValueSource(strings={" ","\n\t","\u00a0","\u2003"}) void whitespaceIsNotCompleteText(String value) {var draft=template();draft.put("title",value);assertThrows(GuideException.class,()->content.validate(draft,true));}
    @ParameterizedTest @ValueSource(strings={"<script>alert(1)</script>","javascript:alert(1)","DATA:text/html,test","https://example.invalid"}) void unsafeMarkupAndUrlsAreRejectedEvenInDraft(String value) {var draft=template();draft.put("title",value);assertThrows(GuideException.class,()->content.validate(draft,false));}
    @Test void controlCharactersAreRejected() {var draft=template();draft.put("title",String.valueOf((char)0));assertThrows(GuideException.class,()->content.validate(draft,false));}
    @ParameterizedTest @ValueSource(strings={"scoringTimeline","maxScore","chapterCount","permissions","userId","mockExam","publishedBy","url"}) void runtimeFieldsCannotBeInsertedIntoEditableContent(String name) {var draft=template();draft.put(name,"fixture");assertThrows(GuideException.class,()->content.validate(draft,false));}
    @Test void missingFieldWrongTypeAndExtraNestedFieldAreRejected() {
        var draft=template();draft.remove("cta");assertThrows(GuideException.class,()->content.validate(draft,false));
        var wrong=template();wrong.put("title",1);assertThrows(GuideException.class,()->content.validate(wrong,false));
        var extra=template();extra.withObject("/scoring").put("t5StartMs",100);assertThrows(GuideException.class,()->content.validate(extra,false));
    }
    @Test void fixedItemsCannotBeRemovedReorderedOrRenamed() {
        var one=template();((ArrayNode)one.path("steps").path("items")).remove(0);assertThrows(GuideException.class,()->content.validate(one,false));
        var two=template();two.withObject("/recognition/policy").put("key","CUSTOM");assertThrows(GuideException.class,()->content.validate(two,false));
        var three=template();((ObjectNode)three.path("comparison").path("exam").path("items").get(0)).put("key","EXAM_PLAN");assertThrows(GuideException.class,()->content.validate(three,false));
    }
    @Test void textAndDocumentLimitsAreEnforced() {
        var one=template();one.put("title","x".repeat(12001));assertThrows(GuideException.class,()->content.validate(one,false));
        var many=template();grow(many);assertThrows(GuideException.class,()->content.validate(many,false));
    }
    void grow(JsonNode node) {if(node.isObject()) {var obj=(ObjectNode)node;var keys=new ArrayList<String>();obj.fieldNames().forEachRemaining(keys::add);for(String key:keys)if(obj.get(key).isTextual()&&!key.equals("key"))obj.put(key,"x".repeat(12000));else grow(obj.get(key));}else if(node.isArray())node.forEach(this::grow);}
    @ParameterizedTest @ValueSource(strings={"0","-1","1.5","9007199254740992","\"1\"","null"}) void invalidExpectedRevisionIsRejected(String value)throws Exception {var request=mapper.readTree("{\"expectedRevision\":"+value+"}");assertThrows(GuideException.class,()->content.publish(request));}
    @Test void commandEnvelopeRejectsSpoofedActorAndSchemaOverflow() {
        var request=mapper.createObjectNode().put("expectedRevision",1).put("schemaVersion",1).set("content",template());assertEquals(1,content.save(request).expectedRevision());
        ((ObjectNode)request).put("actorId",UUID.randomUUID().toString());assertThrows(GuideException.class,()->content.save(request));((ObjectNode)request).remove("actorId");((ObjectNode)request).put("schemaVersion",4294967297L);assertThrows(GuideException.class,()->content.save(request));
    }
    @Test void displayProjectionUsesServerReleaseAndDoesNotMutateStoredContent() {
        var raw=template();raw.withObject("/comparison/exam").put("badge","Đang hoạt động");var saved=new Revision(PAGE_KEY,1,2,"PUBLISHED",raw,Instant.EPOCH,"SYSTEM",Instant.EPOCH,"SYSTEM",SECTIONS);
        var visible=content.display(saved);assertEquals("Đã phát hành",visible.content().at("/comparison/exam/badge").textValue());assertEquals("Đang hoạt động",raw.at("/comparison/exam/badge").textValue());assertEquals(saved.revision(),visible.revision());assertEquals(saved.publishedAt(),visible.publishedAt());
    }
    @Test void templateAndValidationReturnIndependentTrees() {var one=template();one.put("title","fixture");assertNotEquals("fixture",content.template().path("title").textValue());var checked=content.validate(one,false);one.put("title","changed");assertEquals("fixture",checked.path("title").textValue());}
}
