using System.Globalization;
using System.Net;
using System.Net.Sockets;
using System.Text.Json;
using System.Text.RegularExpressions;

static partial class Support
{
    internal const int Limit = 65536;
    const long SafeInteger = 9007199254740991;
    static readonly JsonElement Rules = JsonElement.Parse(@@RULES_TEXT@@);
    static readonly JsonElement Outputs = JsonElement.Parse(@@OUTPUTS_TEXT@@);
    static readonly JsonDocumentOptions StrictJson = new() { AllowDuplicateProperties = false, MaxDepth = 32 };
    static readonly Regex SegmentPattern = new(@"\A[A-Za-z0-9._~-]{1,128}\z");
    static readonly Regex SensitiveMapKey = new("authorization|credential|passcode|password|secret|token|cookie|api.?key|private.?key",
        RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

    static string BindPath(string path, Dictionary<string, JsonElement> arguments, bool integerStrings)
    {
        foreach (var rule in Rules.EnumerateObject())
        {
            if (!arguments.Remove(rule.Name, out var value)) throw new ArgumentException();
            var segment = rule.Value.TryGetProperty("type", out var type) && type.ValueEquals("string")
                ? BindString(value)
                : BindInteger(rule.Value, value, integerStrings);
            path = path.Replace("{" + rule.Name + "}", segment);
        }
        return path;
    }

    static string BindString(JsonElement value)
    {
        if (value.ValueKind != JsonValueKind.String || value.GetString() is not { } text
            || text is "." or ".." || !SegmentPattern.IsMatch(text))
            throw new ArgumentException();
        return text;
    }

    static string BindInteger(JsonElement rule, JsonElement value, bool integerStrings)
    {
        if (value.ValueKind != JsonValueKind.Number && (!integerStrings || value.ValueKind != JsonValueKind.String))
            throw new ArgumentException();
        var text = value.ValueKind == JsonValueKind.String ? value.GetString()! : value.GetRawText();
        if (!Regex.IsMatch(text, @"\A-?(0|[1-9][0-9]{0,18})\z")
            || !long.TryParse(text, NumberStyles.AllowLeadingSign, CultureInfo.InvariantCulture, out var number)
            || value.ValueKind == JsonValueKind.Number && number is < -SafeInteger or > SafeInteger)
            throw new ArgumentException();
        var minimum = long.Parse(rule.GetProperty("minimum").GetString()!, CultureInfo.InvariantCulture);
        var maximum = long.Parse(rule.GetProperty("maximum").GetString()!, CultureInfo.InvariantCulture);
        if (number < minimum || number > maximum)
            throw new ArgumentException();
        return number.ToString(CultureInfo.InvariantCulture);
    }

    public static async Task<JsonElement> Project(HttpResponseMessage response, Uri server, CancellationToken token)
    {
        int httpStatus = (int)response.StatusCode;
        if (!response.IsSuccessStatusCode || !Outputs.TryGetProperty(httpStatus.ToString(CultureInfo.InvariantCulture), out var fields))
            throw new IOException();
        bool undeclared = fields.ValueKind == JsonValueKind.String && fields.ValueEquals("undeclared");
        bool map = fields.ValueKind == JsonValueKind.String && fields.ValueEquals("int32-map");
        if (undeclared ? !IsHttpLoopback(server) || Environment.GetEnvironmentVariable("AGENT_ALLOW_UNDECLARED_RESPONSE") != "true"
                       : !map && fields.GetPropertyCount() == 0)
            return JsonSerializer.SerializeToElement(new { httpStatus });
        if (!string.Equals(response.Content.Headers.ContentType?.MediaType, "application/json", StringComparison.OrdinalIgnoreCase)
            || response.Content.Headers.ContentEncoding.Count != 0)
            throw new IOException();
        var body = JsonElement.Parse(await response.Content.ReadAsByteArrayAsync(token), StrictJson);
        if (undeclared) return body;
        if (fields.ValueKind == JsonValueKind.Object && fields.TryGetProperty("$array", out var itemFields)
            && itemFields.ValueKind == JsonValueKind.Object)
        {
            if (body.ValueKind != JsonValueKind.Array) throw new IOException();
            return JsonSerializer.SerializeToElement(body.EnumerateArray().Select(item => ProjectFields(item, itemFields)).ToArray());
        }
        if (map)
        {
            if (body.ValueKind != JsonValueKind.Object) throw new IOException();
            return ProjectMap(body);
        }
        return ProjectFields(body, fields);
    }

    static JsonElement ProjectFields(JsonElement body, JsonElement fields)
    {
        if (body.ValueKind != JsonValueKind.Object) throw new IOException();
        var selected = new Dictionary<string, JsonElement>();
        foreach (var field in fields.EnumerateObject())
            if (body.TryGetProperty(field.Name, out var value) && Matches(value, field.Value.GetString()))
                selected.Add(field.Name, value);
        return JsonSerializer.SerializeToElement(selected);
    }

    static JsonElement ProjectMap(JsonElement body)
    {
        var selected = new Dictionary<string, int>();
        foreach (var property in body.EnumerateObject())
            if (SegmentPattern.IsMatch(property.Name) && property.Name is not ("__proto__" or "constructor" or "prototype")
                && !SensitiveMapKey.IsMatch(property.Name) && property.Value.ValueKind == JsonValueKind.Number
                && property.Value.TryGetInt32(out int value))
                selected.Add(property.Name, value);
        return JsonSerializer.SerializeToElement(selected);
    }

    static bool Matches(JsonElement value, string? type) => type switch
    {
        "string" => value.ValueKind == JsonValueKind.String,
        "boolean" => value.ValueKind is JsonValueKind.True or JsonValueKind.False,
        "null" => value.ValueKind == JsonValueKind.Null,
        "number" => value.ValueKind == JsonValueKind.Number && double.IsFinite(value.GetDouble()),
        "integer" => value.ValueKind == JsonValueKind.Number && value.TryGetInt64(out var n) && n is >= -SafeInteger and <= SafeInteger,
        _ => false
    };

    public static Uri ResolveOrigin(string server)
    {
        if (server.Length != 0) return new Uri(server);

        var configured = Environment.GetEnvironmentVariable("AGENT_UPSTREAM_ORIGIN");
        if (configured is { Length: > 0 and <= 512 })
        {
            var input = configured.Trim();
            var authority = Regex.Match(input, @"\Ahttps?://(?<host>[A-Za-z0-9.-]+)(?::[1-9][0-9]{0,4})?/?\z");
            if (authority.Success && Uri.TryCreate(input, UriKind.Absolute, out var origin)
                && origin.Host.Equals(authority.Groups["host"].Value, StringComparison.OrdinalIgnoreCase)
                && (IsHttpLoopback(origin) || Regex.IsMatch(origin.Host, @"\A(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z](?:[a-z0-9-]*[a-z0-9])?\z")))
                return origin;
        }
        throw new InvalidOperationException("Set AGENT_UPSTREAM_ORIGIN to an HTTP or HTTPS origin with no path, query, credentials or fragment.");
    }

    public static HttpClient CreateClient(Uri origin)
    {
        var peers = ApprovedPeers(origin);
        var handler = new SocketsHttpHandler
        {
            UseProxy = false, UseCookies = false, AllowAutoRedirect = false,
            ActivityHeadersPropagator = null,
            ConnectTimeout = TimeSpan.FromSeconds(3),
            ConnectCallback = async (context, token) =>
            {
                if (context.DnsEndPoint.Host != origin.IdnHost || context.DnsEndPoint.Port != origin.Port)
                    throw new IOException();
                var socket = new Socket(AddressFamily.InterNetwork, SocketType.Stream, ProtocolType.Tcp);
                try
                {
                    await socket.ConnectAsync(peers, origin.Port, token);
                    return new NetworkStream(socket, ownsSocket: true);
                }
                catch
                {
                    socket.Dispose();
                    throw;
                }
            }
        };
        var client = new HttpClient(handler)
        {
            BaseAddress = origin, Timeout = TimeSpan.FromSeconds(5), MaxResponseContentBufferSize = Limit
        };
        client.DefaultRequestHeaders.Accept.ParseAdd("application/json");
        return client;
    }

    static IPAddress[] ApprovedPeers(Uri origin)
    {
        if (IsHttpLoopback(origin)) return [IPAddress.Loopback];
        if (origin.Scheme == "http" && Environment.GetEnvironmentVariable("AGENT_ALLOW_REMOTE_HTTP") != "true")
            throw new InvalidOperationException("Set AGENT_ALLOW_REMOTE_HTTP=true to allow a public HTTP source.");
        var peers = Environment.GetEnvironmentVariable("AGENT_UPSTREAM_PEERS");
        if (origin.Scheme is not ("http" or "https") || peers is not { Length: > 0 and <= 256 })
            throw new InvalidOperationException("Set AGENT_UPSTREAM_PEERS to approved public IPv4 addresses.");
        return peers.Split(',', StringSplitOptions.TrimEntries).Select(PublicAddress).Distinct().ToArray();
    }

    static bool IsHttpLoopback(Uri origin) => origin.Scheme == "http" && origin.Host is "localhost" or "127.0.0.1";

    static IPAddress PublicAddress(string text)
    {
        if (!IPAddress.TryParse(text, out var address) || address.ToString() != text
            || address.GetAddressBytes() is not [var a, var b, var c, _]
            || a is 0 or 10 or 127 or >= 224 || a == 100 && b is >= 64 and <= 127
            || a == 169 && b == 254 || a == 172 && b is >= 16 and <= 31
            || a == 192 && (b == 168 || b == 0 && c is 0 or 2 || b == 88 && c == 99)
            || a == 198 && (b is 18 or 19 || b == 51 && c == 100)
            || a == 203 && b == 0 && c == 113 || text == "168.63.129.16")
            throw new InvalidOperationException("Only public IPv4 peers are allowed.");
        return address;
    }
}
