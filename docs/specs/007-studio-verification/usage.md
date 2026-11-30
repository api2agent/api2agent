# Run Studio locally

Build from the repository root with Java 25, Node.js 24.15.0 and npm. Maven installs the locked frontend dependencies, checks TypeScript, runs the UI tests and embeds the React assets in the Studio archive.

```powershell
.\mvnw.cmd -B -ntp clean verify
java -jar api2agent-studio/target/api2agent-studio-0.1.0-SNAPSHOT-exec.jar
```

The launcher binds to an ephemeral port on 127.0.0.1 and opens the local browser. The launch link exchanges a single-use bootstrap value for an administrator session. Studio removes the value from the address bar and uses a same-origin API. The session lasts up to ten minutes. Sign out or restart to clear the workspace and temporary credentials. Use `-Dapi2agent.studio.port=8765` before `-jar` to reserve a fixed loopback port.

Load the demo fixture or import up to 64 KiB of OpenAPI JSON or YAML. Review an operation, its HTTPS connection, the protocol selection, the exact permitted resource, fixed non-path inputs and allowed response fields. The demo offers a real local `GET /products/p-1` fixture. The OpenAPI model supplies known servers, authentication alternatives and parameter types.

Protocol inspection contacts the isolated MCP and A2A adapters and displays their actual discovery responses. Verification sends a protocol request through a loopback client, the selected adapter and the authorized REST executor. It reports the operation, protocol, mode, result, duration, safe status and configuration digest. Untested operations and modes are marked in the report. The output preview uses the reviewed REST projection.

## Provision a Live sandbox

Provision the HTTPS destination and exact literal peers in a local operator-owned JSON file. Live uses the runtime's DNS and peer checks, system TLS trust, service identity and credential provider. Review the provisioned destination and every configured peer, then confirm each Live invocation. Mock becomes available after loading the synthetic demo.

```json
{
  "business": [
    {"address": "https://sandbox.example/v1", "peers": ["192.0.2.10"]}
  ],
  "tokens": [
    {"address": "https://identity.example/token", "peers": ["192.0.2.11"]}
  ],
  "oauth": [
    {"issuer": "https://identity.example", "endpoint": "https://identity.example/token", "clientId": "studio-readonly"}
  ]
}
```

Use your sandbox URLs, reviewed peers and a client ID when the selected alternative uses OAuth client credentials. Enter temporary API keys, bearer tokens, Basic credentials in `username:password` form, or OAuth client secrets in Studio after review. Studio requires explicit placement consent for API keys in queries or cookies. Temporary values are scoped to the reviewed operation and authentication scheme. They expire with the session, and the export excludes them. Studio withholds projected responses that reflect a known temporary credential. Use non-sensitive resource and argument values in reviews intended for download.

```powershell
java '-Dapi2agent.studio.sandbox=C:/path/to/studio-sandbox.json' -jar api2agent-studio/target/api2agent-studio-0.1.0-SNAPSHOT-exec.jar
```

The configuration download contains the versioned operation artifact, its SHA-256, reviewed settings and a canonical configuration digest. SPEC-008 owns the deployable package and its permanent credential references. Studio runs through its explicit local launcher. The production administration boundary rejects its routes.

## Verification commands

The ordinary Maven reactor runs JVM and TypeScript checks. Run the opt-in Live fixture on a machine with a private IPv4 interface and Java keytool. The fixture provisions a synthetic HTTPS service and makes its certificate trusted only inside the test JVM.

```powershell
.\mvnw.cmd -B -ntp -pl api2agent-studio -am test '-Dtest=StudioLiveFixture' '-Dsurefire.failIfNoSpecifiedTests=false'
```

Use a new temporary directory for the independent browser fixture. The fixture writes a one-time launch link there and waits for a `stop` file.

```powershell
$evidence = Join-Path ([IO.Path]::GetTempPath()) ([Guid]::NewGuid().ToString())
New-Item -ItemType Directory $evidence | Out-Null
$evidence
.\mvnw.cmd -B -ntp -pl api2agent-studio -am test '-Dtest=StudioBrowserFixture' '-Dsurefire.failIfNoSpecifiedTests=false' "-Dstudio.browser.directory=$evidence"
```

In a second shell set `$evidence` to the printed directory and `$chrome` to the Chrome executable. The Playwright test checks the complete demo workflow, HTTP-only cookie, absence of persistent browser state, responsive layout and local-only network requests.

```powershell
$tools = Join-Path ([IO.Path]::GetTempPath()) ([Guid]::NewGuid().ToString())
npm install --prefix $tools --no-audit --no-fund playwright@1.60.0
try {
    node api2agent-studio/src/test/interoperability/studio_browser.mjs $evidence "$tools/node_modules/playwright/index.mjs" $chrome
    if ($LASTEXITCODE -ne 0) { throw 'Studio browser verification failed.' }
} finally {
    New-Item -ItemType File "$evidence/stop" -Force | Out-Null
}
```
