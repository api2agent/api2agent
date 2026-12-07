using A2A;

var skill = new AgentSkill
{
    Id = @@ID@@,
    Name = @@ID@@,
    Description = @@SUMMARY@@,
    Tags = ["rest-read"]
};

var server = Support.ResolveOrigin(@@SERVER@@);
var keyHeader = @@KEY_HEADER@@;
var apiKey = Support.ReadUpstreamKey(server, keyHeader);
using var client = Support.CreateClient(server);
var app = Support.CreateAgent(@@TITLE@@, skill, apiKey is not null);

app.MapPost("/message:send", (HttpRequest request) =>
    Support.SendMessage(request, skill.Id, async (arguments, cancellation) =>
    {
        var path = Support.BindPath(@@PATH@@, arguments);
        using var read = Support.CreateRead(server, new HttpMethod(@@METHOD@@), path, keyHeader, apiKey);
        using var response = await client.SendAsync(read, cancellation);
        return await Support.Project(response, server, cancellation);
    }));

await app.RunAsync();
