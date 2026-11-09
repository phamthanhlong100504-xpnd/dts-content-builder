package com.dts.content_builder.api.controller;

import com.dts.content_builder.application.service.MemoryTipService;
import com.dts.content_builder.application.service.SimulationService;
import com.dts.content_builder.application.service.TrafficSignService;
import com.dts.content_builder.config.JwtAuthenticationFilter;
import com.dts.content_builder.config.JwtProperties;
import com.dts.content_builder.config.JwtProvider;
import com.dts.content_builder.config.SecurityConfig;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static com.dts.content_builder.config.ContentJwtTestTokens.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers={SimulationController.class,TrafficSignController.class,MemoryTipController.class})
@Import({SecurityConfig.class,JwtAuthenticationFilter.class,JwtProvider.class,JwtProperties.class})
@TestPropertySource(properties={"jwt.secret="+SECRET,"jwt.issuer=dts-identity-service"})
class ContentApiAuthorizationTest {
    @Autowired MockMvc mvc;
    @MockBean SimulationService simulations;
    @MockBean TrafficSignService signs;
    @MockBean MemoryTipService tips;
    record Endpoint(String method,String path,String body,String permission,boolean admin,int success) {}
    static Stream<Endpoint> endpoints() {
        String root="/api/v1/content-builder";
        String sign="""
          {"sourceId":1,"bankVersion":"fixture","code":"P.101","name":"Fixture sign",
           "category":"cam","categoryName":"Fixture category","meaning":"Meaning","quickTip":"Tip",
           "sourceImage":"fixture.webp","mediaFileId":"00000000-0000-4000-8000-000000000002","applicableLicenses":["B"]}
          """;
        String tip="""
          {"sourceId":1,"bankVersion":"fixture","sortOrder":1,"title":"Fixture tip","quickRule":"Rule","explanation":"Explanation"}
          """;
        return Stream.of(
            new Endpoint("GET",root+"/simulations/1",null,"simulation-scenarios:read",true,200),
            new Endpoint("POST",root+"/simulations/1/evaluate","{\"selectedSecond\":17.4}","simulation-scenarios:read",true,200),
            new Endpoint("GET",root+"/traffic-signs?bankVersion=fixture",null,"traffic-signs:read",false,200),
            new Endpoint("GET",root+"/traffic-signs/00000000-0000-4000-8000-000000000002",null,"traffic-signs:read",false,200),
            new Endpoint("POST",root+"/traffic-signs/draft",sign,"traffic-signs:create",true,201),
            new Endpoint("POST",root+"/traffic-signs/published",sign,"traffic-signs:create",true,403),
            new Endpoint("GET",root+"/memory-tips?bankVersion=fixture",null,"memory-tips:read",false,200),
            new Endpoint("GET",root+"/memory-tips/00000000-0000-4000-8000-000000000002",null,"memory-tips:read",false,200),
            new Endpoint("POST",root+"/memory-tips/draft",tip,"memory-tips:create",true,201),
            new Endpoint("POST",root+"/memory-tips/published",tip,"memory-tips:create",true,403)
        );
    }
    private void perform(Endpoint endpoint,String jwt,int expected) throws Exception {
        MockHttpServletRequestBuilder builder=request(HttpMethod.valueOf(endpoint.method),endpoint.path)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON);
        if(endpoint.body != null)builder.content(endpoint.body);
        if(jwt != null)builder.header("Authorization","Bearer "+jwt);
        mvc.perform(builder).andExpect(status().is(expected));
        if(expected == 401 || expected == 403)verifyNoInteractions(simulations,signs,tips);
    }
    @ParameterizedTest @MethodSource("endpoints") void missingJwtIs401(Endpoint e) throws Exception {perform(e,null,401);}
    @ParameterizedTest @MethodSource("endpoints") void forgedSignatureIs401(Endpoint e) throws Exception {
        String jwt=token("ROLE_ADMIN",e.permission);String[] parts=jwt.split("\\.");
        parts[2]=(parts[2].startsWith("A")?"B":"A")+parts[2].substring(1);
        perform(e,String.join(".",parts),401);
    }
    @ParameterizedTest @MethodSource("endpoints") void expiredJwtIs401(Endpoint e) throws Exception {
        perform(e,signed(Map.of("sub",USER.toString(),"iss","dts-identity-service","exp",Date.from(Instant.now().minusSeconds(60)),
                "roles",List.of("ROLE_ADMIN"),"permissions",List.of(e.permission)),SECRET),401);
    }
    @ParameterizedTest @MethodSource("endpoints") void wrongIssuerIs401(Endpoint e) throws Exception {
        perform(e,signed(Map.of("sub",USER.toString(),"iss","other-service","exp",Date.from(Instant.now().plusSeconds(300)),
                "roles",List.of("ROLE_ADMIN"),"permissions",List.of(e.permission)),SECRET),401);
    }
    @ParameterizedTest @MethodSource("endpoints") void adminWithoutPermissionIs403(Endpoint e) throws Exception {perform(e,token("ROLE_ADMIN",null),403);}
    @ParameterizedTest @MethodSource("endpoints") void adminWithDifferentPermissionIs403(Endpoint e) throws Exception {perform(e,token("ROLE_ADMIN","other:read"),403);}
    @ParameterizedTest @MethodSource("endpoints") void studentRequiresPermission(Endpoint e) throws Exception {perform(e,token("ROLE_STUDENT",null),403);}
    @ParameterizedTest @MethodSource("endpoints") void studentCanOnlyReadPermittedReferenceContent(Endpoint e) throws Exception {
        perform(e,token("ROLE_STUDENT",e.permission),e.admin?403:e.success);
    }
    @ParameterizedTest @MethodSource("endpoints") void authorizedAdminReachesService(Endpoint e) throws Exception {
        perform(e,token("ROLE_ADMIN",e.permission),e.success);
        if(e.method.equals("POST") && e.path.contains("traffic-signs") && e.path.endsWith("/draft")) {
            verify(signs).createDraft(any(),eq(USER));
        }
        if(e.method.equals("POST") && e.path.contains("memory-tips") && e.path.endsWith("/draft")) {
            verify(tips).createDraft(any(),eq(USER));
        }
        // Direct-publish routes must not call the service; perform() verifies zero interactions for 403.
    }
    @Test
    void legacyDirectPublishIsForbiddenEvenWithCreateUpdateAndPublishGrants() throws Exception {
        // The direct publication routes remain permanently closed; only review/release may publish.
        for (Endpoint endpoint : endpoints().filter(e -> e.path().endsWith("/published")).toList()) {
            String resource = endpoint.permission().substring(0, endpoint.permission().indexOf(':'));
            String jwt = signed(Map.of(
                "sub", USER.toString(),
                "iss", "dts-identity-service",
                "exp", Date.from(Instant.now().plusSeconds(300)),
                "roles", List.of("ROLE_ADMIN"),
                "permissions", List.of(resource+":create", resource+":update", resource+":publish")
            ), SECRET);
            perform(endpoint, jwt, 403);
        }
    }
}
