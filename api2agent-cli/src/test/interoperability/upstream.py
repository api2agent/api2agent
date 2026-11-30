import hmac
import json
import ssl
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

FIXTURE = Path("/fixture")
EXPECTED_KEY = (FIXTURE / "upstream_key").read_text(encoding="ascii")


class Products(BaseHTTPRequestHandler):
    def do_GET(self):
        authorized = hmac.compare_digest(self.headers.get("X-Api-Key", ""), EXPECTED_KEY)
        received_caller = self.headers.get("Authorization") is not None
        valid = self.path == "/products/p-1" and authorized and not received_caller
        print(json.dumps({"pathMatched": self.path == "/products/p-1", "apiKeyMatched": authorized,
                          "receivedCallerAuthorization": received_caller}), flush=True)
        payload = b'{"id":"p-1","private":"fixture-only"}' if valid else b"{}"
        self.send_response(200 if valid else 403)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def log_message(self, format, *args):
        pass


with ThreadingHTTPServer(("0.0.0.0", 8443), Products) as server:
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(FIXTURE / "tls.pem", FIXTURE / "tls-key.pem")
    server.socket = tls.wrap_socket(server.socket, server_side=True)
    print("ready", flush=True)
    server.serve_forever()
