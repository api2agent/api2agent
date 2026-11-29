package io.api2agent.a2a;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import com.google.protobuf.util.JsonFormat;
import java.io.IOException;
import java.net.URI;
import java.util.Set;
import org.a2aproject.sdk.grpc.AgentCapabilities;
import org.a2aproject.sdk.grpc.AgentCard;
import org.a2aproject.sdk.grpc.AgentExtension;
import org.a2aproject.sdk.grpc.AgentInterface;
import org.a2aproject.sdk.grpc.AgentSkill;
import org.a2aproject.sdk.grpc.HTTPAuthSecurityScheme;
import org.a2aproject.sdk.grpc.SecurityRequirement;
import org.a2aproject.sdk.grpc.SecurityScheme;
import org.a2aproject.sdk.grpc.StringList;

final class A2aCard {
    private A2aCard() {}

    static String create(URI resource) throws IOException {
        var params = Struct.newBuilder().putFields("catalogUrl",
                Value.newBuilder().setStringValue(resource.resolve(A2aEndpoint.CATALOG_PATH).toASCIIString()).build());
        var extension = AgentExtension.newBuilder().setUri(A2aEndpoint.EXTENSION).setRequired(true)
                .setDescription("Structured operation discovery and invocation.").setParams(params);
        var auth = HTTPAuthSecurityScheme.newBuilder().setScheme("Bearer").setBearerFormat("JWT");
        var card = AgentCard.newBuilder().setName("Reviewed API reads")
                .setDescription("Access reviewed read operations through structured messages.")
                .setVersion("1.0.0")
                .addSupportedInterfaces(AgentInterface.newBuilder().setUrl(resource.toASCIIString())
                        .setProtocolBinding("JSONRPC").setProtocolVersion("1.0"))
                .setCapabilities(AgentCapabilities.newBuilder().addExtensions(extension))
                .putSecuritySchemes("caller", SecurityScheme.newBuilder().setHttpAuthSecurityScheme(auth).build())
                .addSecurityRequirements(SecurityRequirement.newBuilder().putSchemes("caller", StringList.getDefaultInstance()))
                .addDefaultInputModes(A2aEndpoint.MEDIA).addDefaultOutputModes(A2aEndpoint.MEDIA)
                .addSkills(AgentSkill.newBuilder().setId("invoke-reviewed-read").setName("Invoke a reviewed read")
                        .setDescription("Run a read from the caller's authorized operation catalog.").addTags("structured-read"));
        return JsonFormat.printer().includingDefaultValueFields(Set.of(StringList.getDescriptor().findFieldByName("list")))
                .omittingInsignificantWhitespace().print(card);
    }
}
