import http.client
import ipaddress
import json
import math
import os
import re
import ssl
from urllib.parse import urlsplit

LIMIT = 65536
SAFE_INTEGER = 9007199254740991


def resolve_origin(server):
    if server:
        return server
    configured = os.getenv("AGENT_UPSTREAM_ORIGIN", "")
    match = re.fullmatch(r"(https?)://([A-Za-z0-9.-]+)(?::([1-9][0-9]{0,4}))?/?", configured.strip())
    if len(configured) <= 512 and match:
        scheme, host, port = match.groups()
        host = host.lower()
        local = scheme == "http" and host in ("localhost", "127.0.0.1")
        dns = re.fullmatch(r"(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z](?:[a-z0-9-]*[a-z0-9])?", host)
        if (local or dns) and (port is None or int(port) <= 65535):
            return f"{scheme}://{host}" + (f":{port}" if port else "")
    raise ValueError("Set AGENT_UPSTREAM_ORIGIN to an HTTP or HTTPS origin.")


def request_path(template, rules, arguments, allow_strings=False):
    if not isinstance(arguments, dict) or arguments.keys() != rules.keys():
        raise ValueError
    for key, bounds in rules.items():
        value = arguments[key]
        if allow_strings and isinstance(value, str) and re.fullmatch(r"-?(0|[1-9][0-9]{0,18})", value):
            value = int(value)
        elif type(value) is not int or abs(value) > SAFE_INTEGER:
            raise ValueError
        if not int(bounds["minimum"]) <= value <= int(bounds["maximum"]):
            raise ValueError
        template = template.replace("{" + key + "}", str(value))
    return template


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
    if not isinstance(result, dict):
        raise ValueError
    return {key: result[key] for key, kind in fields.items() if key in result and matches(result[key], kind)}


def read_api(method, server, path, outputs):
    origin = urlsplit(server)
    secure = origin.scheme == "https"
    if method not in ("GET", "HEAD") or origin.username is not None:
        raise ValueError
    connection = http.client.HTTPConnection(approved_peer(origin), origin.port or (443 if secure else 80), timeout=5)
    try:
        connection.connect()
        if secure:
            context = ssl.create_default_context()
            connection.sock = context.wrap_socket(connection.sock, server_hostname=origin.hostname)
        connection.request(method, path, headers={"Host": origin.netloc, "Accept": "application/json"})
        with connection.getresponse() as response:
            return project(response, outputs, loopback_http(origin))
    finally:
        connection.close()
