package io.api2agent.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Operation;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static io.api2agent.studio.StudioJson.JSON;

record ExampleProject(String language, String protocol, String main, String run, Map<String, String> files) {
    private static final Pattern SLOT = Pattern.compile("@@([A-Z_]+)@@");
    private static final String JAVA = "src/main/java/example/agent/";

    static ExampleProject target(String language, String protocol) {
        boolean agent = protocol.equals("A2A");
        if (!agent && !Set.of("python", "node", "java").contains(language)) {
            throw new IllegalArgumentException("Unsupported MCP language.");
        }
        var files = new LinkedHashMap<String, String>();
        String root = "/examples/" + language + "/";
        String directory = root + protocol.toLowerCase(Locale.ROOT) + "/";
        String run;
        String main;
        switch (language) {
            case "java" -> {
                main = JAVA + "Agent.java";
                files.put(main, agent ? "/native-java/Agent.java.template" : "/native-java/McpAgent.java.template");
                files.put(JAVA + "RestAccess.java", "/native-java/RestAccess.java.template");
                files.put("pom.xml", agent ? "/native-java/pom.xml" : "/native-java/mcp-pom.xml");
                if (agent) {
                    files.put(JAVA + "AgentProtocol.java", "/native-java/AgentProtocol.java.template");
                    files.put("src/main/resources/application.properties", "/native-java/application.properties");
                }
                run = agent ? "mvn spring-boot:run" : "mvn -q package\njava -jar target/rest-mcp-agent-1.0.0.jar";
            }
            case "python", "node" -> {
                boolean python = language.equals("python");
                String extension = python ? ".py" : ".mjs";
                main = "agent" + extension;
                String dependencies = python ? "requirements.txt" : "package.json";
                files.put(main, directory + main);
                files.put("support" + extension, root + "shared/support" + extension);
                if (agent) files.put("transport" + extension, directory + "transport" + extension);
                files.put(dependencies, directory + dependencies);
                run = python ? "python -m pip install -r requirements.txt\npython agent.py" : "npm install\nnode agent.mjs";
            }
            case "go" -> {
                main = "main.go";
                run = "go run .";
                files.put(main, directory + main);
                files.put("support.go", directory + "support.go");
                files.put("go.mod", directory + "go.mod");
                files.put("go.sum", directory + "go.sum");
            }
            case "dotnet" -> {
                main = "Program.cs";
                run = "dotnet run --project Agent.csproj";
                files.put(main, directory + main);
                files.put("Support.cs", directory + "Support.cs");
                files.put("Agent.csproj", directory + "Agent.csproj");
            }
            case "rust" -> {
                main = "src/main.rs";
                run = "cargo run";
                files.put(main, directory + main);
                files.put("src/support.rs", directory + "src/support.rs");
                files.put("Cargo.toml", directory + "Cargo.toml");
            }
            default -> throw new IllegalArgumentException("Unknown language.");
        }
        return new ExampleProject(language, protocol, main, run, files);
    }

