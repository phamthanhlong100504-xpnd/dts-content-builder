package com.dts.content_builder.guide;

import com.dts.content_builder.simulation.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import static com.dts.content_builder.guide.GuideModel.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class GuideReleaseTest {
 final UUID user=UUID.randomUUID();final ObjectMapper mapper=new ObjectMapper();final GuideContent content=new GuideContent(mapper);
 final GuideRepository repo=mock(GuideRepository.class);final SimulationBankRepository banks=mock(SimulationBankRepository.class);
 final GuideService service=new GuideService(repo,banks,content);Revision stored;
 @BeforeEach void setup(){
  var raw=content.template();((com.fasterxml.jackson.databind.node.ObjectNode)raw.at("/comparison/exam")).put("badge","Chưa khả dụng");
  ((com.fasterxml.jackson.databind.node.ObjectNode)raw.at("/comparison/exam/items/0")).put("description","Thông báo chưa phát hành đã lưu từ bản cũ");
  stored=new Revision(PAGE_KEY,1,5,"PUBLISHED",raw,Instant.EPOCH,user.toString(),Instant.EPOCH,user.toString(),SECTIONS);
  var bank=new SimulationBankModel.Bank(new SimulationBankModel.Snapshot("accepted","c","a","s","a".repeat(64),"b".repeat(64),"c".repeat(64),List.of(new SimulationBankModel.Chapter(1,"fixture",1)),Collections.nCopies(120,null)),"PUBLISHED",true,user,Instant.EPOCH,user,Instant.EPOCH);
  when(banks.current()).thenReturn(Optional.of(bank));when(repo.current()).thenReturn(Optional.of(stored));when(repo.state()).thenReturn(new State(stored,stored));when(repo.consistentRead(any())).thenAnswer(i->((Supplier<?>)i.getArgument(0)).get());
  auth(true);
 }
 void auth(boolean admin){var list=new ArrayList<SimpleGrantedAuthority>();list.add(new SimpleGrantedAuthority(admin?"ROLE_ADMIN":"ROLE_STUDENT"));for(var right:List.of("simulations:read","simulation-guides:read"))list.add(new SimpleGrantedAuthority("PERM_"+right));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user.toString(),null,list));}
 @AfterEach void clear(){SecurityContextHolder.clearContext();}
 @Test void publishedGuideAdvertisesAcceptedRandomAndPreset(){var view=service.current("B",null,null);assertTrue(view.bank().mockExam().available());assertEquals(GuideContent.NOTICE,view.bank().mockExam().notice());assertEquals("MOCK_EXAM_RELEASED_V1",view.contentPolicy());assertEquals("Đã phát hành",view.document().content().at("/comparison/exam/badge").asText());assertTrue(view.document().content().at("/comparison/exam/items/0/description").asText().contains("ngẫu nhiên"));assertTrue(view.document().content().at("/comparison/exam/items/0/description").asText().contains("bộ đề có sẵn"));}
 @Test void readProjectionDoesNotRewriteStoredRevisionOrAudit(){var raw=stored.content().deepCopy();var view=service.current("B",null,null);assertEquals(5,view.document().revision());assertEquals(stored.publishedAt(),view.document().publishedAt());assertEquals(stored.updatedAt(),view.document().updatedAt());assertEquals(raw,stored.content());verify(repo,never()).save(any(),any());verify(repo,never()).publish(anyLong(),any(),any());}
 @Test void learnerAndAdminPreviewUseSameReleasePolicy(){var admin=service.admin();auth(false);var current=service.current("B",null,null);assertEquals(admin.bank().mockExam(),current.bank().mockExam());assertEquals(admin.contentPolicy(),current.contentPolicy());assertEquals(admin.preview().content().at("/comparison/exam"),current.document().content().at("/comparison/exam"));}
 @Test void serverFlagCanDisableAdvertisingWithoutChangingSavedContent(){ReflectionTestUtils.setField(content,"mockExamsReleased",false);var view=service.current("B",null,null);assertFalse(view.bank().mockExam().available());assertEquals("MOCK_EXAM_UNAVAILABLE_V1",view.contentPolicy());assertEquals("Chưa khả dụng",view.document().content().at("/comparison/exam/badge").asText());assertTrue(view.bank().mockExam().notice().contains("chưa được nghiệm thu"));assertEquals(5,stored.revision());}
 @Test void editorTextCannotChangeAvailabilityInEitherDirection(){var released=content.display(stored);assertEquals("Đã phát hành",released.content().at("/comparison/exam/badge").asText());ReflectionTestUtils.setField(content,"mockExamsReleased",false);var raw=stored.content().deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)raw.at("/comparison/exam")).put("badge","Đã phát hành");var arbitrary=new Revision(PAGE_KEY,1,8,"PUBLISHED",raw,Instant.EPOCH,"editor",Instant.EPOCH,"editor",SECTIONS);assertEquals("Chưa khả dụng",content.display(arbitrary).content().at("/comparison/exam/badge").asText());}
 @Test void bankScopeAndSupportedLicenseStillApply(){assertEquals(409,assertThrows(GuideException.class,()->service.current("B","wrong",null)).status());assertEquals(403,assertThrows(GuideException.class,()->service.current("A1",null,null)).status());assertEquals(service.current("B",null,null).bank(),service.current("CE",null,null).bank());}
 @Test void historyIsReturnedAsHistoryWithoutChangingSavedVersion(){when(repo.history()).thenReturn(List.of(stored));when(repo.version(5)).thenReturn(Optional.of(stored));assertSame(stored,service.history().versions().getFirst());assertSame(stored,service.version(5));assertEquals("Chưa khả dụng",service.version(5).content().at("/comparison/exam/badge").asText());}
 @Test void outputAndTemplateCopiesDoNotAlterDatabaseOrEachOther(){var one=content.display(stored);((com.fasterxml.jackson.databind.node.ObjectNode)one.content().at("/comparison/exam")).put("badge","mutated");assertEquals("Đã phát hành",content.display(stored).content().at("/comparison/exam/badge").asText());assertEquals("Chưa khả dụng",stored.content().at("/comparison/exam/badge").asText());assertEquals("Đã phát hành",content.template().at("/comparison/exam/badge").asText());}
}
