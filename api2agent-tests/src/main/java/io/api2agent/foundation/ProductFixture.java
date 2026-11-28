package io.api2agent.foundation;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;

public final class ProductFixture implements AutoCloseable {
    private static final String PATH = "/products/p-1";
    private static final byte[] PRODUCT = "{\"id\":\"p-1\",\"name\":\"Sample product\"}".getBytes(StandardCharsets.UTF_8);
    private final HttpServer server;

    public ProductFixture() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(PATH, ProductFixture::respond);
        server.start();
    }

    public URI productUri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + PATH);
    }

    private static void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!PATH.equals(exchange.getRequestURI().getRawPath())) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "GET");
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, PRODUCT.length);
            exchange.getResponseBody().write(PRODUCT);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
