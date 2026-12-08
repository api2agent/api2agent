import base64
import http.client
import ipaddress
import json
import math
import os
import re
import ssl
from datetime import date, datetime
from urllib.parse import quote, urlsplit

LIMIT = 65536
SAFE_INTEGER = 9007199254740991
DNS_HOST = re.compile(r"(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z](?:[a-z0-9-]*[a-z0-9])?")
SAFE_SEGMENT = re.compile(r"[A-Za-z0-9._~-]{1,128}")
CREDENTIAL_FIELD = re.compile(r"authorization|credential|passcode|password|secret|token|cookie|api.?key|private.?key", re.IGNORECASE)
PROTOTYPE_FIELDS = {"__proto__", "constructor", "prototype"}
REPLACE_ME = "REPLACE_ME"
METHODS = {"GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"}
ISO_DATE = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}")
ISO_DATE_TIME = re.compile(
    r"[0-9]{4}-[0-9]{2}-[0-9]{2}[Tt](?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]"
    r"(?:\.[0-9]{1,9})?(?:[Zz]|[+-](?:(?:0[0-9]|1[0-7]):[0-5][0-9]|18:00))"
)
URI_START = re.compile(r"[A-Za-z][A-Za-z0-9+.-]*:[^#]")
URI_INVALID = re.compile(r'[^!-~]|[<>"{}|\\^\x60]|%(?![0-9a-fA-F]{2})')


def resolve_origin(server):
    if server:
        return server
    configured = os.getenv("AGENT_UPSTREAM_ORIGIN", "")
    match = re.fullmatch(r"(https?)://([A-Za-z0-9.-]+)(?::([1-9][0-9]{0,4}))?/?", configured.strip())
    if len(configured) <= 512 and match:
        scheme, host, port = match.groups()
        host = host.lower()
        local = scheme == "http" and host in ("localhost", "127.0.0.1")
        dns = DNS_HOST.fullmatch(host)
        if (local or dns) and (port is None or int(port) <= 65535):
            return f"{scheme}://{host}" + (f":{port}" if port else "")
    raise ValueError("Set AGENT_UPSTREAM_ORIGIN to an HTTP or HTTPS origin.")


def credential(setting, required, pattern):
    value = os.getenv(setting, REPLACE_ME)
    if value in ("", REPLACE_ME):
        if not required:
            return None
    elif re.fullmatch(pattern, value):
        return value
    raise ValueError(f"Set {setting} to a valid upstream credential.")


def upstream_headers(server, key_header, profile):
    origin = urlsplit(server)
    if profile.get("sensitive"):
        if os.getenv("AGENT_ALLOW_SENSITIVE_OPERATIONS") != "true":
            raise ValueError("Set AGENT_ALLOW_SENSITIVE_OPERATIONS=true to run this operation.")
        if origin.scheme != "https" and not loopback_http(origin):
            raise ValueError("Sensitive operations require HTTPS outside loopback.")
    headers = {}
    if key_header or profile.get("bearer") or profile.get("requiresHttps"):
        if origin.scheme != "https" or not DNS_HOST.fullmatch(origin.hostname or ""):
            raise ValueError("A protected operation requires an HTTPS DNS origin.")
    if key_header:
        headers[key_header] = credential("AGENT_UPSTREAM_API_KEY", True, r"[!-~]{1,2048}")
    if profile.get("bearer"):
        token = credential("AGENT_UPSTREAM_ACCESS_TOKEN", True, r"[A-Za-z0-9._~+/-]{1,2046}={0,2}")
        headers["Authorization"] = f"Bearer {token}"
    for name, rule in profile.get("headers", {}).items():
        value = credential(rule["setting"], rule.get("required", False), r"[!-~]{1,2048}")
        if value is not None:
            headers[name] = validate_value(value, rule["schema"])
    return headers