    void attach(ObjectNode result, Map<String, String> values, Operation operation, String server,
                Map<String, Object> sample, boolean protectedRead) throws IOException {
        if (server.startsWith("/")) {
            result.put("originAtRuntime", true);
        } else {
            result.put("server", server);
        }
        result.put("file", main).put("operation", operation.operationId()).put("run", run);
        if (protectedRead) result.put("requiresApiKey", true);
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            for (var file : files.entrySet()) {
                String template = resource(file.getValue());
                String rendered = SLOT.matcher(template).replaceAll(match -> {
                    String value = values.get(match.group(1));
                    if (language.equals("dotnet")) {
                        value = value.replace("\u0085", "\\u0085").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
                    }
                    return Matcher.quoteReplacement(value);
                });
                if (file.getKey().equals(main)) result.put("code", rendered);
                entry(zip, file.getKey(), rendered);
            }
            entry(zip, "request.json", request(operation, sample));
            entry(zip, "README.md", instructions(server, protectedRead));
        }
        result.put("project", Base64.getEncoder().encodeToString(bytes.toByteArray()));
    }

    private String request(Operation operation, Map<String, Object> sample) throws IOException {
        var request = JSON.createObjectNode();
        ObjectNode arguments;
        if (protocol.equals("A2A")) {
            var message = request.putObject("message").put("role", "ROLE_USER").put("messageId", "example-request");
            arguments = message.putArray("parts").addObject().putObject("data")
                    .put("operation", operation.operationId()).putObject("arguments");
        } else {
            arguments = request.put("jsonrpc", "2.0").put("id", 2).put("method", "tools/call")
                    .putObject("params").put("name", operation.operationId()).putObject("arguments");
        }
        sample.forEach((name, value) -> {
            if (value instanceof Long number && number >= -ExampleConversion.SAFE_INTEGER
                    && number <= ExampleConversion.SAFE_INTEGER) {
                arguments.put(name, number);
            } else {
                arguments.put(name, value.toString());
            }
        });
        return (protocol.equals("A2A") ? JSON.writerWithDefaultPrettyPrinter().writeValueAsString(request)
                : JSON.writeValueAsString(request)) + "\n";
    }

    private String instructions(String server, boolean protectedRead) {
        var uri = URI.create(server);
        boolean http = "http".equals(uri.getScheme());
        boolean local = http && ("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()));
        String setup = protectedRead
                ? (uri.isAbsolute() ? "Use the HTTPS API at " + server + ". "
                    : "Set AGENT_UPSTREAM_ORIGIN to an HTTPS origin. The example supplies " + server + " from the OpenAPI. ")
                    + "Set AGENT_UPSTREAM_PEERS to the approved public IPv4 addresses and AGENT_UPSTREAM_API_KEY for this upstream."
                : !uri.isAbsolute()
                ? "Set AGENT_UPSTREAM_ORIGIN to the API's HTTP or HTTPS scheme, host and optional port. "
                    + "The example supplies " + server + " from the OpenAPI. Remote origins require AGENT_UPSTREAM_PEERS with "
                    + "approved public IPv4 addresses. Remote HTTP also requires AGENT_ALLOW_REMOTE_HTTP=true."
                : local
                ? "Start the REST service at " + server + ". For a response without a schema, set "
                    + "AGENT_ALLOW_UNDECLARED_RESPONSE=true to include its local JSON body. The default returns the status."
                : "Set AGENT_UPSTREAM_PEERS to the approved public IPv4 addresses for " + server + ", separated by commas.";
        if (http && !local) {
            setup += " Set AGENT_ALLOW_REMOTE_HTTP=true to allow a plain HTTP connection. Use public data only.";
        }
        if (protectedRead && protocol.equals("A2A")) {
            setup += " Set a separate random AGENT_ACCESS_TOKEN of at least 32 bearer-safe characters. "
                    + "Send it in the Authorization bearer header for discovery and invocation.";
        }
        String requirements = switch (language) {
            case "java" -> "Java 25 and Maven";
            case "python" -> "Python 3.13+ in a virtual environment";
            case "node" -> "Node.js 24+ and npm";
            case "go" -> "Go 1.26+";
            case "dotnet" -> ".NET 10 SDK";
            case "rust" -> "Rust 1.91+ and Cargo. On Linux, install the OpenSSL development headers and pkg-config";
            default -> throw new IllegalStateException();
        };
        String caller = protectedRead ? " -H \"Authorization: Bearer YOUR_AGENT_ACCESS_TOKEN\"" : "";
        String test = protocol.equals("A2A") ? """
                Fetch the Agent Card and send the sample request. Use curl.exe on Windows.

                    curl%s http://127.0.0.1:8080/.well-known/agent-card.json
                    curl%s -H "A2A-Version: 1.0" -H "Content-Type: application/a2a+json" --data-binary "@request.json" http://127.0.0.1:8080/message:send
                """.formatted(caller, caller) : """
                Configure your MCP client to run the last command above in this directory over stdio.
                Initialize the session, list tools and call the tool with the arguments shown in request.json.
                """;
        return "# " + protocol + " example\n\nUse " + requirements + ". Open " + main + " to see the mapping.\n\n"
                + setup + "\n\n" + run.indent(4) + "\n" + test;
    }

    private static void entry(ZipOutputStream zip, String path, String content) throws IOException {
        var entry = new ZipEntry(path);
        entry.setTimeLocal(LocalDateTime.of(2026, 1, 1, 0, 0));
        zip.putNextEntry(entry);
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String resource(String name) throws IOException {
        try (var input = ExampleProject.class.getResourceAsStream(name)) {
            if (input == null) throw new IOException("Missing example project file: " + name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }
}
