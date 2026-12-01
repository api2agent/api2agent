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

    static String create(URI resource, String extensionUri) throws IOException {
        boolean sandbox = A2aEndpoint.STUDIO_POST_EXTENSION.equals(extensionUri);
        var params = Struct.newBuilder().putFields("catalogUrl",
                Value.newBuilder().setStringValue(resource.resolve(A2aEndpoint.CATALOG_PATH).toASCIIString()).build());
        var extension = AgentExtension.newBuilder().setUri(extensionUri).setRequired(true)
                .setDescription("Structured operation discovery and invocation.").setParams(params);
        var auth = HTTPAuthSecurityScheme.newBuilder().setScheme("Bearer").setBearerFormat("JWT");
        var card = AgentCard.newBuilder().setName(sandbox ? "Sandbox POST verification" : "Reviewed API reads")
                .setDescription(sandbox ? "Verify one reviewed POST in a sandbox." : "Access reviewed read operations through structured messages.")
                .setVersion("1.0.0")
                .addSupportedInterfaces(AgentInterface.newBuilder().setUrl(resource.toASCIIString())
                        .setProtocolBinding("JSONRPC").setProtocolVersion("1.0"))
                .setCapabilities(AgentCapabilities.newBuilder().addExtensions(extension))
                .putSecuritySchemes("caller", SecurityScheme.newBuilder().setHttpAuthSecurityScheme(auth).build())
                .addSecurityRequirements(SecurityRequirement.newBuilder().putSchemes("caller", StringList.getDefaultInstance()))
                .addDefaultInputModes(A2aEndpoint.MEDIA).addDefaultOutputModes(A2aEndpoint.MEDIA)
                .addSkills(AgentSkill.newBuilder().setId(sandbox ? "verify-sandbox-post" : "invoke-reviewed-read")
                        .setName(sandbox ? "Verify a sandbox POST" : "Invoke a reviewed read")
                        .setDescription(sandbox ? "Run the single confirmed sandbox POST."
                                : "Run a read from the caller's authorized operation catalog.")
                        .addTags(sandbox ? "sandbox-post" : "structured-read"));
        return JsonFormat.printer().includingDefaultValueFields(Set.of(StringList.getDescriptor().findFieldByName("list")))
                .omittingInsignificantWhitespace().print(card);
    }
}
