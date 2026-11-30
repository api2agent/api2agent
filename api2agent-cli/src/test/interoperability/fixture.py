import hashlib
import ipaddress
import json
import secrets
from datetime import datetime, timedelta, timezone
from pathlib import Path

import jwt
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives.serialization.pkcs12 import (
    PKCS12Certificate,
    serialize_java_truststore,
)
from cryptography.x509.oid import NameOID

PUBLIC_ORIGIN = "https://agent.example"
ISSUER = "https://identity.example"
READER = "fixture-reader"
SUSTAINED_READER = "fixture-sustained"
BURST_READER = "fixture-burst"
RESOURCE = "/products/p-1"
TRUSTSTORE_PASSWORD = "fixture-truststore"


def canonical(value):
    return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode()


def digest(value):
    return hashlib.sha256(canonical(value)).hexdigest()


def schema(document):
    return {"dialect": "openapi-3.0", "json": canonical(document).decode()}


def review(server):
    artifact = {
        "modelVersion": 2,
        "openApiVersion": "3.0.3",
        "deploymentPolicy": "REVIEW_REQUIRED",
        "operations": [{
            "operationId": "getProduct",
            "sourcePointer": "/paths/~1products~1{id}/get",
            "method": "GET",
            "pathTemplate": "/products/{id}",
            "serverUrl": server,
            "parameters": [{"name": "id", "location": "path", "style": "simple", "explode": False,
                            "required": True, "schema": schema({"type": "string"})}],
            "requestBody": None,
            "responses": [{
                "status": 200,
                "mediaType": "application/json",
                "schema": schema({"type": "object", "required": ["id", "private"], "properties": {
                    "id": {"type": "string"}, "private": {"type": "string"},
                }}),
            }],
            "authentication": {
                "noAuthentication": False,
                "sourceSecurityDeclared": True,
                "schemes": {"apiKey": {"name": "X-Api-Key", "location": "header", "type": "apiKey",
                                       "tokenUrl": None}},
                "scopes": {"apiKey": []},
            },
        }],
    }
    document = {
        "version": 1,
        "artifact": artifact,
        "artifactSha256": digest(artifact),
        "reviews": {"getProduct": {
            "serverUrl": server,
            "confirmedNoAuthentication": False,
            "securityAlternative": 0,
            "resourcePath": RESOURCE,
            "liveAllowed": False,
            "allowNonHeaderApiKeys": False,
            "protocols": ["MCP", "A2A"],
            "outputPointers": ["/id"],
            "argumentProfile": {},
            "peers": [],
            "credentials": ["apiKey"],
        }},
    }
    document["digest"] = digest(document)
    return document


def token(key, audience, subject=READER):
    now = int(datetime.now(timezone.utc).timestamp())
    claims = {"iss": ISSUER, "sub": subject, "aud": [audience], "iat": now,
              "nbf": now - 1, "exp": now + 300}
    return "Bearer " + jwt.encode(claims, key, algorithm="RS256", headers={"typ": "at+jwt"})


def create_tls(directory, peer):
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, peer)])
    now = datetime.now(timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
            .serial_number(x509.random_serial_number()).not_valid_before(now - timedelta(minutes=1))
            .not_valid_after(now + timedelta(hours=1))
            .add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address(peer))]), critical=False)
            .sign(key, hashes.SHA256()))
    (directory / "tls.pem").write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    (directory / "tls-key.pem").write_bytes(key.private_bytes(
        serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption(),
    ))
    return serialize_java_truststore(
        [PKCS12Certificate(cert, b"fixture")],
        serialization.BestAvailableEncryption(TRUSTSTORE_PASSWORD.encode()),
    )


def prepare(workspace, peer, runtime_image, benchmark=False):
    upstream = workspace / "upstream"
    inputs = workspace / "inputs"
    for directory in (upstream, inputs):
        directory.mkdir()
    (upstream / "upstream.py").write_bytes(Path(__file__).with_name("upstream.py").read_bytes())
    truststore = create_tls(upstream, peer)
    trustfile = inputs / "fixture-trust.p12"
    trustfile.write_bytes(truststore)
    trustfile.chmod(0o444)
    upstream_key = secrets.token_urlsafe(32)
    (upstream / "upstream_key").write_text(upstream_key, encoding="ascii")
    for filename in ("tls-key.pem", "upstream_key"):
        (upstream / filename).chmod(0o600)
    signer = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    public_key = signer.public_key().public_bytes(
        serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo,
    ).decode("ascii")
    source = review(f"https://{peer}:8443")
    subjects = [READER]
    if benchmark:
        subjects.extend((SUSTAINED_READER, BURST_READER))
    (inputs / "review.json").write_bytes(canonical(source))
    (inputs / "deployment.json").write_bytes(canonical({
        "version": 1,
        "publicOrigin": PUBLIC_ORIGIN,
        "issuer": ISSUER,
        "publicKeyPem": public_key,
        "requiredMcpScopes": [],
        "tokenRoutes": [],
        "oauthClients": {},
        "runtimeImage": runtime_image,
        "operations": {"getProduct": {"peers": [peer], "subjects": subjects, "serviceIdentity": "read-only",
                                      "credentials": {"apiKey": "file:upstream_key"}}},
    }))
    return signer, upstream_key, source["artifactSha256"], trustfile
