package io.api2agent.rest;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.Arrays;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.config.Http1Config;
import org.apache.hc.core5.http.impl.io.DefaultBHttpClientConnectionFactory;
import org.apache.hc.core5.http.impl.io.HttpRequestExecutor;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.message.BasicClassicHttpRequest;
import org.apache.hc.core5.http.protocol.HttpCoreContext;

final class DirectTransport {
    private static final Http1Config HTTP = Http1Config.custom().setMaxHeaderCount(64)
            .setMaxLineLength(8192).setMaxEmptyLineCount(4).build();
    private static final DefaultBHttpClientConnectionFactory CONNECTIONS =
            DefaultBHttpClientConnectionFactory.builder().http1Config(HTTP).build();
    private static final HttpRequestExecutor HTTP_EXECUTOR = HttpRequestExecutor.builder().build();

    static Socket connect(Arguments.Request request, boolean fixtureHttp, SSLContext tls,
                          Deadline deadline, int connectMillis) throws IOException, Failure {
        URI server = request.server();
        URI target = request.target();
        String base = server.getRawPath().replaceFirst("/$", "");
        if (!"https".equals(server.getScheme()) || server.getHost() == null || server.getUserInfo() != null
                || server.getRawQuery() != null || server.getRawFragment() != null
                || !base.matches("(?:/[A-Za-z0-9_-][A-Za-z0-9._~-]*)*")
                || !target.getRawPath().startsWith(base + "/")
                || !server.getRawAuthority().equals(target.getRawAuthority())) {
            throw new Failure(RestExecutor.Code.ACCESS_DENIED);
        }

        String host = server.getHost();
        if (!host.equalsIgnoreCase("localhost") && !host.equals("127.0.0.1") && !host.equals("[::1]")) {
            throw new Failure(RestExecutor.Code.ACCESS_DENIED);
        }
        InetAddress[] peers = InetAddress.getAllByName(host);
        if (peers.length == 0 || Arrays.stream(peers).anyMatch(address -> !address.isLoopbackAddress())) {
            throw new Failure(RestExecutor.Code.ACCESS_DENIED);
        }
        int port = server.getPort() == -1 ? 443 : server.getPort();
        if (port < 1 || port > 65535) {
            throw new Failure(RestExecutor.Code.ACCESS_DENIED);
        }
        var socket = new Socket(Proxy.NO_PROXY);
        deadline.register(socket);
        socket.connect(new InetSocketAddress(peers[0], port), Math.min(connectMillis, deadline.millis()));
        if (!peers[0].equals(socket.getInetAddress()) || port != socket.getPort()) {
            throw new Failure(RestExecutor.Code.ACCESS_DENIED);
        }
        socket.setSoTimeout(deadline.millis());
        if (fixtureHttp) {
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

    static RestExecutor.Result exchange(Socket socket, Arguments.Request request, Deadline deadline,
                                        ResponseHandler handler) throws IOException, Failure {
        URI target = request.target();
        var message = new BasicClassicHttpRequest(request.method(), target.getRawPath()
                + (target.getRawQuery() == null ? "" : "?" + target.getRawQuery()));
        message.setHeader("Host", target.getRawAuthority());
        message.setHeader("Connection", "close");
        message.setHeader("Accept", "application/json");
        message.setHeader("Accept-Encoding", "gzip, identity");
        request.headers().forEach(message::setHeader);
        if (!request.cookies().isEmpty()) {
            message.setHeader("Cookie", String.join("; ", request.cookies()));
        }
        if (request.body() != null) {
            message.setEntity(new ByteArrayEntity(request.body(), ContentType.APPLICATION_JSON));
            message.setHeader("Content-Type", "application/json");
            message.setHeader("Content-Length", Integer.toString(request.body().length));
        }
        socket.setSoTimeout(deadline.millis());
        try (var connection = CONNECTIONS.createConnection(socket)) {
            var response = HTTP_EXECUTOR.execute(message, connection, HttpCoreContext.create());
            return handler.handle(response);
        } catch (HttpException failure) {
            return failure(request.method(), false);
        } catch (SocketTimeoutException timeout) {
            return failure(request.method(), true);
        } catch (IOException failure) {
            if (!isRead(request.method())) {
                return failure(request.method(), false);
            }
            throw failure;
        }
    }

    static boolean isRead(String method) {
        return "GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method);
    }

    private static RestExecutor.Result failure(String method, boolean timeout) {
        var code = isRead(method) ? timeout ? RestExecutor.Code.UPSTREAM_TIMEOUT : RestExecutor.Code.UPSTREAM_UNAVAILABLE
                : RestExecutor.Code.OUTCOME_UNKNOWN;
        return RestExecutor.Result.failure(code, null);
    }

    @FunctionalInterface
    interface ResponseHandler {
        RestExecutor.Result handle(ClassicHttpResponse response) throws IOException, Failure;
    }
}
