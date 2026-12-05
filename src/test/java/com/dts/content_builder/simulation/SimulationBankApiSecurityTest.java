package com.dts.content_builder.simulation;
import com.dts.content_builder.config.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.HttpMethod;
import java.util.stream.Stream;
import static com.dts.content_builder.config.ContentJwtTestTokens.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@WebMvcTest(controllers={SimulationBankController.class,InternalSimulationBankController.class})
@Import({SecurityConfig.class,JwtAuthenticationFilter.class,JwtProvider.class,JwtProperties.class,SimulationSourceAccess.class,SimulationBankAdvice.class})
@TestPropertySource(properties={"jwt.secret="+SECRET,"jwt.issuer=dts-identity-service"})
class SimulationBankApiSecurityTest {
    @Autowired MockMvc mvc;@MockBean SimulationBankService service;
    record Endpoint(String method,String path,String action) { }
    static Stream<Endpoint> endpoints() { String r="/api/v1/content-builder/simulation-banks";return Stream.of(new Endpoint("GET",r+"/source","read"),new Endpoint("GET",r,"read"),new Endpoint("GET",r+"/fixture","read"),new Endpoint("POST",r+"/resolve-media","create"),new Endpoint("POST",r+"/imports","create"),new Endpoint("POST",r+"/fixture/publish","publish")); }
    void check(Endpoint e,String jwt,int code) throws Exception {
        var r=request(HttpMethod.valueOf(e.method()),e.path()).contentType("application/json").content("{\"bankVersion\":\"fixture\",\"bindings\":[]}");if(jwt!=null)r.header("Authorization","Bearer "+jwt);
        mvc.perform(r).andExpect(status().is(code));if(code==401||code==403)verifyNoInteractions(service);
    }
    @ParameterizedTest @MethodSource("endpoints") void missingJwt(Endpoint e)throws Exception { check(e,null,401); }
    @ParameterizedTest @MethodSource("endpoints") void invalidSignature(Endpoint e)throws Exception { String[] t=token("ROLE_ADMIN","simulation-scenarios:"+e.action()).split("\\.");t[2]=(t[2].startsWith("A")?"B":"A")+t[2].substring(1);check(e,String.join(".",t),401); }
    @ParameterizedTest @MethodSource("endpoints") void studentEvenWithPermission(Endpoint e)throws Exception { check(e,token("ROLE_STUDENT","simulation-scenarios:"+e.action()),403); }
    @ParameterizedTest @MethodSource("endpoints") void adminWithoutPermission(Endpoint e)throws Exception { check(e,token("ROLE_ADMIN",null),403); }
    @ParameterizedTest @MethodSource("endpoints") void authorizedAdmin(Endpoint e)throws Exception { check(e,token("ROLE_ADMIN","simulation-scenarios:"+e.action()),200); }
    @Test void internalDeniesAnonymousAndLearner()throws Exception {
        for(String p:new String[]{"current","fixture"}) {
            mvc.perform(get("/api/v1/content-builder/internal/simulation-banks/"+p)).andExpect(status().isForbidden());
            mvc.perform(get("/api/v1/content-builder/internal/simulation-banks/"+p).header("Authorization","Bearer "+token("ROLE_STUDENT","simulations:read"))).andExpect(status().isForbidden());
        }verifyNoInteractions(service);
    }
    @Test void authorizedAdminCanReadInternalWithNoStore()throws Exception {
        mvc.perform(get("/api/v1/content-builder/internal/simulation-banks/current").header("Authorization","Bearer "+token("ROLE_ADMIN","simulation-scenarios:read"))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
    }
    @Test void dedicatedServiceHeaderReachesPublishedSource()throws Exception {
        String jwt=new SimulationSourceAccessTest().serviceToken("dts:content-builder:simulation-source:v1",java.util.Map.of());
        when(service.publishedWithDisplayNames(null)).thenReturn(new SimulationBankModel.PublishedBank(
                null, "PUBLISHED", true, null, null, null, null,
                new SimulationBankModel.DisplayNames(java.util.Map.of(1, "Chương mới"), java.util.Map.of())));
        mvc.perform(get("/api/v1/content-builder/internal/simulation-banks/current").header(SimulationSourceAccess.HEADER_NAME,jwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayNames.chapters['1']").value("Chương mới"));
        verify(service).publishedWithDisplayNames(null);
    }
    @Test void malformedImportIs400WithoutCallingService()throws Exception {
        mvc.perform(post("/api/v1/content-builder/simulation-banks/imports").header("Authorization","Bearer "+token("ROLE_ADMIN","simulation-scenarios:create")).contentType("application/json").content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("SIM-400"));verifyNoInteractions(service);
    }
}
