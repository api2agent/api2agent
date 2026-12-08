import hmac
import json
import os
import re
import uuid
from http.server import BaseHTTPRequestHandler, HTTPServer

from a2a.types import Role, SendMessageRequest, SendMessageResponse
from google.protobuf.json_format import MessageToDict, ParseDict

from support import LIMIT, REPLACE_ME

JSON = "application/json"
A2A = "application/a2a+json"


def required_authorization(protected):
    if not protected:
        return None
    token = os.getenv("AGENT_ACCESS_TOKEN", REPLACE_ME)
    if not re.fullmatch(r"[A-Za-z0-9._~+/-]{32,256}", token):
        raise ValueError("Set AGENT_ACCESS_TOKEN to a valid bearer token.")
    return f"Bearer {token}".encode("ascii")


def invocation(payload, skill):
    request = ParseDict(payload, SendMessageRequest())
    message = request.message
    if message.role != Role.ROLE_USER or not message.message_id.strip() or len(message.parts) != 1 or message.task_id:
        raise ValueError
    config = request.configuration
    if config.HasField("task_push_notification_config") or (
        config.accepted_output_modes and JSON not in config.accepted_output_modes
    ):
        raise ValueError
    data = payload["message"]["parts"][0]["data"]
    if data.keys() != {"operation", "arguments"} or data["operation"] != skill.id:
        raise ValueError
    return message.context_id or str(uuid.uuid4()), data["arguments"]


class Handler(BaseHTTPRequestHandler):
    timeout = 5

    def log_message(self, *args):
        pass

    def reply(self, code, payload, media=JSON):
        body = json.dumps(payload, allow_nan=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", media)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def error(self, code, status, message):
        self.reply(code, {"error": {"code": code, "status": status, "message": message}})

    def local(self):
        if self.headers.get_all("Host") == ["127.0.0.1:8080"] and "Origin" not in self.headers:
            return True
        self.error(403, "PERMISSION_DENIED", "Use the local agent address.")
        return False

    def authorized(self):
        expected = self.server.authorization
        if expected is None:
            return True
        supplied = self.headers.get_all("Authorization", [])
        if len(supplied) == 1 and hmac.compare_digest(supplied[0].encode("latin-1"), expected):
            return True
        self.error(401, "UNAUTHENTICATED", "Supply the agent bearer token.")
        return False

    def do_GET(self):
        if self.local() and self.authorized():
            if self.path == "/.well-known/agent-card.json":
                self.reply(200, MessageToDict(self.server.card))
            else:
                self.error(404, "NOT_FOUND", "Unknown route.")

    def do_POST(self):
        if not self.local() or not self.authorized():
            return
        if self.path != "/message:send":
            return self.error(404, "NOT_FOUND", "Unknown route.")
        media = self.headers.get_content_type()
        if media not in (JSON, A2A):
            return self.error(415, "INVALID_ARGUMENT", "Send JSON.")
        if self.headers.get_all("A2A-Version") != ["1.0"]:
            return self.error(400, "INVALID_ARGUMENT", "Use A2A-Version 1.0.")
        try:
            if "Transfer-Encoding" in self.headers or len(self.headers.get_all("Content-Length", [])) != 1:
                raise ValueError
            size = int(self.headers["Content-Length"])
            if not 0 < size <= LIMIT:
                raise ValueError
            payload = json.loads(self.rfile.read(size).decode("utf-8"))
            context, arguments = invocation(payload, self.server.card.skills[0])
            result = self.server.invoke(arguments)
        except RuntimeError as error:
            return self.error(502, "UNAVAILABLE", str(error))
        except Exception:
            return self.error(400, "INVALID_ARGUMENT", "Send one user data part with valid arguments.")
        response = ParseDict({"message": {
            "messageId": str(uuid.uuid4()), "contextId": context,
            "role": "ROLE_AGENT", "parts": [{"data": result}],
        }}, SendMessageResponse())
        self.reply(200, MessageToDict(response), media)


def serve(card, invoke, protected):
    authorization = required_authorization(protected)
    with HTTPServer(("127.0.0.1", 8080), Handler) as server:
        server.card = card
        server.invoke = invoke
        server.authorization = authorization
        server.serve_forever()
