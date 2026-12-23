package io.api2agent.cli;

import io.api2agent.studio.StudioServer;
import io.api2agent.studio.StudioLocalAgent;
import java.io.IOException;
import java.io.PrintStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.logging.ConsoleHandler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

public final class Cli {
    private static final String USAGE = """
            API2Agent
              convert FILE [--protocol a2a|mcp] [--language python|java|node|go|dotnet|rust]
                           [--operation ID] [--output FILE.zip] [--list] [--json]
              serve a2a|mcp FILE [--operation ID] [--check | --peers IP[,IP...]] [--json]

            Conversion defaults to all eligible operations in one Python A2A ZIP. Use --operation ID for one.
            Serving defaults to mock. Live serving requires --operation and --peers.
            Examples:
              api2agent convert examples/health.yaml
              api2agent serve a2a examples/health.yaml --check

            Studio and deployment:
              studio [--json]
              demo [--check] [--json]
              local --review FILE [--ui | --json]
              quick --peers IP[,IP...] [--json]
              local-call --connection FILE --operation ID [--arguments FILE]
              init --review FILE --output FILE [--json]
              export --review FILE --deployment FILE --output DIRECTORY [--json]
              doctor [--package DIRECTORY --secrets DIRECTORY] [--json]
              serve --package DIRECTORY --secrets DIRECTORY [--bind ADDRESS] [--port PORT] [--json]
            """;

    private Cli() {}

    public static void main(String[] arguments) {
        if (arguments.length > 0 && "serve".equals(arguments[0]) && Arrays.asList(arguments).contains("--check")
                && System.getProperty("java.util.logging.config.file") == null
                && System.getProperty("java.util.logging.config.class") == null) {
            for (var handler : Logger.getLogger("").getHandlers()) {
                if (handler instanceof ConsoleHandler) {
                    handler.setLevel(Level.WARNING);
                    var previous = handler.getFilter();
                    handler.setFilter(record -> !sessionStartupTiming(record)
                            && (previous == null || previous.isLoggable(record)));
                }
            }
        }
        int exit = run(arguments, System.out, System.err);
        if (exit != 0) {
            System.exit(exit);
        }
    }

    static boolean sessionStartupTiming(LogRecord record) {
        return record.getLevel() == Level.WARNING && record.getThrown() == null
                && "org.apache.catalina.util.SessionIdGeneratorBase".equals(record.getSourceClassName())
                && "createSecureRandom".equals(record.getSourceMethodName());
    }

    static int run(String[] arguments, PrintStream output, PrintStream errors) {
        if (arguments.length == 0 || arguments.length == 1 && Set.of("--help", "help").contains(arguments[0])
                || arguments.length == 2 && Set.of("convert", "serve").contains(arguments[0]) && "--help".equals(arguments[1])) {
            output.print(USAGE);
            return 0;
        }
        boolean json = Arrays.asList(arguments).contains("--json");
        try {
            return execute(arguments, output, json);
        } catch (CliProblem failure) {
            boolean usage = "INVALID_USAGE".equals(failure.code());
            diagnostic(json ? output : errors, json, false, failure.code(), failure.getMessage());
            return usage ? 2 : 1;
        } catch (DeploymentRuntime.CredentialsUnavailable failure) {
            diagnostic(json ? output : errors, json, false, "CREDENTIALS_UNAVAILABLE",
                    "Mount each required credential as a readable file inside the configured secret directory.");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            diagnostic(json ? output : errors, json, false, "INTERRUPTED", "The operation was interrupted.");
        } catch (Exception failure) {
            diagnostic(json ? output : errors, json, false, "COMMAND_FAILED", "Check the local files and deployment settings.");
        }
        return 1;
    }

