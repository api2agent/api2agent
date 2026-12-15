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
                files.put(JAVA + "RequestArguments.java", "/native-java/RequestArguments.java.template");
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
                files.put("support.go", root + "shared/support.go");
                files.put("request.go", root + "shared/request.go");
                if (agent) files.put("transport.go", directory + "transport.go");
                files.put("go.mod", directory + "go.mod");
                files.put("go.sum", directory + "go.sum");
            }
            case "dotnet" -> {
                main = "Program.cs";
                run = agent ? "dotnet run --project Agent.csproj"
                        : "dotnet build Agent.csproj -c Release\ndotnet bin/Release/net10.0/Agent.dll";
                files.put(main, directory + main);
                files.put("Support.cs", root + "shared/Support.cs");
                files.put("Request.cs", root + "shared/Request.cs");
                if (agent) {
                    files.put("A2ATransport.cs", directory + "A2ATransport.cs");
                } else {
                    files.put("BoundedStdioInput.cs", directory + "BoundedStdioInput.cs");
                }
                files.put("Agent.csproj", directory + "Agent.csproj");
            }
            case "rust" -> {
                main = "src/main.rs";
                run = "cargo run";
                files.put(main, directory + main);
                if (agent) files.put("src/support.rs", directory + "src/support.rs");
                files.put("src/request.rs", root + "a2a/src/request.rs");
                files.put("src/upstream.rs", root + "shared/upstream.rs");
                files.put("Cargo.toml", directory + "Cargo.toml");
            }
            default -> throw new IllegalArgumentException("Unknown language.");
        }
        return new ExampleProject(language, protocol, main, run, files);
    }

    void attach(ObjectNode result, Map<String, String> values, Operation operation, String server,
                Map<String, Object> sample, ExampleRequest requestProfile) throws IOException {
        if (server.startsWith("/")) {
            result.put("originAtRuntime", true);
        } else {
            result.put("server", server);
        }
        result.put("file", main).put("operation", operation.operationId()).put("run", run);
        if (!requestProfile.keyHeader().isEmpty()) result.put("requiresApiKey", true);
        if (requestProfile.rules().path("sensitive").asBoolean()) result.put("sensitiveOperation", true);
        if (requestProfile.rules().path("callerProtected").asBoolean()) result.put("requiresSetup", true);
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            write(zip, "", result, values, operation, server, sample, requestProfile);
        }
        result.put("project", Base64.getEncoder().encodeToString(bytes.toByteArray()));
    }

    void write(ZipOutputStream zip, String directory, ObjectNode preview, Map<String, String> values, Operation operation,
               String server, Map<String, Object> sample, ExampleRequest requestProfile) throws IOException {
        for (var file : files.entrySet()) {
            String template = resource(file.getValue());
            String rendered = SLOT.matcher(template).replaceAll(match -> {
                String value = values.get(match.group(1));
                if (language.equals("dotnet")) {
                    value = value.replace("\u0085", "\\u0085").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
                }
                return Matcher.quoteReplacement(value);
            });
            if (preview != null && file.getKey().equals(main)) preview.put("code", rendered);
            entry(zip, directory + file.getKey(), rendered);
        }
        var environment = environment(server, requestProfile);
        if (!environment.isEmpty()) {
            var output = new StringBuilder();
            environment.forEach((name, value) -> output.append(name).append('=').append(value).append('\n'));
            entry(zip, directory + ".env.example", output.toString());
        }
        entry(zip, directory + "request.json", request(operation, sample));
        entry(zip, directory + "README.md", instructions(server, requestProfile, !environment.isEmpty()));
    }

    Map<String, String> environment(String server, ExampleRequest request) {
        var uri = URI.create(server);
        boolean loopback = "http".equals(uri.getScheme())
                && ("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()));
        var variables = new java.util.TreeMap<String, String>();
        if (!uri.isAbsolute()) variables.put("AGENT_UPSTREAM_ORIGIN", "REPLACE_ME");
        if (!loopback) variables.put("AGENT_UPSTREAM_PEERS", "REPLACE_ME");
        if ("A2A".equals(protocol) && request.rules().path("callerProtected").asBoolean()) {
            variables.put("AGENT_ACCESS_TOKEN", "REPLACE_ME");
        }
        if (request.rules().path("sensitive").asBoolean()) variables.put("AGENT_ALLOW_SENSITIVE_OPERATIONS", "false");
        request.settings().forEach(setting -> variables.put(setting, "REPLACE_ME"));
        return variables;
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
            } else if (value instanceof com.fasterxml.jackson.databind.JsonNode structured) {
                arguments.set(name, structured);
            } else {
                arguments.put(name, value.toString());
            }
        });
        return (protocol.equals("A2A") ? JSON.writerWithDefaultPrettyPrinter().writeValueAsString(request)
                : JSON.writeValueAsString(request)) + "\n";
    }

    private String instructions(String server, ExampleRequest requestProfile, boolean hasEnvironment) {
        var uri = URI.create(server);
        boolean http = "http".equals(uri.getScheme());
        boolean local = http && ("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()));
        boolean protectedCaller = requestProfile.rules().path("callerProtected").asBoolean() && protocol.equals("A2A");
        boolean tls = requestProfile.rules().path("requiresHttps").asBoolean();
        boolean sensitive = requestProfile.rules().path("sensitive").asBoolean();
        String setup = !uri.isAbsolute()
                ? "Set AGENT_UPSTREAM_ORIGIN to the API's " + (tls || sensitive ? "HTTPS" : "HTTP or HTTPS")
                    + " origin for a remote API. The example supplies " + server + " from the OpenAPI."
                : "Start with the configured API at " + server + ".";
        if (hasEnvironment) {
            setup += "\n\nUse `.env.example` as the configuration template. Replace each applicable `REPLACE_ME` "
                    + "value and pass the resulting environment variables to the process before starting it. "
                    + "On PowerShell use `$env:VARIABLE = 'your-value'`. Keep real credentials out of version control.\n\n";
        }
        if (!local) {
            setup += " Remote origins require AGENT_UPSTREAM_PEERS with approved public IPv4 addresses.";
        }
        if (!local && !tls && !sensitive && (!uri.isAbsolute() || http)) {
            setup += " Remote HTTP requires AGENT_ALLOW_REMOTE_HTTP=true. Use public data only.";
        }
        if (local && !sensitive) {
            setup += " For responses without a schema, the default is to return only the status. "
                    + "Set AGENT_ALLOW_UNDECLARED_RESPONSE=true to include the loopback JSON body.";
        }
        if (sensitive) {
            setup += " Use a test API and set AGENT_ALLOW_SENSITIVE_OPERATIONS=true to enable this operation.";
        }
        if (!requestProfile.settings().isEmpty()) {
            setup += " Supply real values through local environment settings. The example rejects REPLACE_ME. "
                    + "Use only the settings applicable to your request. Required credentials must be configured.";
            for (String setting : new java.util.TreeSet<>(requestProfile.settings())) {
                setup += "\n\n    " + setting + "=REPLACE_ME";
            }
        }
        if (!requestProfile.scopes().isEmpty()) {
            setup += "\n\nObtain the upstream OAuth access token with these scopes: "
                    + String.join(", ", requestProfile.scopes()) + ".";
        }
        if (protectedCaller) {
            setup += "\n\nSet a separate random AGENT_ACCESS_TOKEN of at least 32 bearer-safe characters. "
                    + "Send it in the Authorization bearer header for local discovery and invocation.";
        }
        if (requestProfile.session()) {
            setup += " Session operations return the upstream status only. The example does not persist cookies or tokens.";
        }
        if ("application/octet-stream".equals(requestProfile.rules().path("body").path("mediaType").asText())) {
            setup += " Replace the sample body with the file bytes encoded as base64.";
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
        String caller = protectedCaller ? " -H \"Authorization: Bearer YOUR_AGENT_ACCESS_TOKEN\"" : "";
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

    static void entry(ZipOutputStream zip, String path, String content) throws IOException {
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
