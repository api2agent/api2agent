# Run the CLI and deploy an approved API

Build the development distribution with JDK 25, Node.js 24.15.0 and npm. The executable archive includes Studio. After pulling or loading a built Linux amd64 runtime image, a deployment host only needs Docker Engine and the Compose plugin.

```powershell
.\mvnw.cmd -B -ntp clean verify
$cli = 'api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar'
java -jar $cli demo
```

The demo opens Studio on loopback with the synthetic Ecommerce Agent source. Review `getProduct`, select both protocols and approve `/products/123` with `/id` as the permitted response field. Select **Run test** to make both Mock calls. On a headless host, run `java -jar $cli demo --check --json` to exercise the same fixture through both protocol clients. The sample makes no external calls and uses no external keys or model.

## Export a production package

Start Studio with your own supported OpenAPI document. Approve a read, HTTPS destination, protocol, exact resource path, non-path argument profile and response projection. Download the reviewed configuration as `review.json`. Use synthetic values in any package shared for review. The demo uses a local fixture that is unavailable in production.

```powershell
java -jar $cli init --review review.json --output deployment.json
java -jar $cli export --review review.json --deployment deployment.json --output deployment --json
java -jar $cli doctor --package deployment --secrets C:/private/api2agent-secrets --json
```

Complete `deployment.json` before you export. Unknown fields, unsupported versions, incomplete trust or policies, and references outside the selected security schemes fail validation. The deployment file contains these settings.

| Field | Operator input |
| --- | --- |
| `version` | `1` |
| `publicOrigin` | External HTTPS origin with no path or trailing slash. The protocol audiences are this origin with `/mcp` or `/a2a` appended. |
| `issuer`, `publicKeyPem` | Trusted HTTPS identity issuer and its RSA public key in PEM SubjectPublicKeyInfo format. Deploy the key out of band. The server validates RS256 access tokens locally. |
| `requiredMcpScopes` | Additional required MCP token scopes, or an empty list. |
| `runtimeImage` | Image manifest reference such as `registry.example.test/team/api2agent@sha256:<64 lowercase hexadecimal digits>`. Copy the actual digest from a trusted release record. |
| `operations.<id>.peers` | Approved numeric addresses for the reviewed HTTPS upstream. If Studio recorded peers, the lists must agree. |
| `operations.<id>.subjects` | Exact JWT subjects entitled to the selected operation and service identity. |
| `operations.<id>.serviceIdentity` | The reviewed service identity label for the operation. The upstream remains responsible for final business authorization. |
| `operations.<id>.credentials` | One `file:<basename>` reference per reviewed scheme. Supply an empty object for an explicitly anonymous upstream. |
| `tokenRoutes`, `oauthClients` | For OAuth client credentials only, list `{ "address": "https://…", "peers": ["…"] }` for each exact token endpoint and map the selected scheme to `{ "issuer": "https://…", "endpoint": "https://…", "clientId": "…" }`. Leave the list and object empty otherwise. |

Keep raw credentials in a private directory outside the package. Match each file basename to its reference. API key and bearer files contain the value. Basic files contain `username:password`. For OAuth use the client secret. Rotate credentials and inbound trust through a controlled restart. Package checks validate integrity and configuration without contacting the upstream. Keep an authenticated copy of the package lock and verify the image separately.

Export diagnostics identify invalid origins, issuers, RSA public keys, caller subjects, service identities, image digests and credential references without echoing operator input.

## Run the container

For local development, build the image from the completed Maven reactor with `docker build --platform linux/amd64 -t api2agent:local .`. Use a trusted registry digest when distributing a package. For deployments, keep the generated `compose.yaml` next to the package files and follow the package README.

For a package with upstream credentials, set `API2AGENT_SECRET_DIR` to an absolute private directory with the referenced files. A package that only exposes anonymous upstream reads needs no secret mount. Both packages require protected caller access.

```sh
cd deployment
docker compose config --quiet
docker compose up -d
docker compose ps
```

The host identity mapped to container UID 10001 needs read access to the package and any required secret directory. Grant access with ownership or ACLs. Compose mounts the required directories read-only and binds the host port to `127.0.0.1`. Terminate public HTTPS at a trusted reverse proxy. Configure independent TLS validation, trusted identity key distribution and restricted egress to the approved destinations. The container provides a loopback health check and excludes Studio routes from the production listener. The image contains the CLI and can also run `doctor`. Native `serve` defaults to `127.0.0.1:8080` and expects the same package and credentials.

CLI exit codes are `0` for success, `1` for a failed check or operation and `2` for incorrect command usage. `--json` emits a stable code with an `ok` boolean and a short message. It excludes raw inputs, secrets and Java exceptions.

## Reproduce the deployment check

The test builds an isolated synthetic HTTPS upstream, creates scoped file credentials and an RSA access-token trust key, expands the generated Compose configuration and invokes the production image using the independent Python MCP and A2A SDKs. It checks resource projection, audience and resource denials, upstream credentials, missing-credential and tamper refusals, health, permissions and mounts.

```sh
docker build --platform linux/amd64 --tag api2agent:verification .
python3 -m venv /tmp/api2agent-test-clients
/tmp/api2agent-test-clients/bin/python -m pip install -r api2agent-cli/src/test/interoperability/requirements.txt
/tmp/api2agent-test-clients/bin/python api2agent-cli/src/test/interoperability/verify_deployment.py --image api2agent:verification
```

The harness also accepts `--engine podman` with a Docker Compose provider. Run the test in an isolated development environment with the container engine and credential generator available. All identities and secrets in the fixture are generated for that run.
