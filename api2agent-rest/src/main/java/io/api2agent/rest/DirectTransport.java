package io.api2agent.rest;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import javax.net.ssl.SSLContext;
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
        return OutboundNetwork.fixture(tls).connect(request.server(), request.target(), fixtureHttp, deadline, connectMillis);
    }

    static RestExecutor.Result exchange(Socket socket, Arguments.Request request, Deadline deadline,
                                        ResponseHandler<RestExecutor.Result> handler) throws IOException, Failure {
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
        try {
            return exchange(socket, message, deadline, handler);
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

    static <T> T exchange(Socket socket, BasicClassicHttpRequest message, Deadline deadline, ResponseHandler<T> handler)
            throws IOException, HttpException, Failure {
        socket.setSoTimeout(deadline.millis());
        try (var connection = CONNECTIONS.createConnection(socket)) {
            var response = HTTP_EXECUTOR.execute(message, connection, HttpCoreContext.create());
            return handler.handle(response);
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
    interface ResponseHandler<T> {
        T handle(ClassicHttpResponse response) throws IOException, Failure;
    }
}
