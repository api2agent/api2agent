# MCP adapter interoperability

## Wiring

Construct `McpEndpoint` with a reviewed `SecuredInvocation` and register its `registration()` bean with the Spring Boot servlet runtime. The registration maps `/mcp` and `/.well-known/oauth-protected-resource/mcp` and enables asynchronous uploads. Supply the canonical public HTTPS resource, JWT issuer, reviewed browser origins and any required OAuth scopes. The resource URI must match the configured JWT audience. Supply ingress and executor limits independently. The servlet bounds concurrent requests, upload time, message bytes and JSON depth. The shared executor bounds invocation duration, caller rate and upstream response size. Deployment uses HTTPS through trusted ingress.

The servlet applies transport and admission rules, then delegates lifecycle, tool-list filtering and tool dispatch to the official Java SDK's stateless server. This layer enforces precise parse-error mapping and keeps raw HTTP messages, client-supplied initialize metadata and tool arguments out of SDK diagnostics. It correlates the original request ID on the wire. Tool calls carry the original inbound credential to the shared executor for fresh verification. The executor applies resource grants before selecting credentials or sending the request.

## Recorded results

| Check | Version | Observed result |
| --- | --- | --- |
| Python Streamable HTTP client | MCP Python SDK 1.30.0 on Python 3.14.5 | Negotiated `2025-11-25`. Read-time projection returned `{"status":200,"body":{"id":"p-1","price":null}}` and the empty read returned `{"status":204}`. Each matched its text block. Two identities saw different tools. A directly guessed hidden name returned `-32602`. Invalid arguments, denied resource and upstream 403 returned their normalized tool errors. The anonymous challenge, metadata and wrong-audience rejection passed. |
| MCP Inspector CLI | 2.17.0 on Node.js 24.22.1 | Listed `getProduct` and called it over Streamable HTTP. The projected 200 result matched the Python result. |
| MCP server conformance | 0.1.16 on Node.js 24.22.1 | Passed `server-initialize`, `ping`, `tools-list`, `tools-call-simple-text` and `tools-call-error`, one check each. The last two scenarios use suite-specific reads reviewed in the fixture. |

The normalized fixture artifact SHA-256 was `619739006e3aa63782772223b2e533092a0347a8631462ac93d04e7f21a4eac1`. Loopback uses an ephemeral port, so the digest may differ on another run. The combined run recorded six credential lookups and six business requests. Each request used the fixture API credential and carried no inbound Authorization header. The Maven acceptance tests check counters per case, including zero calls for malformed, denied and discovery requests. They also cover GET/DELETE negotiation, malformed JSON-RPC, and byte, depth and upload-time limits.

The conformance CLI does not accept bearer headers. Its loopback-only test forwarder attaches the fixture subject's token. The endpoint still verifies the token and enforces its grants. The conformance run excludes optional capabilities such as SSE sessions or resumability, logging, resources, prompts, image and audio results, progress, sampling and elicitation. OAuth client registration and authorization-server behavior belong to the selected identity provider. These tests cover the resource server challenge and metadata with provisioned fixture tokens.

## Reproduce

Start in the repository root. Create a new temporary directory for each run. The fixture generates synthetic signed bearer tokens and stores them in that directory. Keep this file local.

```powershell
$evidence = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
New-Item -ItemType Directory $evidence | Out-Null
$evidence
.\mvnw.cmd -B -ntp -pl api2agent-mcp -am test '-Dtest=McpExternalFixture' '-Dsurefire.failIfNoSpecifiedTests=false' "-Dmcp.fixture.directory=$evidence"
```

Use the printed directory as `$evidence` in the client shell. Install the pinned tool versions into a temporary client directory and use Node.js 24.22.1 for the Node commands. Start the fixture after installing dependencies if setup will take several minutes.

```powershell
$clients = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
New-Item -ItemType Directory $clients | Out-Null
python -m venv "$clients/venv"
& "$clients/venv/Scripts/python.exe" -m pip install 'mcp==1.30.0'
npm install --prefix $clients --no-audit --no-fund '@modelcontextprotocol/inspector@2.17.0' '@modelcontextprotocol/conformance@0.1.16'

& "$clients/venv/Scripts/python.exe" api2agent-mcp/src/test/interoperability/python_client.py "$evidence/fixture.json"
$fixture = Get-Content "$evidence/fixture.json" -Raw | ConvertFrom-Json
$inspector = "$clients/node_modules/@modelcontextprotocol/inspector/clients/cli/build/index.js"
node $inspector $fixture.endpoint --transport http --method tools/list --header "Authorization: $($fixture.reader)"
node $inspector $fixture.endpoint --transport http --method tools/call --tool-name getProduct --tool-args-json '{"parameters":{"path":{"id":"p-1"}}}' --header "Authorization: $($fixture.reader)"
```

Run `node api2agent-mcp/src/test/interoperability/conformance_proxy.mjs "$evidence"` in another shell. Once it creates `proxy-url`, run the five scenarios and stop the fixture.

```powershell
$proxy = Get-Content "$evidence/proxy-url"
$suite = "$clients/node_modules/@modelcontextprotocol/conformance/dist/index.js"
foreach ($scenario in 'server-initialize','ping','tools-list','tools-call-simple-text','tools-call-error') {
    node $suite server --url $proxy --scenario $scenario --spec-version 2025-11-25 --output-dir "$evidence/conformance/$scenario"
    if ($LASTEXITCODE -ne 0) { throw "Conformance failed for $scenario" }
}
New-Item -ItemType File "$evidence/stop" | Out-Null
```

The fixture writes `counts.json` and exits. The default Maven reactor exercises its HTTP acceptance tests without Node, Python or a live identity provider.
