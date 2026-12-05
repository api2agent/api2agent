package io.api2agent.cli;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.rest.OutboundNetwork;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.URI;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static io.api2agent.cli.PackageJson.*;

final class QuickAgent {
    private QuickAgent() {}

    static void run(InputStream input, String peers, PrintStream output, boolean json) throws Exception {
        var plan = input.readNBytes(MAX_DOCUMENT + 1);
        if (plan.length == 0 || plan.length > MAX_DOCUMENT) throw invalidPlan();
        new LocalAgent().run(activate(object(plan), peers), output, json);
    }

    static ObjectNode activate(ObjectNode plan, String peers) throws IOException {
        var document = plan.deepCopy();
        var review = DeploymentPackage.review(document);
        if (review.selections().isEmpty() || review.selections().size() > 24) throw invalidPlan();
        var first = review.selections().elements().next();
        var server = text(first, "serverUrl");
        var protocols = strings(first, "protocols", 1);
        if (protocols.size() != 1 || !Set.of("A2A", "MCP").contains(protocols.getFirst())
                || review.artifact().path("operations").valueStream().anyMatch(operation ->
                !Set.of("GET", "HEAD").contains(operation.path("method").asText()))) {
            throw invalidPlan();
        }
        var literals = approvedPeers(server, peers);
        for (var settings : review.selections()) {
            if (flag(settings, "liveAllowed") || !flag(settings, "confirmedNoAuthentication")
                    || !strings(settings, "credentials", 16).isEmpty() || !strings(settings, "peers", 32).isEmpty()
                    || !server.equals(text(settings, "serverUrl")) || !protocols.equals(strings(settings, "protocols", 1))) {
                throw invalidPlan();
            }
            var selection = object(settings);
            selection.put("liveAllowed", true);
            selection.set("peers", JSON.valueToTree(literals));
        }
        return document.put("digest", sha256(bytes(document)));
    }

    private static java.util.List<String> approvedPeers(String server, String supplied) {
        try {
            if (supplied == null || supplied.length() > 1536) throw new IllegalArgumentException();
            var literals = Arrays.stream(supplied.split(",", -1)).map(String::strip).toList();
            if (literals.size() > 32 || literals.stream().anyMatch(peer -> peer.isEmpty() || peer.contains("%"))) {
                throw new IllegalArgumentException();
            }
            var addresses = literals.stream().map(InetAddress::ofLiteral).collect(Collectors.toUnmodifiableSet());
            if (literals.size() != addresses.size()) throw new IllegalArgumentException();
            return new OutboundNetwork.Route(URI.create(server), addresses).peers().stream()
                    .map(InetAddress::getHostAddress).sorted().toList();
        } catch (IllegalArgumentException invalid) {
            throw new CliProblem("QUICK_PEERS_REQUIRED", "Pass the approved destination IPs as a comma-separated list.");
        }
    }

    private static CliProblem invalidPlan() {
        return new CliProblem("QUICK_REVIEW_REQUIRED", "Download a fresh quick conversion for one protocol and one anonymous HTTPS destination.");
    }
}