def request_path(template, rules, arguments, allow_strings=False):
    if not isinstance(arguments, dict) or arguments.keys() != rules.keys():
        raise ValueError
    for key, rule in rules.items():
        value = arguments[key]
        if rule.get("type") == "string":
            if not isinstance(value, str) or not SAFE_SEGMENT.fullmatch(value) or value in (".", ".."):
                raise ValueError
        else:
            if allow_strings and isinstance(value, str) and re.fullmatch(r"-?(0|[1-9][0-9]{0,18})", value):
                value = int(value)
            elif type(value) is not int or abs(value) > SAFE_INTEGER:
                raise ValueError
            if not int(rule["minimum"]) <= value <= int(rule["maximum"]):
                raise ValueError
        template = template.replace("{" + key + "}", str(value))
    return template


def validate_value(value, schema):
    kind = schema["type"]
    if kind == "object":
        properties = schema.get("properties", {})
        if not isinstance(value, dict) or value.keys() - properties.keys():
            raise ValueError
        result = {}
        required = schema.get("required", [])
        for name, rule in properties.items():
            if "setting" in rule:
                if name in value:
                    raise ValueError
                configured = credential(rule["setting"], name in required, r"[!-~]{1,2048}")
                if configured is not None:
                    result[name] = validate_value(configured, rule)
            elif name in value:
                result[name] = validate_value(value[name], rule)
            elif name in required:
                raise ValueError
        return result
    if kind == "array":
        if not isinstance(value, list) or not schema.get("minItems", 0) <= len(value) <= min(512, schema.get("maxItems", 512)):
            raise ValueError
        return [validate_value(item, schema["items"]) for item in value]
    if not matches(value, kind):
        raise ValueError
    if "enum" in schema and value not in schema["enum"]:
        raise ValueError
    if kind == "string":
        if not schema.get("minLength", 0) <= len(value) <= min(16384, schema.get("maxLength", 16384)):
            raise ValueError
        if re.search(r"[\x00-\x1f\x7f-\x9f]", value):
            raise ValueError
        if "format" in schema:
            validate_format(value, schema["format"])
    if kind in ("integer", "number"):
        minimum, maximum = schema.get("minimum", -math.inf), schema.get("maximum", math.inf)
        if not minimum <= value <= maximum:
            raise ValueError
        if schema.get("format") == "int32" and not -2147483648 <= value <= 2147483647:
            raise ValueError
    return value


def validate_format(value, kind):
    if kind == "date" and ISO_DATE.fullmatch(value):
        date.fromisoformat(value)
    elif kind == "date-time" and ISO_DATE_TIME.fullmatch(value):
        datetime.fromisoformat(value.upper())
    elif kind == "uri" and URI_START.match(value) and not URI_INVALID.search(value):
        uri = urlsplit(value)
        if uri.scheme in ("http", "https", "ftp", "ws", "wss") and not uri.hostname:
            raise ValueError
    else:
        raise ValueError


def request_body(body, arguments):
    if not body or "body" not in arguments:
        if body and body.get("required"):
            raise ValueError
        return None, None
    media = body["mediaType"]
    if media == "application/octet-stream":
        value = arguments["body"]
        if not isinstance(value, str) or len(value) > LIMIT:
            raise ValueError
        data = base64.b64decode(value, validate=True)
        if base64.b64encode(data).decode("ascii") != value:
            raise ValueError
    else:
        value = validate_value(arguments["body"], body["schema"])
        data = json.dumps(value, separators=(",", ":"), ensure_ascii=False, allow_nan=False).encode("utf-8")
    if len(data) > LIMIT:
        raise ValueError
    return data, media


def prepare_request(template, rules, profile, arguments, allow_strings=False):
    if not isinstance(arguments, dict):
        raise ValueError
    query = profile.get("query", {})
    body = profile.get("body")
    names = rules.keys() | ({"body"} if body else set()) | {
        name for name, rule in query.items() if "setting" not in rule
    }
    if arguments.keys() - names:
        raise ValueError
    path = request_path(template, rules, {key: arguments[key] for key in rules.keys() & arguments.keys()}, allow_strings)
    pairs = []
    for name, rule in query.items():
        required = rule.get("required", False)
        value = (credential(rule["setting"], required, r"[!-~]{1,2048}")
                 if "setting" in rule else arguments.get(name))
        if value is None:
            if required or name in arguments:
                raise ValueError
            continue
        value = validate_value(value, rule["schema"])
        encoded = [quote(item, safe="") for item in value] if isinstance(value, list) else [quote(value, safe="")]
        if not rule.get("explode"):
            encoded = [",".join(encoded)]
        pairs.extend(f"{quote(name, safe='')}={item}" for item in encoded)
    if pairs:
        path += "?" + "&".join(pairs)
    if len(path) > 8192:
        raise ValueError
    return path, *request_body(body, arguments)


