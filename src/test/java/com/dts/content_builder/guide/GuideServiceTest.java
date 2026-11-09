package com.dts.content_builder.guide;

import com.dts.content_builder.simulation.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.dts.content_builder.guide.GuideModel.*;

class GuideServiceTest {
    final UUID actor=UUID.randomUUID();final ObjectMapper mapper=new ObjectMapper();final GuideContent content=new GuideContent(mapper);
    final GuideRepository repository=mock(GuideRepository.class);final SimulationBankRepository banks=mock(SimulationBankRepository.class);final GuideService service=new GuideService(repository,banks,content);
    Revision revision(String status,long n) {return new Revision(PAGE_KEY,1,n,status,content.template(),Instant.EPOCH,actor.toString(),status.equals("DRAFT")?null:Instant.EPOCH,status.equals("DRAFT")?null:actor.toString(),SECTIONS);}
    void auth(String role,String... rights) {var authorities=new ArrayList<SimpleGrantedAuthority>();authorities.add(new SimpleGrantedAuthority(role));for(String p:rights)authorities.add(new SimpleGrantedAuthority("PERM_"+p));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor.toString(),null,authorities));}
    SimulationBankModel.Bank bank(String name,int chapters,int scenarios) {return new SimulationBankModel.Bank(new SimulationBankModel.Snapshot(name,"c","a","s","0".repeat(64),"1".repeat(64),"2".repeat(64),Collections.nCopies(chapters,new SimulationBankModel.Chapter(1,"fixture",1)),Collections.nCopies(scenarios,null)),"PUBLISHED",true,actor,Instant.EPOCH,actor,Instant.EPOCH);}
    @BeforeEach void setup() {when(repository.consistentRead(any())).thenAnswer(i->((Supplier<?>)i.getArgument(0)).get());when(banks.current()).thenReturn(Optional.of(bank("first",6,120)));when(repository.current()).thenReturn(Optional.of(revision("PUBLISHED",1)));when(repository.state()).thenReturn(new State(revision("DRAFT",2),revision("PUBLISHED",1)));auth("ROLE_ADMIN","simulation-guides:read","simulation-guides:update","simulation-guides:publish","simulations:read");}
    @AfterEach void clear() {SecurityContextHolder.clearContext();}
    @Test void learnerOnlyGetsPublishedAndAuthenticatedScope() {auth("ROLE_STUDENT","simulations:read");var view=service.current("B",null,null);assertEquals(actor.toString(),view.scope().userId());assertEquals("PUBLISHED",view.document().status());assertEquals(1,view.document().revision());verify(repository,never()).state();assertTrue(view.bank().mockExam().available());assertEquals(GuideContent.NOTICE,view.bank().mockExam().notice());}
    @Test void bankMetricsComeFromCurrentPublishedBankAndCanChangeWithoutGuideEdit() {var before=service.current("B",null,null);when(banks.current()).thenReturn(Optional.of(bank("second",7,121)));var after=service.current("B",null,null);assertEquals(6,before.bank().chapterCount());assertEquals(7,after.bank().chapterCount());assertEquals(121,after.bank().scenarioCount());assertEquals("second",after.scope().bankVersion());assertEquals(before.document().revision(),after.document().revision());}
    @Test void oldBankScopeAndSpoofedUserAreRejected() {assertEquals(409,assertThrows(GuideException.class,()->service.current("B","old",null)).status());assertThrows(AccessDeniedException.class,()->service.current("B",null,UUID.randomUUID().toString()));}
    @Test void motorcycleAndUnknownLicenseAreDenied() {for(String code:List.of("A","A1","B1","b","unknown"))assertEquals(403,assertThrows(GuideException.class,()->service.current(code,null,null)).status());}
    @Test void supportedTrailerUsesSameCurrentBank() {assertEquals(service.current("B",null,null).bank(),service.current("DE",null,null).bank());}
    @Test void noPublishedGuideIsExplicit404WithoutInventedFallback() {when(repository.current()).thenReturn(Optional.empty());var error=assertThrows(GuideException.class,()->service.current("B",null,null));assertEquals("GUIDE-404-UNPUBLISHED",error.code());assertEquals(404,error.status());}
    @Test void noPublishedBankIsUnavailableAndPreventsWrites() {when(banks.current()).thenReturn(Optional.empty());assertEquals(503,assertThrows(GuideException.class,service::admin).status());assertThrows(GuideException.class,()->service.save(mapper.createObjectNode().put("expectedRevision",2).put("schemaVersion",1).set("content",content.template())));verify(repository,never()).save(any(),any());}
    @Test void adminSeesRawDraftAndSeparateCapabilitySafePreview() {var admin=service.admin();assertEquals(actor.toString(),admin.actorId());assertEquals(2,admin.revision());assertEquals("DRAFT",admin.preview().status());assertEquals(7,admin.draft().sectionOrder().size());assertEquals(GuideContent.POLICY,admin.contentPolicy());}
    @Test void adminPermissionAloneDoesNotGiveLearnerAdministration() {auth("ROLE_STUDENT","simulation-guides:read","simulation-guides:update","simulation-guides:publish");assertThrows(AccessDeniedException.class,service::admin);assertThrows(AccessDeniedException.class,()->service.save(null));assertThrows(AccessDeniedException.class,()->service.publish(null));assertThrows(AccessDeniedException.class,service::history);}
    @Test void adminNeedsEachDedicatedPermission() {auth("ROLE_ADMIN","simulation-scenarios:publish");assertThrows(AccessDeniedException.class,service::admin);assertThrows(AccessDeniedException.class,()->service.save(null));assertThrows(AccessDeniedException.class,()->service.publish(null));}
    @Test void anonymousAndMalformedActorAreDenied() {SecurityContextHolder.clearContext();assertThrows(AccessDeniedException.class,()->service.current("B",null,null));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("Hoa",null,List.of(new SimpleGrantedAuthority("ROLE_ADMIN"),new SimpleGrantedAuthority("PERM_simulation-guides:read"))));assertThrows(AccessDeniedException.class,service::admin);}
    @Test void saveAndPublishUseJwtActorAndValidatedExpectedRevision() {var state=new State(revision("DRAFT",3),revision("PUBLISHED",1));when(repository.save(any(),eq(actor))).thenReturn(state);var result=service.save(mapper.createObjectNode().put("expectedRevision",2).put("schemaVersion",1).set("content",content.template()));assertEquals(3,result.revision());verify(repository).save(argThat(r->r.expectedRevision()==2),eq(actor));when(repository.publish(3,actor,content)).thenReturn(new State(revision("DRAFT",3),revision("PUBLISHED",3)));assertEquals(3,service.publish(mapper.createObjectNode().put("expectedRevision",3)).published().revision());}
    @Test void historyAndVersionDoNotDependOnCurrentBank() {when(repository.history()).thenReturn(List.of(revision("PUBLISHED",2),revision("ARCHIVED",1)));when(repository.version(1)).thenReturn(Optional.of(revision("ARCHIVED",1)));var result=service.history();assertEquals(2,result.versions().size());assertEquals("ARCHIVED",service.version(1).status());verify(banks,never()).current();}
    @Test void unknownHistoryRevisionIs404() {assertEquals(404,assertThrows(GuideException.class,()->service.version(99)).status());}
}
