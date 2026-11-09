package com.dts.content_builder.guide;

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
import java.util.stream.Stream;
import static com.dts.content_builder.config.ContentJwtTestTokens.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers=GuideController.class)
@Import({SecurityConfig.class,JwtAuthenticationFilter.class,JwtProvider.class,JwtProperties.class,GuideAdvice.class})
@TestPropertySource(properties={"jwt.secret="+SECRET,"jwt.issuer=dts-identity-service"})
class GuideApiSecurityTest {
    @Autowired MockMvc mvc;@MockBean GuideService service;
    static final String ROOT="/api/v1/content-builder/simulation-guide";
    record Endpoint(String method,String path,String permission) { }
    static Stream<Endpoint> admins() {return Stream.of(new Endpoint("GET","/admin","read"),new Endpoint("GET","/admin/preview","read"),new Endpoint("PUT","/admin/draft","update"),new Endpoint("POST","/admin/publish","publish"),new Endpoint("GET","/admin/versions","read"),new Endpoint("GET","/admin/versions/1","read"));}
    void check(Endpoint endpoint,String jwt,int status)throws Exception {var request=request(HttpMethod.valueOf(endpoint.method()),ROOT+endpoint.path()).contentType("application/json").content("{\"expectedRevision\":1}");if(jwt!=null)request.header("Authorization","Bearer "+jwt);mvc.perform(request).andExpect(status().is(status));if(status==401||status==403)verifyNoInteractions(service);}
    @ParameterizedTest @MethodSource("admins") void anonymousIs401(Endpoint e)throws Exception {check(e,null,401);}
    @ParameterizedTest @MethodSource("admins") void forgedSignatureIs401(Endpoint e)throws Exception {String[] pieces=token("ROLE_ADMIN","simulation-guides:"+e.permission()).split("\\.");pieces[2]=(pieces[2].startsWith("A")?"B":"A")+pieces[2].substring(1);check(e,String.join(".",pieces),401);}
    @ParameterizedTest @MethodSource("admins") void studentWithGuidePermissionStillCannotAdminister(Endpoint e)throws Exception {check(e,token("ROLE_STUDENT","simulation-guides:"+e.permission()),403);}
    @ParameterizedTest @MethodSource("admins") void adminNeedsMatchingDedicatedPermission(Endpoint e)throws Exception {check(e,token("ROLE_ADMIN","simulation-scenarios:publish"),403);}
    @ParameterizedTest @MethodSource("admins") void authorizedAdminReachesService(Endpoint e)throws Exception {
        if(e.path().equals("/admin/preview")) {
            var guide=new GuideContent(new com.fasterxml.jackson.databind.ObjectMapper());
            var draft=new GuideModel.Revision(GuideModel.PAGE_KEY,1,1,"DRAFT",guide.template(),java.time.Instant.EPOCH,USER.toString(),null,null,GuideModel.SECTIONS);
            var published=new GuideModel.Revision(GuideModel.PAGE_KEY,1,1,"PUBLISHED",guide.template(),java.time.Instant.EPOCH,USER.toString(),java.time.Instant.EPOCH,USER.toString(),GuideModel.SECTIONS);
            var bank=new GuideModel.BankInfo("fixture-bank",6,120,java.util.List.of("Sớm","5 điểm","4 điểm","3 điểm","2 điểm","1 điểm","Muộn"),guide.mockExam());
            when(service.admin()).thenReturn(new GuideModel.Admin(USER.toString(),1,draft,published,guide.template(),bank,guide.display(draft),GuideContent.POLICY));
        }
        check(e,token("ROLE_ADMIN","simulation-guides:"+e.permission()),200);
        if(e.path().equals("/admin/preview")) {
            verify(service).admin();
            mvc.perform(get(ROOT+"/admin/preview").header("Authorization","Bearer "+token("ROLE_ADMIN","simulation-guides:read")))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.pageKey").value("SIMULATION_GUIDE"))
                .andExpect(jsonPath("$.content.comparison.exam.badge").value("Đã phát hành"));
        }
    }
    @Test void learnerPublishedReadRequiresSimulationsPermission()throws Exception {
        mvc.perform(get(ROOT+"/current").param("licenseClass","B")).andExpect(status().isUnauthorized());
        mvc.perform(get(ROOT+"/current").param("licenseClass","B").header("Authorization","Bearer "+token("ROLE_STUDENT","practice:read"))).andExpect(status().isForbidden());verifyNoInteractions(service);
        mvc.perform(get(ROOT+"/current").param("licenseClass","B").header("Authorization","Bearer "+token("ROLE_STUDENT","simulations:read"))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));verify(service).current("B",null,null);
    }
    @Test void licenseQueryIsRequired()throws Exception {mvc.perform(get(ROOT+"/current").header("Authorization","Bearer "+token("ROLE_STUDENT","simulations:read"))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("GUIDE-400"));verifyNoInteractions(service);}
    @Test void malformedBodyIs400WithoutServiceWrite()throws Exception {mvc.perform(put(ROOT+"/admin/draft").contentType("application/json").content("{").header("Authorization","Bearer "+token("ROLE_ADMIN","simulation-guides:update"))).andExpect(status().isBadRequest());verifyNoInteractions(service);}
    @Test void unpublishedAndConflictHaveStableErrorsAndNoStore()throws Exception {
        when(service.current(any(),any(),any())).thenThrow(new GuideException(404,"GUIDE-404-UNPUBLISHED","No publication"));mvc.perform(get(ROOT+"/current").param("licenseClass","B").header("Authorization","Bearer "+token("ROLE_STUDENT","simulations:read"))).andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("GUIDE-404-UNPUBLISHED")).andExpect(header().string("Cache-Control","no-store"));
        when(service.publish(any())).thenThrow(GuideException.conflict());mvc.perform(post(ROOT+"/admin/publish").contentType("application/json").content("{\"expectedRevision\":1}").header("Authorization","Bearer "+token("ROLE_ADMIN","simulation-guides:publish"))).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("GUIDE-409"));
    }
    @Test void databaseDetailsAreNotLeaked()throws Exception {when(service.admin()).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("fixture-password-jdbc-host"));mvc.perform(get(ROOT+"/admin").header("Authorization","Bearer "+token("ROLE_ADMIN","simulation-guides:read"))).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.error").value("GUIDE-503")).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("fixture-password"))));}
    @Test void queryUserIdIsPassedToServiceForActorBinding()throws Exception {mvc.perform(get(ROOT+"/current").param("licenseClass","B").param("bankVersion","fixture").param("userId",USER.toString()).header("Authorization","Bearer "+token("ROLE_STUDENT","simulations:read"))).andExpect(status().isOk());verify(service).current("B","fixture",USER.toString());}
}
