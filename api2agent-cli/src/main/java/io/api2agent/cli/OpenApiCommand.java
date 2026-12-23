package io.api2agent.cli;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.openapi.LocalOpenApiConverter;
import io.api2agent.studio.QuickConversion;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class OpenApiCommand {
    private OpenApiCommand() {}

    private static String protocol(String value) {
        var protocol = value.toUpperCase(Locale.ROOT);
        if (!Set.of("A2A", "MCP").contains(protocol)) throw Cli.usage();
        return protocol;
    }

    private static String read(Path path) {
        try {
            var bytes = LocalOpenApiConverter.readSource(path);
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (IOException failure) {
            throw new CliProblem("INPUT_UNAVAILABLE", "Use a readable local UTF-8 JSON or YAML file up to 64 KiB.");
        }
    }

    static void convert(String file, Map<String, String> options, PrintStream out, boolean json) throws Exception {
        var protocol = protocol(options.getOrDefault("protocol", "a2a"));
        var language = options.getOrDefault("language", "python").toLowerCase(Locale.ROOT);
        if (!Set.of("python", "java", "node", "dotnet", "go", "rust").contains(language)) throw Cli.usage();
        boolean list = options.containsKey("list");
        if (list && (options.containsKey("operation") || options.containsKey("output"))) throw Cli.usage();
        var path = Path.of(file);
        var source = read(path);
        ObjectNode result;
        try {
            result = QuickConversion.example(path.getFileName().toString(), source, protocol, language, options.get("operation"), list);
        } catch (IOException | IllegalArgumentException failure) {
            throw new CliProblem("CONVERSION_FAILED", "Check the OpenAPI 3.0 or 3.1 document and operation ID. Use convert FILE --list.");
        }
        if (list) {
            list(result, out, json);
            return;
        }
        if (!result.has("project")) throw new CliProblem("NO_PROJECT", "Use convert FILE --list to see excluded operations.");
        var target = Path.of(options.getOrDefault("output", protocol.toLowerCase(Locale.ROOT) + "-" + language + ".zip"));
        if (!target.toString().toLowerCase(Locale.ROOT).endsWith(".zip")) throw Cli.usage();
        try {
            Files.write(target, Base64.getDecoder().decode(result.path("project").asText()), StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException exists) {
            throw new CliProblem("OUTPUT_EXISTS", "Choose a new filename with --output FILE.zip.");
        } catch (IOException failure) {
            throw new CliProblem("OUTPUT_FAILED", "Choose a writable directory with enough free space.");
        }
        var summary = PackageJson.JSON.createObjectNode().put("ok", true).put("code", "PROJECT_WRITTEN")
                .put("protocol", protocol).put("language", language)
                .put("eligible", result.path("mappings").size()).put("excluded", result.path("excluded").size())
                .put("output", target.toString());
        var operations = summary.putArray("operations");
        if (result.has("operation")) {
            summary.set("operation", result.get("operation"));
            operations.add(result.get("operation"));
        } else {
            result.path("mappings").forEach(mapping -> operations.add(mapping.get("operation")));
        }
        summary.put("exported", operations.size());
        if (json) {
            out.println(summary);
            return;
        }
        boolean single = operations.size() == 1;
        var label = single ? safe(operations.get(0).asText()) : operations.size() + " operations";
        out.printf("%s / %s / %s -> %s%n", protocol, language, label, safe(target.toString()));
        int excluded = result.path("excluded").size();
        out.printf("Exported %d of %d eligible operations (%d excluded).%n",
                operations.size(), result.path("mappings").size(), excluded);
        if (excluded > 0) out.println("Use --list to see why operations were excluded.");
        out.println(single ? "Unzip the project and follow README.md. Sample request: request.json"
                : "Unzip and open README.md or operations.json. Each folder in operations/ is a standalone project.");
    }

    private static void list(ObjectNode result, PrintStream out, boolean json) {
        if (json) {
            var report = PackageJson.JSON.createObjectNode().put("ok", true).put("protocol", result.path("protocol").asText());
            report.set("mappings", result.path("mappings"));
            report.set("excluded", result.path("excluded"));
            out.println(report);
            return;
        }
        out.printf("%d eligible, %d excluded%n", result.path("mappings").size(), result.path("excluded").size());
        for (var key : new String[]{"mappings", "excluded"}) {
            for (var item : result.path(key)) {
                out.printf("%s  %s %s%s%n", safe(item.path("operation").asText()), safe(item.path("method").asText()),
                        safe(item.path("path").asText()), item.has("reason") ? "  excluded: " + safe(item.path("reason").asText()) : "");
            }
        }
    }

    private static String safe(String text) {
        return text.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", "?");
    }

    static void serve(String value, String file, Map<String, String> options, PrintStream out, boolean json) throws Exception {
        var protocol = protocol(value);
        var operation = options.get("operation");
        var peers = options.get("peers");
        boolean check = options.containsKey("check");
        if (peers != null && (operation == null || check)) throw Cli.usage();
        var path = Path.of(file);
        var source = read(path);
        QuickConversion.Session mock = (name, agent) -> {
            if (check) {
                var report = agent.verify(protocol, name, PackageJson.JSON.createObjectNode());
                if (!"PASSED".equals(report.path("status").asText())) {
                    throw new CliProblem("MOCK_FAILED", "Could not verify the synthetic response for this operation.");
                }
            } else {
                LocalAgent.listen(agent, out, json, "MOCK", name);
            }
        };
        ObjectNode plan;
        try {
            if (peers == null) {
                var name = QuickConversion.withMock(path.getFileName().toString(), source, protocol, operation, mock);
                if (check) Cli.diagnostic(out, json, true, "MOCK_VERIFIED", protocol + " " + safe(name) + " passed locally.");
                return;
            }
            plan = QuickConversion.livePlan(path.getFileName().toString(), source, protocol, operation);
        } catch (CliProblem problem) {
            throw problem;
        } catch (IllegalArgumentException | IOException invalid) {
            throw new CliProblem("READ_REQUIRED", "Select one anonymous GET or HEAD with --operation ID, one HTTPS server and no required inputs. Use convert for other operations.");
        }
        try (var agent = new LocalAgent().start(QuickAgent.activate(plan, peers))) {
            LocalAgent.listen(agent, out, json, "LIVE", operation);
        }
    }
}
