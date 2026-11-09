package com.dts.content_builder.adminrelease;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;

class ReleaseAccessTest {
    final ReleaseAccess access=new ReleaseAccess();
    final UUID admin=UUID.randomUUID();
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void login(String... rights){
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            admin.toString(),null,Arrays.stream(rights).map(SimpleGrantedAuthority::new).toList()));
    }
    @Test void anonymousCannotAccessRelease(){
        assertEquals(403,assertThrows(ReleaseException.class,()->access.require("content-releases:read")).status.value());
    }
    @Test void adminRoleAloneDoesNotGrantAccess(){
        login("ROLE_ADMIN");
        assertEquals(403,assertThrows(ReleaseException.class,()->access.require("content-releases:create")).status.value());
    }
    @Test void learnerWithReleaseCapabilityCannotAccessAdmin(){
        login("ROLE_STUDENT","PERM_content-releases:read");
        assertEquals(403,assertThrows(ReleaseException.class,()->access.require("content-releases:read")).status.value());
    }
    @Test void createNeedsBothReleaseCreateAndSubjectPublish(){
        login("ROLE_ADMIN","PERM_content-releases:create");
        assertEquals(403,assertThrows(ReleaseException.class,()->access.forCreation("questions")).status.value());
        login("ROLE_ADMIN","PERM_questions:publish");
        assertEquals(403,assertThrows(ReleaseException.class,()->access.forCreation("questions")).status.value());
        login("ROLE_ADMIN","PERM_content-releases:create","PERM_questions:publish");
        assertEquals(admin,access.forCreation("questions"));
    }
    @Test void unknownReleaseTypeAndResourceAreRejected(){
        assertEquals(400,assertThrows(ReleaseException.class,()->ResourceMapping.resource("BAD_TYPE")).status.value());
        login("ROLE_ADMIN","PERM_content-releases:create","PERM_questions:publish");
        assertEquals(400,assertThrows(ReleaseException.class,()->access.forCreation("official-exams")).status.value());
    }
    @Test void oneTypeMapsToOneExpectedSource(){
        assertEquals("simulation-scenarios",ResourceMapping.resource("SIMULATION_BANK"));
        assertEquals("questions",ResourceMapping.resource("THEORY_QUESTION_BANK"));
        assertTrue(ResourceMapping.needsPractice("SIMULATION_EXAM_SETS"));
        assertFalse(ResourceMapping.needsPractice("SIMULATION_GUIDE"));
    }
    /** BE02 added an idempotent PREPARE retry; it must never be mistaken for activation. */
    @Test void releaseControllerAllowsPrepareRetryButNeverPublishesOrActivates() throws Exception {
        var methods=Arrays.stream(ReleaseController.class.getDeclaredMethods()).map(java.lang.reflect.Method::getName).toList();
        assertFalse(methods.contains("publish"));
        assertFalse(methods.contains("activate"));
        assertTrue(methods.contains("retry"));
        var retry=ReleaseController.class.getDeclaredMethod("retry",UUID.class);
        var route=retry.getAnnotation(org.springframework.web.bind.annotation.PostMapping.class);
        assertNotNull(route);
        assertArrayEquals(new String[]{"/{releaseId}/retry"},route.value());
        assertEquals(409,assertThrows(ReleaseException.class,()->ReleaseService.requireValidatedManifest(false)).status.value());
    }
}
