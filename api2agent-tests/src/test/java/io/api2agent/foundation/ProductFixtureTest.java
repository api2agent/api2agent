package io.api2agent.foundation;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ProductFixtureTest {
    @Test
    void returnsTheSameSyntheticProductOnRepeatedReads() throws Exception {
        try (var fixture = new ProductFixture();
             var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                     .connectTimeout(Duration.ofSeconds(5)).build()) {
            var request = HttpRequest.newBuilder(fixture.productUri()).timeout(Duration.ofSeconds(5)).GET().build();
            for (int read = 0; read < 2; read++) {
                var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                assertEquals(200, response.statusCode());
                assertEquals("application/json", response.headers().firstValue("Content-Type").orElseThrow());
                assertEquals("{\"id\":\"p-1\",\"name\":\"Sample product\"}", response.body());
            }
        }
    }
}
