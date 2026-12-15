package io.api2agent.rest;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Inet6Address;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.message.BasicClassicHttpRequest;

public final class OutboundNetwork {
    private static final int TOKEN_LIMIT = 65_536;
    private static final Set<InetAddress> INFRASTRUCTURE = Set.of(
            InetAddress.ofLiteral("100.100.100.200"), InetAddress.ofLiteral("168.63.129.16"),
            InetAddress.ofLiteral("fd00:ec2::254"));
    private final Map<URI, Route> routes;
    private final SSLContext tls;
    private final Resolver resolver;
    private final boolean fixture;
    private final URI fixtureTokenEndpoint;
    private final Semaphore tokenSlots = new Semaphore(20);

    public record Route(URI address, Set<InetAddress> peers) {
        public Route {
            peers = Set.copyOf(peers);
            if (!validBase(address) || peers.isEmpty() || peers.size() > 32
                    || peers.stream().anyMatch(OutboundNetwork::blocked)) {
                throw new IllegalArgumentException("Invalid reviewed outbound route.");
            }
        }
    }

    @FunctionalInterface
    interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    static final class UnreviewedPeers extends Failure {
        UnreviewedPeers() {
            super(RestExecutor.Code.ACCESS_DENIED);
        }
    }

    public OutboundNetwork(Set<Route> routes, SSLContext tls) {
        this(routes, tls, InetAddress::getAllByName);
    }

    OutboundNetwork(Set<Route> routes, SSLContext tls, Resolver resolver) {
        this(routes, tls, resolver, false, null);
    }

    private OutboundNetwork(Set<Route> configured, SSLContext tls, Resolver resolver, boolean fixture,
                            URI fixtureTokenEndpoint) {
        var byAddress = new HashMap<URI, Route>();
        for (var route : configured) {
            if (byAddress.putIfAbsent(route.address(), route) != null) {
                throw new IllegalArgumentException("Duplicate outbound route.");
            }
        }
        routes = Map.copyOf(byAddress);
        this.tls = Objects.requireNonNull(tls);
        this.resolver = resolver;
        this.fixture = fixture;
        this.fixtureTokenEndpoint = fixtureTokenEndpoint;
    }

    static OutboundNetwork fixture(SSLContext tls) {
        return new OutboundNetwork(Set.of(), tls, InetAddress::getAllByName, true, null);
    }

    static OutboundNetwork tokenFixture(SSLContext tls, URI endpoint) {
        if (!validBase(endpoint) || !fixtureHost(endpoint.getHost())) {
            throw new IllegalArgumentException("Invalid isolated token fixture.");
        }
        return new OutboundNetwork(Set.of(), tls, InetAddress::getAllByName, true, endpoint);
    }

