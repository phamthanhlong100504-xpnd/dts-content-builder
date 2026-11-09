package com.dts.content_builder.guide;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import static org.junit.jupiter.api.Assertions.*;
import static com.dts.content_builder.guide.GuideModel.*;
class GuideHistoricalSeedContractTest {
 final ObjectMapper json=new ObjectMapper();final GuideContent content=new GuideContent(json);
 byte[] migration()throws Exception {try(var in=getClass().getResourceAsStream("/db/migration/V7__add_simulation_guide.sql")){return Objects.requireNonNull(in).readAllBytes();}}
 JsonNode seed()throws Exception {String sql=new String(migration(),StandardCharsets.UTF_8),marker="$guide$";int start=sql.indexOf(marker),end=sql.indexOf(marker,start+marker.length());assertTrue(start>=0&&end>start);return json.readTree(sql.substring(start+marker.length(),end));}
 @Test void v7MigrationRemainsByteForByteImmutable()throws Exception {assertEquals("a39432ad4fdec4d102a64d4050a9225fdb71a492a569ae902dcd3ddbef77e204",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(migration())));}
 @Test void historicalSeedIsStillCompleteAndDifferentFromReleasedTemplate()throws Exception {var old=seed();assertEquals("Chưa khả dụng",old.at("/comparison/exam/badge").asText());assertEquals(old,content.validate(old,true));assertNotEquals(old,content.template());assertEquals("Đã phát hành",content.template().at("/comparison/exam/badge").asText());}
 @Test void projectionChangesOnlyExamComparisonAndRetainsStoredSeedAndAudit()throws Exception {var old=seed();var frozen=old.deepCopy();var saved=new Revision(PAGE_KEY,1,1,"PUBLISHED",old,Instant.EPOCH,"SYSTEM",Instant.EPOCH,"SYSTEM",SECTIONS);var visible=content.display(saved);var expected=old.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)expected.path("comparison")).set("exam",content.template().path("comparison").path("exam").deepCopy());assertEquals(expected,visible.content());assertEquals(frozen,saved.content());assertEquals(saved.revision(),visible.revision());assertEquals(saved.publishedBy(),visible.publishedBy());assertEquals(saved.publishedAt(),visible.publishedAt());assertEquals(saved.updatedAt(),visible.updatedAt());assertEquals(saved.updatedBy(),visible.updatedBy());}
 @Test void disabledReleaseProjectionMatchesHistoricalSeedWithoutUpdatingIt()throws Exception {var old=seed();ReflectionTestUtils.setField(content,"mockExamsReleased",false);assertEquals(old,content.template());var saved=new Revision(PAGE_KEY,1,1,"PUBLISHED",old,Instant.EPOCH,"SYSTEM",Instant.EPOCH,"SYSTEM",SECTIONS);assertEquals(old,content.display(saved).content());assertFalse(content.mockExam().available());}
}
