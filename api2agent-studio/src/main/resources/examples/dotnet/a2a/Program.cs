using A2A;

var skill = new AgentSkill
{
    Id = @@ID@@,
    Name = @@ID@@,
    Description = @@SUMMARY@@,
    Tags = ["rest-operation"]
};

var server = Support.ResolveOrigin(@@SERVER@@);
var keyHeader = @@KEY_HEADER@@;
var headers = Support.UpstreamHeaders(server, keyHeader);
using var client = Support.CreateClient(server);
var app = Support.CreateAgent(@@TITLE@@, skill, Support.CallerProtected(keyHeader));

app.MapPost("/message:send", (HttpRequest request) =>
    Support.SendMessage(request, skill.Id, async (arguments, cancellation) =>
    {
        using var outbound = Support.BindRequest(server, new HttpMethod(@@METHOD@@), @@PATH@@, arguments, headers);
        using var response = await client.SendAsync(outbound, cancellation);
        return await Support.Project(response, server, cancellation);
    }));

await app.RunAsync();
