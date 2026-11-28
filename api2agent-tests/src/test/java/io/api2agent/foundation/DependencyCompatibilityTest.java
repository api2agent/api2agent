package io.api2agent.foundation;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.swagger.v3.parser.OpenAPIV3Parser;
import java.time.Duration;
import org.a2aproject.sdk.client.transport.jsonrpc.JSONRPCTransportConfigBuilder;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import static org.junit.jupiter.api.Assertions.*;

class DependencyCompatibilityTest {
    @Test
    void startsANonWebSpringContextWithASecurityAuthority() {
        try (var context = new SpringApplicationBuilder(DependencyCompatibilityTest.class)
                .web(WebApplicationType.NONE).bannerMode(Banner.Mode.OFF).logStartupInfo(false)
                .initializers(application -> application.getBeanFactory().registerSingleton(
                        "productReader", new SimpleGrantedAuthority("product:read")))
                .run()) {
            assertEquals("product:read", context.getBean(SimpleGrantedAuthority.class).getAuthority());
        }
    }

    @Test
    void constructsTheSelectedProtocolBindings() {
        String origin = "http://127.0.0.1";
        var mcp = HttpClientStreamableHttpTransport.builder(origin).build();
        try {
            assertTrue(mcp.protocolVersions().contains("2025-11-25"), mcp.protocolVersions()::toString);
        } finally {
            mcp.closeGracefully().block(Duration.ofSeconds(5));
        }
        var binding = new AgentInterface(TransportProtocol.JSONRPC.asString(), origin);
        assertEquals("1.0", binding.protocolVersion());
        assertFalse(new JSONRPCTransportConfigBuilder().followRedirects(false).build().isFollowRedirects());
    }

    @Test
    void parsesLocalOpenApiDocuments() {
        for (String revision : new String[]{"3.0.3", "3.1.0"}) {
            String document = """
                    {"openapi":"%s","info":{"title":"Products","version":"1"},"paths":{}}
                    """.formatted(revision);
            var result = new OpenAPIV3Parser().readContents(document, null, null);
            assertTrue(result.getMessages().isEmpty(), result.getMessages()::toString);
            assertEquals(revision, result.getOpenAPI().getOpenapi());
        }
    }

    @Test
    void validatesDraft202012PrefixItems() {
        var registry = SchemaRegistry.withDialect(Dialects.getDraft202012());
        var schema = registry.getSchema("""
                {"type":"array","prefixItems":[{"type":"integer"}],"items":false}
                """, InputFormat.JSON);
        assertTrue(schema.validate("[1]", InputFormat.JSON).isEmpty());
        assertFalse(schema.validate("[1,2]", InputFormat.JSON).isEmpty());
        assertFalse(schema.validate("[\"one\"]", InputFormat.JSON).isEmpty());
    }
}