    public byte[] postForm(URI endpoint, Map<String, String> headers, byte[] form, Duration timeout) throws IOException {
        if (!approvesTokenEndpoint(endpoint) || form == null || form.length > 8192 || timeout == null
                || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new IOException("Token exchange rejected.");
        }
        headers = Map.copyOf(headers);
        for (var header : headers.entrySet()) {
            if (!header.getKey().equalsIgnoreCase("Authorization") || headers.size() > 1
                    || header.getValue().length() > 4096 || !Arguments.headerValue(header.getValue())) {
                throw new IOException("Token exchange rejected.");
            }
        }
        var request = new BasicClassicHttpRequest("POST",
                endpoint.getRawPath().isEmpty() ? "/" : endpoint.getRawPath());
        request.setHeader("Host", endpoint.getRawAuthority());
        request.setHeader("Connection", "close");
        request.setHeader("Accept", "application/json");
        request.setHeader("Accept-Encoding", "identity");
        request.setHeader("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
        request.setHeader("Content-Length", Integer.toString(form.length));
        headers.forEach(request::setHeader);
        request.setEntity(new ByteArrayEntity(form.clone(), ContentType.APPLICATION_FORM_URLENCODED));
        if (!tokenSlots.tryAcquire()) {
            throw new IOException("Token exchange capacity exceeded.");
        }
        try (var deadline = new Deadline(timeout)) {
            var task = new FutureTask<>(() -> {
                var socket = connect(endpoint, endpoint, false, deadline, 5000);
                return DirectTransport.exchange(socket, request, deadline, OutboundNetwork::readToken);
            });
            try {
                Thread.startVirtualThread(() -> {
                    try {
                        task.run();
                    } finally {
                        tokenSlots.release();
                    }
                });
            } catch (RuntimeException failure) {
                tokenSlots.release();
                throw failure;
            }
            try {
                return task.get(deadline.remaining(), TimeUnit.NANOSECONDS);
            } catch (TimeoutException failure) {
                task.cancel(true);
                throw new SocketTimeoutException("Token exchange timed out.");
            } catch (InterruptedException failure) {
                task.cancel(true);
                Thread.currentThread().interrupt();
                throw new SocketTimeoutException("Token exchange interrupted.");
            } catch (ExecutionException failure) {
                if (failure.getCause() instanceof SocketTimeoutException) {
                    throw new SocketTimeoutException("Token exchange timed out.");
                }
                throw new IOException("Token exchange failed.");
            }
        }
    }

    public boolean approvesTokenEndpoint(URI endpoint) {
        return endpoint != null && (routes.containsKey(endpoint) || endpoint.equals(fixtureTokenEndpoint));
    }

    Socket connect(URI base, URI target, boolean fixtureHttp, Deadline deadline, int connectMillis)
            throws IOException, Failure {
        if (!within(base, target) || fixtureHttp && !fixture) {
            throw new Failure(RestExecutor.Code.ACCESS_DENIED);
        }
        String host = base.getHost();
        var route = routes.get(base);
        if (fixture ? !fixtureHost(host) : route == null) {
            throw new Failure(RestExecutor.Code.ACCESS_DENIED);
        }
        var answers = resolver.resolve(host);
        if (answers.length == 0 || answers.length > 32 || Arrays.stream(answers).anyMatch(address ->
                fixture ? !address.isLoopbackAddress() : blocked(address))) {
            throw new Failure(RestExecutor.Code.ACCESS_DENIED);
        }
        if (!fixture && Arrays.stream(answers).anyMatch(address -> !route.peers().contains(address))) {
            throw new UnreviewedPeers();
        }
        int port = base.getPort() == -1 ? 443 : base.getPort();
        return connectPeer(host, answers[0], port, fixtureHttp, deadline, connectMillis);
    }

    Socket connectPublicSource(URI source, Deadline deadline) throws IOException, Failure {
        String host = source.getHost();
        var answers = resolver.resolve(host);
        if (answers.length == 0 || answers.length > 32 || Arrays.stream(answers).anyMatch(OutboundNetwork::notPublic)) {
            throw new SpecificationSource.NonPublicSourceException();
        }
        boolean http = "http".equalsIgnoreCase(source.getScheme());
        return connectPeer(host, answers[0], http ? 80 : 443, http, deadline, 3000);
    }

    private Socket connectPeer(String host, InetAddress selected, int port, boolean plainHttp,
                               Deadline deadline, int connectMillis) throws IOException, Failure {
        var socket = new Socket(Proxy.NO_PROXY);
        deadline.register(socket);
        socket.connect(new InetSocketAddress(selected, port), Math.min(connectMillis, deadline.millis()));
        if (!selected.equals(socket.getInetAddress()) || port != socket.getPort()) {
            throw new Failure(RestExecutor.Code.ACCESS_DENIED);
        }
        socket.setSoTimeout(deadline.millis());
        if (plainHttp) {
            return socket;
        }
        var secured = (SSLSocket) tls.getSocketFactory().createSocket(socket, host, port, true);
        var parameters = secured.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        secured.setSSLParameters(parameters);
        secured.startHandshake();
        deadline.millis();
        return secured;
    }

    private static byte[] readToken(org.apache.hc.core5.http.ClassicHttpResponse response) throws IOException {
        var entity = response.getEntity();
        var media = response.getHeaders("Content-Type");
        var coding = response.getHeaders("Content-Encoding");
        if (response.getCode() != 200 || entity == null || media.length != 1
                || !media[0].getValue().strip().toLowerCase(Locale.ROOT)
                        .matches("application/json(?:\\s*;\\s*charset\\s*=\\s*(?:utf-8|\"utf-8\"))?")
                || coding.length > 1 || coding.length == 1 && !"identity".equalsIgnoreCase(coding[0].getValue())) {
            throw new IOException("Unexpected token response.");
        }
        byte[] body = entity.getContent().readNBytes(TOKEN_LIMIT + 1);
        if (body.length == 0 || body.length > TOKEN_LIMIT) {
            throw new IOException("Invalid token response size.");
        }
        return body;
    }

    private static boolean within(URI base, URI target) {
        if (!validBase(base) || target == null || !base.getScheme().equals(target.getScheme())
                || !base.getRawAuthority().equals(target.getRawAuthority()) || target.getRawFragment() != null
                || target.getRawPath() == null || !target.equals(target.normalize())) {
            return false;
        }
        String path = target.getRawPath();
        String prefix = base.getRawPath().replaceFirst("/$", "");
        if (path.toLowerCase(Locale.ROOT).matches(".*%(?:2f|5c|25|2e|00).*") || path.contains("//")) {
            return false;
        }
        return path.equals(base.getRawPath()) || path.startsWith(prefix + "/");
    }

    private static boolean validBase(URI address) {
        if (address == null || !"https".equals(address.getScheme()) || address.getHost() == null
                || address.getUserInfo() != null || address.getRawQuery() != null || address.getRawFragment() != null
                || address.getPort() == 0 || address.getPort() > 65535
                || address.getRawPath() == null || !address.getRawPath().matches("(?:/[A-Za-z0-9_-][A-Za-z0-9._~-]*)*/?")) {
            return false;
        }
        String authority = address.getHost() + (address.getPort() < 0 ? "" : ":" + address.getPort());
        return authority.equals(address.getRawAuthority());
    }

    private static boolean fixtureHost(String host) {
        return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
    }

    private static boolean blocked(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isMulticastAddress() || INFRASTRUCTURE.contains(address)) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xff;
            return first == 0 || first >= 224;
        }
        return (bytes[0] & 0xff) == 0x20 && (bytes[1] & 0xff) == 0x02
                || (bytes[0] & 0xff) == 0xfe && (bytes[1] & 0xc0) == 0xc0
                || address instanceof Inet6Address ipv6 && (ipv6.isIPv4CompatibleAddress()
                    || bytes[10] == (byte) 0xff && bytes[11] == (byte) 0xff
                    && Arrays.equals(bytes, 0, 10, new byte[10], 0, 10));
    }

    private static boolean notPublic(InetAddress address) {
        if (blocked(address) || address.isSiteLocalAddress()) return true;
        byte[] bytes = address.getAddress();
        int first = bytes[0] & 255;
        int second = bytes[1] & 255;
        int third = bytes[2] & 255;
        if (bytes.length == 4) {
            return first == 100 && second >= 64 && second <= 127
                    || first == 192 && (second == 0 && (third == 0 || third == 2) || second == 88 && third == 99)
                    || first == 198 && (second == 18 || second == 19 || second == 51 && third == 100)
                    || first == 203 && second == 0 && third == 113;
        }
        // Only global unicast, excluding protocol assignments and documentation space.
        return (first & 0xe0) != 0x20 || first == 0x20 && second == 0x01 && (third < 2
                || third == 0x0d && (bytes[3] & 255) == 0xb8) || first == 0x3f && (second & 0xf0) == 0xf0;
    }
}
