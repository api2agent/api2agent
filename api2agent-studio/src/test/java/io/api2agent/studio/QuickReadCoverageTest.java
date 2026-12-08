package io.api2agent.studio;

import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

import static io.api2agent.studio.StudioJson.JSON;
import static org.junit.jupiter.api.Assertions.*;

class QuickReadCoverageTest {
    private static final String SPEC = """
            {"openapi":"3.0.4","info":{"title":"Store","version":"1"},"servers":[{"url":"/api/v3"}],
             "paths":{
               "/users/{username}":{"get":{"operationId":"findUser","parameters":[
                 {"name":"username","in":"path","required":true,"schema":{"type":"string"}}],
                 "responses":{"200":{"description":"OK","content":{"application/json":{"schema":{"type":"object","properties":{
                    "name":{"type":"string"},"password":{"type":"string"}}}}}}}}},
               "/store/inventory":{"get":{"operationId":"inventory","security":[{"key":[]},{"oauth":["read"]}],
                 "responses":{"200":{"description":"OK","content":{"application/json":{"schema":{"type":"object",
                    "additionalProperties":{"type":"integer","format":"int32"}}}}}}}},
               "/pets":{"get":{"operationId":"findPets","security":[{"oauth":["read"]}],"responses":{"204":{"description":"OK"}}},
                 "post":{"operationId":"addPet","responses":{"204":{"description":"OK"}}}},
               "/user/logout":{"get":{"operationId":"logout","responses":{"200":{"description":"OK"}}}}
             },
             "components":{"securitySchemes":{
               "key":{"type":"apiKey","in":"header","name":"api_key"},
               "oauth":{"type":"oauth2","flows":{"implicit":{"authorizationUrl":"https://login.example.test/auth","scopes":{"read":"Read"}}}}
             }}}
            """;

    @Test
    void doesNotDropRequirementsFromACombinedSecurityAlternative() throws Exception {
        String source = SPEC.replace("[{\"key\":[]},{\"oauth\":[\"read\"]}]", "[{\"key\":[],\"oauth\":[\"read\"]}]");
        var input = JSON.createObjectNode().put("source", source).put("filename", "store.json")
                .put("language", "java").put("protocol", "A2A");
        var report = QuickConversion.preview(input);
        assertEquals(4, report.path("mappings").size());
        var excluded = report.path("excluded").valueStream()
                .filter(item -> item.path("operation").asText().equals("inventory")).findFirst().orElseThrow();
        assertTrue(excluded.path("reason").asText().contains("OAuth"));
    }

    @Test
    void reportsEveryOperationAndGeneratesBothAnonymousAndProtectedReads() throws Exception {
        var input = JSON.createObjectNode().put("source", SPEC).put("filename", "store.json").put("language", "java");
        for (String protocol : List.of("A2A", "MCP")) {
            var report = QuickConversion.preview(input.put("protocol", protocol).put("operation", "findUser"));
            assertEquals(5, report.path("mappings").size());
            assertTrue(report.path("excluded").isEmpty());
            assertTrue(report.path("mappings").valueStream().anyMatch(item ->
                    item.path("operation").asText().equals("logout") && item.path("requiresSetup").asBoolean()));
            assertTrue(report.path("mappings").valueStream().anyMatch(item ->
                    item.path("operation").asText().equals("findPets") && item.path("requiresSetup").asBoolean()));
            assertTrue(report.path("code").asText().contains("/api/v3/users/{username}"));
            assertFalse(report.path("requiresApiKey").asBoolean());
            var protectedRead = QuickConversion.preview(input.put("operation", "inventory"));
            assertTrue(protectedRead.path("requiresApiKey").asBoolean());
            assertTrue(protectedRead.path("originAtRuntime").asBoolean());
            assertTrue(Base64.getDecoder().decode(protectedRead.path("project").asText()).length > 0);
            assertTrue(protectedRead.path("code").asText().contains("api_key"));
        }
        var overHttp = QuickConversion.preview(input.put("operation", "findUser").put("sourceOrigin", "http://store.example.test"));
        assertEquals(1, overHttp.path("mappings").size());
        assertTrue(overHttp.path("excluded").valueStream().anyMatch(item -> item.path("reason").asText().contains("require HTTPS")));
    }
}
