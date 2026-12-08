using System.Globalization;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

static partial class Support
{
    static readonly JsonElement RequestRules = JsonElement.Parse(@@REQUEST_TEXT@@, StrictJson);

    public static bool CallerProtected(string keyHeader) =>
        Flag(RequestRules, "callerProtected") || Flag(RequestRules, "sensitive")
        || Flag(RequestRules, "bearer") || keyHeader.Length != 0;

    public static Dictionary<string, string> UpstreamHeaders(Uri origin, string keyHeader)
    {
        bool sensitive = Flag(RequestRules, "sensitive");
        bool bearer = Flag(RequestRules, "bearer");
        if (sensitive && Environment.GetEnvironmentVariable("AGENT_ALLOW_SENSITIVE_OPERATIONS") != "true")
            throw new InvalidOperationException("Set AGENT_ALLOW_SENSITIVE_OPERATIONS=true to enable the generated action.");
        if ((Flag(RequestRules, "requiresHttps") || keyHeader.Length != 0 || bearer || sensitive && !IsHttpLoopback(origin))
            && origin.Scheme != Uri.UriSchemeHttps)
            throw new InvalidOperationException("This operation requires an HTTPS origin.");

        var headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        if (keyHeader.Length != 0)
            headers.Add(keyHeader, ReadHeaderValue("AGENT_UPSTREAM_API_KEY"));
        if (bearer)
        {
            var setting = "AGENT_UPSTREAM_ACCESS_TOKEN";
            var token = ReadHeaderValue(setting);
            if (!Regex.IsMatch(token, @"\A[A-Za-z0-9._~+/-]+=*\z"))
                throw new InvalidOperationException("Set " + setting + " to a valid upstream bearer token.");
            headers.Add("Authorization", "Bearer " + token);
        }
        foreach (var header in Entries(RequestRules, "headers"))
        {
            var setting = header.Value.GetProperty("setting").GetString()!;
            var configured = Secret(setting);
            if (configured is null && !Flag(header.Value, "required")) continue;
            if (origin.Scheme != Uri.UriSchemeHttps)
                throw new InvalidOperationException("This operation requires HTTPS for configured headers.");
            var value = ReadHeaderValue(setting);
            BindValue(header.Value.GetProperty("schema"), JsonSerializer.SerializeToElement(value));
            headers.Add(header.Name, value);
        }
        return headers;
    }

    static string ReadHeaderValue(string setting)
    {
        var value = Secret(setting);
        if (value is null || !Regex.IsMatch(value, @"\A[\x21-\x7e]{1,2048}\z"))
            throw new InvalidOperationException("Set " + setting + " to printable non-space ASCII characters.");
        return value;
    }

    static string? Secret(string name)
    {
        var value = Environment.GetEnvironmentVariable(name);
        return value is null or "" or "REPLACE_ME" ? null : value;
    }

    public static HttpRequestMessage BindRequest(Uri origin, HttpMethod method, string path, JsonElement arguments,
        Dictionary<string, string> headers)
    {
        if (method.Method is not ("GET" or "HEAD" or "POST" or "PUT" or "PATCH" or "DELETE" or "OPTIONS"))
            throw new ArgumentException();
        var remaining = arguments.EnumerateObject().ToDictionary(property => property.Name, property => property.Value);
        path = BindPath(path, remaining);

        var query = new List<string>();
        foreach (var field in Entries(RequestRules, "query"))
        {
            bool supplied = remaining.Remove(field.Name, out var value);
            if (field.Value.TryGetProperty("setting", out var setting))
            {
                if (supplied) throw new ArgumentException();
                var configured = Secret(setting.GetString()!);
                supplied = configured is not null;
                if (supplied) value = JsonSerializer.SerializeToElement(configured);
            }
            if (supplied)
                AppendQuery(query, field.Name, field.Value, value);
            else if (Flag(field.Value, "required"))
                throw new ArgumentException();
        }
        if (query.Count != 0) path += "?" + string.Join('&', query);
        if (!Uri.TryCreate(origin, path, out var target) || target.Scheme != origin.Scheme
            || target.IdnHost != origin.IdnHost || target.Port != origin.Port || target.UserInfo.Length != 0)
            throw new ArgumentException();

        var body = BindBody(remaining);
        if (remaining.Count != 0) throw new ArgumentException();

        var request = new HttpRequestMessage(method, target) { Content = body };
        request.Headers.ConnectionClose = true;
        foreach (var (name, value) in headers)
        {
            if (request.Headers.TryAddWithoutValidation(name, value)) continue;
            request.Dispose();
            throw new IOException();
        }
        return request;
    }

    static ByteArrayContent? BindBody(Dictionary<string, JsonElement> remaining)
    {
        if (!RequestRules.TryGetProperty("body", out var body)) return null;
        if (!remaining.Remove("body", out var value))
        {
            if (Flag(body, "required")) throw new ArgumentException();
            return null;
        }
        var mediaType = body.GetProperty("mediaType").GetString()!;
        byte[] bytes = mediaType switch
        {
            "application/json" => JsonSerializer.SerializeToUtf8Bytes(BindValue(body.GetProperty("schema"), value)),
            "application/octet-stream" => DecodeBody(value),
            _ => throw new ArgumentException()
        };
        if (bytes.Length > Limit) throw new ArgumentException();
        var content = new ByteArrayContent(bytes);
        content.Headers.ContentType = new MediaTypeHeaderValue(mediaType);
        return content;
    }