def loopback_http(origin):
    return origin.scheme == "http" and origin.hostname in ("localhost", "127.0.0.1")


def approved_peer(origin):
    if loopback_http(origin):
        return "127.0.0.1"
    remote_http = origin.scheme == "http" and os.getenv("AGENT_ALLOW_REMOTE_HTTP") == "true"
    configured = os.getenv("AGENT_UPSTREAM_PEERS", "")
    if (origin.scheme != "https" and not remote_http) or not configured or len(configured) > 256:
        raise ValueError
    peers = [ipaddress.IPv4Address(item.strip()) for item in configured.split(",")]
    if any(not ip.is_global or ip.is_multicast or str(ip) == "168.63.129.16" for ip in peers):
        raise ValueError
    return str(peers[0])


def matches(value, kind):
    if kind == "integer":
        return type(value) is int and abs(value) <= SAFE_INTEGER
    if kind == "number":
        return type(value) in (int, float) and math.isfinite(value)
    return type(value) is {"string": str, "boolean": bool, "null": type(None)}.get(kind)


def int32_map(value):
    return {
        key: item for key, item in value.items()
        if SAFE_SEGMENT.fullmatch(key) and key not in PROTOTYPE_FIELDS and not CREDENTIAL_FIELD.search(key)
        and type(item) is int and -2147483648 <= item <= 2147483647
    }


def project(response, outputs, local):
    status = response.status
    if not 200 <= status < 300 or str(status) not in outputs:
        raise ValueError
    fields = outputs[str(status)]
    undeclared = fields == "undeclared"
    enabled = local and os.getenv("AGENT_ALLOW_UNDECLARED_RESPONSE") == "true"
    if not fields or (undeclared and not enabled):
        return {"httpStatus": status}
    if response.headers.get_content_type() != "application/json" or response.getheader("Content-Encoding"):
        raise ValueError
    body = response.read(LIMIT + 1)
    if len(body) > LIMIT:
        raise ValueError
    result = json.loads(body.decode("utf-8"))
    if undeclared:
        json.dumps(result, allow_nan=False)
        return result
    if isinstance(fields, dict) and isinstance(fields.get("$array"), dict):
        if not isinstance(result, list):
            raise ValueError
        return [project_fields(item, fields["$array"]) for item in result]
    if not isinstance(result, dict):
        raise ValueError
    if fields == "int32-map":
        return int32_map(result)
    return project_fields(result, fields)


def project_fields(result, fields):
    if not isinstance(result, dict):
        raise ValueError
    return {key: result[key] for key, kind in fields.items() if key in result and matches(result[key], kind)}


def read_api(method, server, request, outputs, credential_headers):
    path, body, media = request
    origin = urlsplit(server)
    secure = origin.scheme == "https"
    if method not in METHODS or origin.username is not None:
        raise ValueError
    connection = http.client.HTTPConnection(approved_peer(origin), origin.port or (443 if secure else 80), timeout=5)
    try:
        connection.connect()
        if secure:
            context = ssl.create_default_context()
            connection.sock = context.wrap_socket(connection.sock, server_hostname=origin.hostname)
        headers = {"Host": origin.netloc, "Accept": "application/json", **credential_headers}
        if media is not None:
            headers["Content-Type"] = media
        connection.request(method, path, body=body, headers=headers)
        with connection.getresponse() as response:
            return project(response, outputs, loopback_http(origin))
    finally:
        connection.close()
