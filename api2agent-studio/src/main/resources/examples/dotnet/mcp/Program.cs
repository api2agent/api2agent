using ModelContextProtocol.Protocol;
using ModelContextProtocol.Server;
using System.Text.Json;

var tool = new Tool
{
    Name = @@ID@@,
    Description = @@SUMMARY@@,
    InputSchema = JsonElement.Parse(@@SCHEMA_TEXT@@)
};
var upstream = Support.ResolveOrigin(@@SERVER@@);
var headers = Support.UpstreamHeaders(upstream, @@KEY_HEADER@@);
using var client = Support.CreateClient(upstream);
var method = new HttpMethod(@@METHOD@@);
var options = new McpServerOptions
{
    ServerInfo = new Implementation { Name = @@TITLE@@, Version = @@VERSION@@ },
    Capabilities = new ServerCapabilities { Tools = new ToolsCapability() }
};
options.Handlers.ListToolsHandler = (_, _) => ValueTask.FromResult(new ListToolsResult { Tools = [tool] });
options.Handlers.CallToolHandler = async (context, cancellation) =>
{
    if (context.Params?.Name != tool.Name) return Failure("Unknown tool.");
    var arguments = JsonSerializer.SerializeToElement(context.Params.Arguments ?? new Dictionary<string, JsonElement>());
    try
    {
        using var request = Support.BindRequest(upstream, method, @@PATH@@, arguments, headers, integerStrings: false);
        using var response = await client.SendAsync(request, cancellation);
        var result = await Support.Project(response, upstream, cancellation);
        return new CallToolResult
        {
            Content = [new TextContentBlock { Text = result.GetRawText() }],
            StructuredContent = result.ValueKind == JsonValueKind.Object ? result : null
        };
    }
    catch (ArgumentException)
    {
        return Failure("Invalid tool arguments.");
    }
    catch (Exception error) when (error is HttpRequestException or IOException or JsonException or OperationCanceledException)
    {
        return Failure("The upstream API did not return an approved response.");
    }
};

var transport = new StreamServerTransport(new BoundedStdioInput(Console.OpenStandardInput()), Console.OpenStandardOutput());
await using var server = McpServer.Create(transport, options);
await server.RunAsync();

static CallToolResult Failure(string message) => new()
{
    IsError = true,
    Content = [new TextContentBlock { Text = message }]
};
