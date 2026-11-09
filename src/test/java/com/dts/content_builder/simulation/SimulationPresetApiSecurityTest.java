package com.dts.content_builder.simulation;

import com.dts.content_builder.config.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.HttpMethod;
import java.util.*;
import java.util.stream.Stream;
import static com.dts.content_builder.config.ContentJwtTestTokens.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers={SimulationPresetController.class,InternalSimulationPresetController.class})
@Import({SecurityConfig.class,JwtAuthenticationFilter.class,JwtProvider.class,JwtProperties.class,SimulationSourceAccess.class,SimulationPresetAdvice.class})
@TestPropertySource(properties={"jwt.secret="+SECRET,"jwt.issuer=dts-identity-service"})
class SimulationPresetApiSecurityTest {
    static final String ROOT="/api/v1/content-builder/simulation-presets",INTERNAL="/api/v1/content-builder/internal/simulation-presets";
    static final String ID="11111111-1111-4111-8111-111111111111";
    @Autowired MockMvc mvc;@MockBean SimulationPresetService service;
    record Endpoint(String method,String path,String action) { }
    static Stream<Endpoint> endpoints(){return Stream.of(new Endpoint("GET",ROOT+"/source","read"),new Endpoint("GET",ROOT,"read"),new Endpoint("GET",ROOT+"/versions/"+ID,"read"),new Endpoint("POST",ROOT+"/imports","create"),new Endpoint("POST",ROOT+"/versions/"+ID+"/publish","publish"),new Endpoint("POST",ROOT+"/versions/"+ID+"/archive","publish"));}
    void check(Endpoint e,String jwt,int code)throws Exception{var r=request(HttpMethod.valueOf(e.method()),e.path()).contentType("application/json").content("{\"bankVersion\":\"fixture\",\"sourceSha256\":\""+SimulationPresetCatalog.SOURCE_SHA+"\"}");if(jwt!=null)r.header("Authorization","Bearer "+jwt);mvc.perform(r).andExpect(status().is(code));if(code==401||code==403)verifyNoInteractions(service);}
    @ParameterizedTest @MethodSource("endpoints")void missingJwt(Endpoint e)throws Exception{check(e,null,401);}
    @ParameterizedTest @MethodSource("endpoints")void forgedJwt(Endpoint e)throws Exception{String[] t=token("ROLE_ADMIN","simulation-scenarios:"+e.action()).split("\\.");t[2]=(t[2].startsWith("A")?"B":"A")+t[2].substring(1);check(e,String.join(".",t),401);}
    @ParameterizedTest @MethodSource("endpoints")void learnerEvenWithActionGrant(Endpoint e)throws Exception{check(e,token("ROLE_STUDENT","simulation-scenarios:"+e.action()),403);}
    @ParameterizedTest @MethodSource("endpoints")void adminWithoutActionGrant(Endpoint e)throws Exception{check(e,token("ROLE_ADMIN",null),403);}
    @ParameterizedTest @MethodSource("endpoints")void adminWithCorrectAction(Endpoint e)throws Exception{check(e,token("ROLE_ADMIN","simulation-scenarios:"+e.action()),200);}
    @Test void internalSourceRejectsAnonymousAndLearnerOnBothRoutes()throws Exception{for(String suffix:List.of("current",ID)){mvc.perform(get(INTERNAL+"/"+suffix)).andExpect(status().isForbidden());mvc.perform(get(INTERNAL+"/"+suffix).header("Authorization","Bearer "+token("ROLE_STUDENT","simulations:read"))).andExpect(status().isForbidden());}verifyNoInteractions(service);}
    @Test void internalAdminReadKeepsNoStore()throws Exception{mvc.perform(get(INTERNAL+"/current").header("Authorization","Bearer "+token("ROLE_ADMIN","simulation-scenarios:read"))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));verify(service).published();}
    @Test void existingDedicatedSourceTokenCanReadBothPresetContracts()throws Exception{String jwt=new SimulationSourceAccessTest().serviceToken("dts:content-builder:simulation-source:v1",Map.of());mvc.perform(get(INTERNAL+"/current").header(SimulationSourceAccess.HEADER_NAME,jwt)).andExpect(status().isOk());mvc.perform(get(INTERNAL+"/"+ID).header(SimulationSourceAccess.HEADER_NAME,jwt)).andExpect(status().isOk());verify(service).published();verify(service).published(UUID.fromString(ID));}
    @Test void internalHeaderRejectsAccessJwtAndWrongKeyDomain()throws Exception{mvc.perform(get(INTERNAL+"/current").header(SimulationSourceAccess.HEADER_NAME,token("ROLE_ADMIN","simulation-scenarios:read"))).andExpect(status().isForbidden());String wrong=new SimulationSourceAccessTest().serviceToken("wrong-domain",Map.of());mvc.perform(get(INTERNAL+"/current").header(SimulationSourceAccess.HEADER_NAME,wrong)).andExpect(status().isForbidden());verifyNoInteractions(service);}
    @Test void learnerExamPermissionDoesNotExposePresetDefinitionOrOrder()throws Exception{mvc.perform(get(ROOT+"/source").header("Authorization","Bearer "+token("ROLE_STUDENT","simulations:exam"))).andExpect(status().isForbidden());verifyNoInteractions(service);}
    @Test void importRejectsSpoofedActorScenarioOrderAndMalformedBody()throws Exception{String jwt=token("ROLE_ADMIN","simulation-scenarios:create");for(String body:List.of("{","{}","{\"bankVersion\":\"fixture\",\"sourceSha256\":\""+SimulationPresetCatalog.SOURCE_SHA+"\",\"userId\":\"spoof\"}","{\"bankVersion\":\"fixture\",\"sourceSha256\":\""+SimulationPresetCatalog.SOURCE_SHA+"\",\"scenarioIds\":[1,2]}")){mvc.perform(post(ROOT+"/imports").header("Authorization","Bearer "+jwt).contentType("application/json").content(body)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("SIM-PRESET-400"));}verifyNoInteractions(service);}
    @Test void malformedVersionUuidIs400BeforeService()throws Exception{mvc.perform(get(ROOT+"/versions/invalid").header("Authorization","Bearer "+token("ROLE_ADMIN","simulation-scenarios:read"))).andExpect(status().isBadRequest());verifyNoInteractions(service);}
    @Test void sourceIsRawDtoWithNoStoreNotPracticeEnvelope()throws Exception{when(service.source()).thenReturn(PresetFixtures.CATALOG.source());mvc.perform(get(ROOT+"/source").header("Authorization","Bearer "+token("ROLE_ADMIN","simulation-scenarios:read"))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.sourceSha256").value(SimulationPresetCatalog.SOURCE_SHA)).andExpect(jsonPath("$.totalSets").value(15)).andExpect(jsonPath("$.data").doesNotExist());}
}
