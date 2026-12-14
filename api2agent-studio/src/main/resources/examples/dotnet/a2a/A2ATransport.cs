using A2A;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

static partial class Support
{
    const string Address = "http://127.0.0.1:8080";

    public static bool CallerProtected(string keyHeader) =>
        Flag(RequestRules, "callerProtected") || Flag(RequestRules, "sensitive")
        || Flag(RequestRules, "bearer") || keyHeader.Length != 0;

    public static WebApplication CreateAgent(string title, AgentSkill skill, bool requiresAccessToken)
    {
        var accessDigest = requiresAccessToken ? ReadAccessDigest() : null;
        var builder = WebApplication.CreateSlimBuilder();
        builder.Logging.ClearProviders();
        builder.WebHost.ConfigureKestrel(options =>
        {
            options.Listen(IPAddress.Loopback, 8080);
            options.Limits.MaxRequestBodySize = Limit;
            options.Limits.RequestHeadersTimeout = TimeSpan.FromSeconds(5);
        });
        var app = builder.Build();
        app.Use(async (context, next) =>
        {
            if (context.Request.Host.Value != "127.0.0.1:8080" || context.Request.Headers.ContainsKey("Origin"))
                context.Response.StatusCode = 403;
            else if (accessDigest != null && !HasAccess(context.Request, accessDigest))
            {
                context.Response.StatusCode = 401;
                context.Response.Headers.WWWAuthenticate = "Bearer";
            }
            else
                await next();
        });
        var card = new AgentCard
        {
            Name = title, Description = skill.Description, Version = "1.0.0",
            SupportedInterfaces = [new() { Url = Address, ProtocolBinding = "HTTP+JSON", ProtocolVersion = "1.0" }],
            Capabilities = new(), DefaultInputModes = ["application/json"],
            DefaultOutputModes = ["application/json"], Skills = [skill]
        };
        app.MapGet("/.well-known/agent-card.json", () => Results.Json(card, A2AJsonUtilities.DefaultOptions));
        return app;
    }

    static byte[] ReadAccessDigest()
    {
        var token = Secret("AGENT_ACCESS_TOKEN");
        if (token == null || !Regex.IsMatch(token, @"\A[A-Za-z0-9._~+/-]{32,256}\z"))
            throw new InvalidOperationException("Set AGENT_ACCESS_TOKEN to a bearer token of 32 to 256 safe ASCII characters.");
        return AuthorizationDigest("Bearer " + token);
    }

    static bool HasAccess(HttpRequest request, byte[] accessDigest)
    {
        var authorization = request.Headers.Authorization;
        return authorization.Count == 1 && authorization[0] is { } value
            && CryptographicOperations.FixedTimeEquals(accessDigest, AuthorizationDigest(value));
    }

    static byte[] AuthorizationDigest(string value) => SHA256.HashData(Encoding.UTF8.GetBytes(value));

    public static async Task<IResult> SendMessage(HttpRequest request, string operation,
        Func<JsonElement, CancellationToken, Task<JsonElement>> invoke)
    {
        var media = request.ContentType?.Split(';')[0].Trim().ToLowerInvariant();
        if (media is not ("application/json" or "application/a2a+json")) return Results.StatusCode(415);
        if (request.Headers["A2A-Version"].ToString() != "1.0") return Invalid();

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(request.HttpContext.RequestAborted);
        timeout.CancelAfter(TimeSpan.FromSeconds(10));
        Message message;
        JsonElement arguments;
        try
        {
            using var body = await JsonDocument.ParseAsync(request.Body, StrictJson, timeout.Token);
            if (!body.RootElement.TryGetProperty("message", out var wire)
                || !wire.TryGetProperty("role", out var role) || !role.ValueEquals("ROLE_USER")
                || !wire.TryGetProperty("parts", out var parts) || parts.GetArrayLength() != 1
                || !parts[0].TryGetProperty("data", out _) || parts[0].GetPropertyCount() != 1)
                return Invalid();
            var input = body.RootElement.Deserialize<SendMessageRequest>(A2AJsonUtilities.DefaultOptions);
            if (input?.Message is not { Role: Role.User, Parts: [{ Data: { } data }] } user
                || string.IsNullOrWhiteSpace(user.MessageId) || user.TaskId != null
                || input.Configuration?.TaskPushNotificationConfig != null
                || input.Configuration?.AcceptedOutputModes is { Count: > 0 } modes && !modes.Contains("application/json")
                || data.ValueKind != JsonValueKind.Object || data.GetPropertyCount() != 2
                || !data.TryGetProperty("operation", out var id) || !id.ValueEquals(operation)
                || !data.TryGetProperty("arguments", out arguments) || arguments.ValueKind != JsonValueKind.Object)
                return Invalid();
            message = user;
        }
        catch (BadHttpRequestException error) { return Results.StatusCode(error.StatusCode); }
        catch (Exception error) when (error is JsonException or InvalidOperationException or IOException or OperationCanceledException)
        {
            return Invalid();
        }

        try
        {
            var result = await invoke(arguments, timeout.Token);
            var response = new SendMessageResponse
            {
                Message = new Message
                {
                    Role = Role.Agent, MessageId = Guid.NewGuid().ToString(),
                    ContextId = string.IsNullOrWhiteSpace(message.ContextId) ? Guid.NewGuid().ToString() : message.ContextId,
                    Parts = [Part.FromData(result)]
                }
            };
            return Results.Json(response, A2AJsonUtilities.DefaultOptions, media);
        }
        catch (ArgumentException) { return Invalid(); }
        catch (Exception error) when (error is HttpRequestException or IOException or JsonException or OperationCanceledException)
        {
            return Results.Json(new { error = new { code = 502, status = "UNAVAILABLE", message = "The upstream API did not return an approved response." } }, statusCode: 502);
        }
    }

    static IResult Invalid() => Results.Json(new
    {
        error = new { code = 400, status = "INVALID_ARGUMENT", message = "Send a valid A2A 1.0 invocation." }
    }, statusCode: 400);
}
