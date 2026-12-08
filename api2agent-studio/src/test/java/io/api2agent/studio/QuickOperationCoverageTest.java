package io.api2agent.studio;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static io.api2agent.studio.StudioJson.JSON;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuickOperationCoverageTest {
    private static final String SPEC = """
            {"openapi":"3.0.4","info":{"title":"Store","version":"1"},"servers":[{"url":"/api/v3"}],
             "paths":{
               "/pets":{"post":{"operationId":"addPet","security":[{"oauth":["read"]}],
                 "requestBody":{"required":true,"content":{"application/json":{"schema":{"type":"object","required":["name"],
                   "properties":{"name":{"type":"string"}}}},"application/xml":{"schema":{"type":"object"}}}},
                 "responses":{"200":{"description":"OK"},"default":{"description":"Error"}}},
                 "get":{"operationId":"findPets","security":[{"oauth":["read"]}],
                   "parameters":[{"name":"tags","in":"query","required":true,"schema":{"type":"array","items":{"type":"string"}}}],
                   "responses":{"200":{"description":"OK","content":{"application/json":{"schema":{"type":"array","items":{
                     "type":"object","properties":{"name":{"type":"string"},"password":{"type":"string"}}}}}}}}}},
               "/pets/{id}":{"delete":{"operationId":"deletePet","parameters":[
                 {"name":"id","in":"path","required":true,"schema":{"type":"integer","format":"int64"}},
                 {"name":"api_key","in":"header","schema":{"type":"string"}}],
                 "responses":{"200":{"description":"OK"},"default":{"description":"Error"}}}},
               "/pets/{id}/image":{"post":{"operationId":"uploadPet","parameters":[
                 {"name":"id","in":"path","required":true,"schema":{"type":"integer","format":"int64"}}],
                 "requestBody":{"content":{"application/octet-stream":{"schema":{"type":"string","format":"binary"}}}},
                 "responses":{"200":{"description":"OK"},"default":{"description":"Error"}}}},
               "/user/login":{"get":{"operationId":"login","parameters":[
                 {"name":"password","in":"query","schema":{"type":"string"}}],
                 "responses":{"200":{"description":"OK","headers":{"X-Limit":{"schema":{"type":"integer"}}},
                   "content":{"application/json":{"schema":{"type":"string"}}}}}}},
               "/user/logout":{"get":{"operationId":"logout","responses":{"200":{"description":"OK"},"default":{"description":"Error"}}}}
             },
             "components":{"securitySchemes":{
               "oauth":{"type":"oauth2","flows":{"implicit":{"authorizationUrl":"https://login.example.test/auth","scopes":{"read":"Read"}}}}
             }}}
            """;

    @Test
    void generatesEveryMappedOperationInEachNativeTarget() throws Exception {
        var input = JSON.createObjectNode().put("source", SPEC).put("filename", "store.json");
        var targets = Map.of("A2A", List.of("java", "python", "node", "go", "dotnet", "rust"),
                "MCP", List.of("java", "python", "node"));
        for (var target : targets.entrySet()) {
            input.put("protocol", target.getKey());
            for (var language : target.getValue()) {
                input.put("language", language);
                var result = QuickConversion.preview(input);
                assertEquals(6, result.path("mappings").size(), result.path("excluded").toString());
                for (String operation : List.of("addPet", "deletePet", "uploadPet", "findPets", "login", "logout")) {
                    var selected = QuickConversion.preview(input.put("operation", operation));
                    assertEquals(operation, selected.path("operation").asText());
                    assertTrue(selected.path("code").isTextual());
                    assertTrue(selected.path("project").isTextual());
                }
                input.remove("operation");
            }
        }
        var overHttp = QuickConversion.preview(input.put("protocol", "A2A").put("language", "java")
                .put("sourceOrigin", "http://example.test"));
        assertTrue(overHttp.path("excluded").size() >= 3);
    }
}