    static byte[] DecodeBody(JsonElement input)
    {
        if (input.ValueKind != JsonValueKind.String || input.GetString() is not { Length: <= Limit } text
            || text.Length % 4 != 0)
            throw new ArgumentException();
        var bytes = new byte[text.Length / 4 * 3];
        if (!Convert.TryFromBase64String(text, bytes, out var length)
            || Convert.ToBase64String(bytes, 0, length) != text)
            throw new ArgumentException();
        return bytes[..length];
    }

    static void AppendQuery(List<string> parts, string name, JsonElement binding, JsonElement value)
    {
        var bound = BindValue(binding.GetProperty("schema"), value);
        var key = Uri.EscapeDataString(name) + "=";
        if (bound is string scalar)
            parts.Add(key + Uri.EscapeDataString(scalar));
        else if (bound is object[] { Length: > 0 } items)
        {
            var encoded = items.Select(item => Uri.EscapeDataString(item as string ?? throw new ArgumentException()));
            if (Flag(binding, "explode"))
                parts.AddRange(encoded.Select(item => key + item));
            else
                parts.Add(key + string.Join(',', encoded));
        }
        else
            throw new ArgumentException();
    }

    static object BindValue(JsonElement schema, JsonElement value)
    {
        if (schema.TryGetProperty("enum", out var values) && !values.EnumerateArray().Any(item => JsonElement.DeepEquals(item, value)))
            throw new ArgumentException();
        var format = schema.TryGetProperty("format", out var formatField) ? formatField.GetString() : null;
        switch (schema.GetProperty("type").GetString())
        {
            case "object" when value.ValueKind == JsonValueKind.Object:
                return BindObject(schema, value);
            case "array" when value.ValueKind == JsonValueKind.Array && InRange(schema, value.GetArrayLength(), "minItems", "maxItems"):
                return value.EnumerateArray().Select(item => BindValue(schema.GetProperty("items"), item)).ToArray();
            case "string" when value.ValueKind == JsonValueKind.String && value.GetString() is { } text
                && !text.Contains('\0') && InRange(schema, text.EnumerateRunes().Count(), "minLength", "maxLength")
                && ValidStringFormat(text, format):
                return text;
            case "integer" when value.ValueKind == JsonValueKind.Number && value.TryGetInt64(out var integer)
                && integer is >= -SafeInteger and <= SafeInteger && (format != "int32" || integer is >= int.MinValue and <= int.MaxValue)
                && InRange(schema, integer, "minimum", "maximum"):
                return value;
            case "number" when value.ValueKind == JsonValueKind.Number && value.TryGetDouble(out var number)
                && double.IsFinite(number) && InRange(schema, number, "minimum", "maximum"):
                return value;
            case "boolean" when value.ValueKind is JsonValueKind.True or JsonValueKind.False:
                return value;
            default:
                throw new ArgumentException();
        }
    }

    static Dictionary<string, object> BindObject(JsonElement schema, JsonElement value)
    {
        var remaining = value.EnumerateObject().ToDictionary(property => property.Name, property => property.Value);
        var required = schema.TryGetProperty("required", out var list)
            ? list.EnumerateArray().Select(item => item.GetString()).ToHashSet()
            : [];
        var result = new Dictionary<string, object>();
        foreach (var field in Entries(schema, "properties"))
        {
            bool supplied = remaining.Remove(field.Name, out var item);
            if (field.Value.TryGetProperty("setting", out var setting))
            {
                if (supplied) throw new ArgumentException();
                var configured = Secret(setting.GetString()!);
                if (configured is { Length: > 2048 }) throw new ArgumentException();
                supplied = configured is not null;
                if (supplied) item = JsonSerializer.SerializeToElement(configured);
            }
            if (supplied)
                result.Add(field.Name, BindValue(field.Value, item));
            else if (required.Contains(field.Name))
                throw new ArgumentException();
        }
        if (remaining.Count != 0) throw new ArgumentException();
        return result;
    }

    static bool ValidStringFormat(string value, string? format) => format switch
    {
        "date-time" => Regex.IsMatch(value, @"\A[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]+)?(?:Z|[+-][0-9]{2}:[0-9]{2})\z")
            && DateTimeOffset.TryParse(value, CultureInfo.InvariantCulture, DateTimeStyles.None, out _),
        "date" => DateOnly.TryParseExact(value, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out _),
        "uri" => Uri.IsWellFormedUriString(value, UriKind.Absolute),
        null => true,
        _ => false
    };

    static bool Flag(JsonElement node, string key) =>
        node.TryGetProperty(key, out var field) && field.ValueKind == JsonValueKind.True;

    static IEnumerable<JsonProperty> Entries(JsonElement node, string key) =>
        node.TryGetProperty(key, out var fields) ? fields.EnumerateObject() : [];

    static bool InRange(JsonElement schema, double value, string minimum, string maximum) =>
        (!schema.TryGetProperty(minimum, out var min) || value >= min.GetDouble())
        && (!schema.TryGetProperty(maximum, out var max) || value <= max.GetDouble());
}