    private static int execute(String[] arguments, PrintStream output, boolean json) throws Exception {
        switch (arguments[0]) {
            case "convert" -> {
                if (arguments.length < 2 || arguments[1].startsWith("--")) throw usage();
                var options = options(Arrays.copyOfRange(arguments, 1, arguments.length),
                        Set.of("protocol", "language", "operation", "output"), Set.of("list", "json"));
                OpenApiCommand.convert(arguments[1], options, output, json);
            }
            case "studio" -> {
                options(arguments, Set.of(), Set.of("json"));
                var configuredImage = System.getProperty("api2agent.studio.runtimeImage");
                var runtimeImage = configuredImage == null ? null : PackageJson.image(
                        PackageJson.JSON.createObjectNode().put("runtimeImage", configuredImage));
                StudioServer.openStudio(DeploymentPackage::archiveForStudio, new LocalAgent(), runtimeImage);
            }
            case "demo" -> {
                var options = options(arguments, Set.of(), Set.of("check", "json"));
                if (options.containsKey("check")) {
                    StudioServer.verifyDemo();
                    diagnostic(output, json, true, "DEMO_VERIFIED", "The local MCP and A2A fixtures passed.");
                } else {
                    StudioServer.openDemo();
                }
            }
            case "local" -> {
                var options = options(arguments, Set.of("review"), Set.of("ui", "json"));
                var local = new LocalAgent();
                if (options.containsKey("ui")) {
                    if (json) throw usage();
                    local.runWindow(path(options, "review"));
                } else {
                    local.run(path(options, "review"), output, json);
                }
            }
            case "quick" -> {
                var options = options(arguments, Set.of("peers"), Set.of("json"));
                if (!options.containsKey("peers")) throw usage();
                QuickAgent.run(System.in, options.get("peers"), output, json);
            }
            case "local-call" -> {
                var options = options(arguments, Set.of("connection", "operation", "arguments"), Set.of());
                if (!options.containsKey("operation")) throw usage();
                var connection = PackageJson.object(PackageJson.readFile(path(options, "connection")));
                var input = options.containsKey("arguments")
                        ? PackageJson.object(PackageJson.readFile(path(options, "arguments"))) : PackageJson.JSON.createObjectNode();
                output.println(StudioLocalAgent.callA2a(connection, options.get("operation"), input));
            }
            case "init" -> {
                var options = options(arguments, Set.of("review", "output"), Set.of("json"));
                DeploymentPackage.initialize(path(options, "review"), path(options, "output"));
                diagnostic(output, json, true, "TEMPLATE_WRITTEN", "Complete the operator configuration before exporting.");
            }
            case "export" -> {
                var options = options(arguments, Set.of("review", "deployment", "output"), Set.of("json"));
                DeploymentPackage.export(path(options, "review"), path(options, "deployment"), path(options, "output"));
                diagnostic(output, json, true, "PACKAGE_EXPORTED", "The reviewed deployment package was written.");
            }
            case "doctor" -> {
                var options = options(arguments, Set.of("package", "secrets"), Set.of("json"));
                if (!options.containsKey("package") && !options.containsKey("secrets")) {
                    diagnostic(output, json, true, "CLI_READY", "The CLI is available. Use --package and --secrets to check a deployment.");
                } else {
                    prepare(path(options, "package"), path(options, "secrets"));
                    diagnostic(output, json, true, "PACKAGE_READY", "The package and required secret mounts passed startup checks.");
                }
            }
            case "serve" -> {
                if (arguments.length >= 3 && !arguments[1].startsWith("--") && !arguments[2].startsWith("--")) {
                    var options = options(Arrays.copyOfRange(arguments, 2, arguments.length),
                            Set.of("operation", "peers"), Set.of("check", "json"));
                    OpenApiCommand.serve(arguments[1], arguments[2], options, output, json);
                    return 0;
                }
                var options = options(arguments, Set.of("package", "secrets", "bind", "port"), Set.of("json"));
                int port = port(options);
                String bind = options.getOrDefault("bind", "127.0.0.1");
                if (!Set.of("127.0.0.1", "0.0.0.0").contains(bind)) {
                    throw usage();
                }
                serve(prepare(path(options, "package"), path(options, "secrets")), bind, port, output, json);
            }
            case "health" -> {
                var options = options(arguments, Set.of("port"), Set.of("json"));
                if (!healthy(port(options))) {
                    throw new CliProblem("NOT_READY", "The local production listener is not ready.");
                }
                diagnostic(output, json, true, "HEALTHY", "The local production listener is ready.");
            }
            default -> throw usage();
        }
        return 0;
    }

    private static DeploymentRuntime prepare(Path directory, Path secrets) throws Exception {
        var packaged = DeploymentPackage.load(directory);
        try {
            return DeploymentRuntime.prepare(packaged.config(), packaged.policy(), packaged.artifact(), secrets);
        } catch (DeploymentRuntime.CredentialsUnavailable failure) {
            throw failure;
        } catch (Exception failure) {
            throw PackageJson.invalid();
        }
    }

    private static void serve(DeploymentRuntime runtime, String bind, int port, PrintStream output, boolean json)
            throws Exception {
        var listener = runtime.start(bind, port);
        var stopping = new CountDownLatch(1);
        var shutdown = new Thread(() -> {
            try {
                listener.close();
            } catch (Exception failure) {
                System.getLogger("io.api2agent.cli").log(System.Logger.Level.WARNING, "Runtime shutdown could not finish.");
            } finally {
                stopping.countDown();
            }
        }, "api2agent-shutdown");
        Runtime.getRuntime().addShutdownHook(shutdown);
        try {
            diagnostic(output, json, true, "RUNTIME_READY", "The production listener is ready on port " + listener.port() + ".");
            stopping.await();
        } finally {
            if (!shutdown.isAlive()) {
                try {
                    if (Runtime.getRuntime().removeShutdownHook(shutdown)) {
                        listener.close();
                    }
                } catch (IllegalStateException stoppingJvm) {
                    stopping.countDown();
                }
            }
        }
    }

    private static boolean healthy(int port) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + "/healthz").toURL()
                    .openConnection(Proxy.NO_PROXY);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(1_500);
            connection.setReadTimeout(1_500);
            return connection.getResponseCode() == 200;
        } catch (IOException unavailable) {
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static int port(Map<String, String> options) {
        var value = options.getOrDefault("port", "8080");
        if (!value.matches("[1-9][0-9]{0,4}") || Integer.parseInt(value) > 65_535) {
            throw usage();
        }
        return Integer.parseInt(value);
    }

    private static Map<String, String> options(String[] arguments, Set<String> values, Set<String> flags) {
        var options = new HashMap<String, String>();
        for (int position = 1; position < arguments.length; position++) {
            var argument = arguments[position];
            if (!argument.startsWith("--")) {
                throw usage();
            }
            var key = argument.substring(2);
            String value;
            if (flags.contains(key)) {
                value = "true";
            } else if (values.contains(key) && position + 1 < arguments.length && !arguments[position + 1].startsWith("--")) {
                value = arguments[++position];
            } else {
                throw usage();
            }
            if (value.isBlank() || options.putIfAbsent(key, value) != null) {
                throw usage();
            }
        }
        return options;
    }

    private static Path path(Map<String, String> options, String key) {
        if (!options.containsKey(key)) {
            throw usage();
        }
        return Path.of(options.get(key));
    }

    static void diagnostic(PrintStream console, boolean json, boolean ok, String code, String message) {
        if (json) {
            console.println(PackageJson.JSON.createObjectNode().put("ok", ok).put("code", code).put("message", message));
        } else {
            console.println(code + " " + message);
        }
    }

    static CliProblem usage() {
        return new CliProblem("INVALID_USAGE", "Use --help for the supported commands and options.");
    }
}
