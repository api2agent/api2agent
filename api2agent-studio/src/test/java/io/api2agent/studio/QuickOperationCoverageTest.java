package io.api2agent.studio;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;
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
    void studioImportGeneratesTheSameExamplesWithoutApprovingLiveOperations() throws Exception {
        try (var workspace = new StudioWorkspace(new StudioConnections(java.util.Set.of(), java.util.Set.of(), Map.of()))) {
            workspace.importFile(JSON.createObjectNode().put("filename", "store.json").put("source", SPEC));
            var state = workspace.state("");
            assertEquals(6, state.at("/source/examples/mappings").size());
            assertTrue(state.path("reviews").isEmpty());
            for (var protocol : List.of("A2A", "MCP")) {
                var request = JSON.createObjectNode().put("protocol", protocol).put("language", "java").put("operation", "uploadPet");
                var project = workspace.generateExample(request);
                assertEquals("uploadPet", project.path("operation").asText());
                assertTrue(project.path("originAtRuntime").asBoolean());
                assertTrue(project.path("project").isTextual());
                request.remove("operation");
                var archive = workspace.exportExamples(request);
                var files = new HashMap<String, String>();
                try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
                    for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                        files.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                    }
                }
                assertEquals(6, files.keySet().stream().filter(name -> name.endsWith("/request.json")).count());
                assertTrue(files.get("README.md").contains("REPLACE_ME"));
                var uploadEnv = files.entrySet().stream().filter(entry -> entry.getKey().endsWith("-uploadPet/.env.example"))
                        .findFirst().orElseThrow().getValue();
                assertTrue(uploadEnv.contains("AGENT_UPSTREAM_ORIGIN=REPLACE_ME"));
                assertTrue(uploadEnv.contains("AGENT_UPSTREAM_PEERS=REPLACE_ME"));
                assertTrue(uploadEnv.contains("AGENT_ALLOW_SENSITIVE_OPERATIONS=false"));
                assertEquals("A2A".equals(protocol), uploadEnv.contains("AGENT_ACCESS_TOKEN=REPLACE_ME"));
                assertTrue(files.entrySet().stream().anyMatch(entry -> entry.getKey().endsWith("-addPet/.env.example")
                        && entry.getValue().contains("AGENT_UPSTREAM_ACCESS_TOKEN=REPLACE_ME")));
            }
            assertTrue(workspace.state("").path("reviews").isEmpty());
        }
    }

    @Test
    void rejectsExcessiveSampleExpansionFromASmallSchema() throws Exception {
        var requestSchema = """
                {"type":"array","minItems":64,"items":{
                  "type":"array","minItems":64,"items":{"type":"string"}}}
                """;
        var document = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(SPEC);
        var media = document.withObject("/paths/~1pets/post/requestBody/content/application~1json");
        media.set("schema", JSON.readTree(requestSchema));
        var input = JSON.createObjectNode().put("source", document.toString())
                .put("filename", "store.json").put("protocol", "MCP").put("language", "java");
        var report = QuickConversion.preview(input);
        assertEquals(5, report.path("mappings").size());
        assertEquals("addPet", report.at("/excluded/0/operation").asText());
        assertTrue(report.at("/excluded/0/reason").asText().contains("sample"));

        var body = document.withObject("/paths/~1pets/post/requestBody");
        body.put("required", false);
        var optionalBody = QuickConversion.preview(input.put("source", document.toString()).put("operation", "addPet"));
        assertEquals(6, optionalBody.path("mappings").size());
        assertEquals("addPet", optionalBody.path("operation").asText());

        body.put("required", true);
        media.withObjectProperty("schema").put("minItems", 0);
        media.withObject("/schema/items").put("minItems", 512)
                .putObject("items").put("type", "array").put("minItems", 512)
                .putObject("items").put("type", "string");
        var optionalItems = QuickConversion.preview(input.put("source", document.toString()));
        assertEquals(6, optionalItems.path("mappings").size());
    }

    @Test
    void generatesEveryMappedOperationInEachNativeTarget() throws Exception {
        var input = JSON.createObjectNode().put("source", SPEC).put("filename", "store.json");
        var targets = Map.of("A2A", List.of("java", "python", "node", "go", "dotnet", "rust"),
                "MCP", List.of("java", "python", "node", "go", "dotnet", "rust"));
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
