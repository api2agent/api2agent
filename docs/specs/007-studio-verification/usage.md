# Run Studio locally

Build from the repository root with Java 25, Node.js 24.15.0 and npm. Maven installs the locked frontend dependencies, checks TypeScript, runs the UI tests and embeds the React assets in the Studio archive.

```powershell
.\mvnw.cmd -B -ntp clean verify
java -jar api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar studio
```

The launcher binds to an ephemeral port on 127.0.0.1 and opens the quick converter. The launched page exchanges the single-use bootstrap value for a local administrator session, then clears the value from the address bar. Select **Studio Pro** to open the workspace and **Converter** to return to the homepage. The same browser session resumes the workspace when you reopen Studio Pro. The session lasts up to ten minutes. Sign out or restart to clear the workspace and temporary credentials. Use `-Dapi2agent.studio.port=8765` before `-jar` to reserve a fixed loopback port.

Use the five steps to import up to 64 KiB of supported OpenAPI 3.0 or 3.1 JSON or YAML, choose Mock or Live, name the agent and select protocols, approve exact read permissions, and run a test. **Try demo** loads the Ecommerce Agent with three read candidates and two blocked writes. `GET /products/123` returns a synthetic product through an actual isolated HTTP fixture. Mock is available for reviewed imports with supported response schemas and uses a loopback fixture without upstream credentials.

Import a local file or enter a public HTTP or HTTPS URL that returns the OpenAPI document directly. Direct public downloads use ports 80 and 443, validate every resolved address, and connect to a validated address without following redirects. To import a document hosted privately, upload the file or provision its exact HTTPS URL and peers in `sources`.

After import, select the operations, protocol and language for the Studio Pro export. **Download project with all operations — £5 checkout** opens the fixed-price Stripe checkout in a separate browser tab. The button says **selected operations** when a subset is selected. After Stripe redirects back, the original Studio tab verifies the exact paid selection on the server, starts the ZIP download and closes the checkout tab. Keep the original tab open. If the automatic return is interrupted, use **Verify payment and download** there to reuse the same payment. If the Studio session expires, start a new session at the same origin and import the same document again in that tab.

One payment covers three downloads in total, including the automatic first download. Each ZIP authorized for transfer counts toward the limit. Studio stores the usage on the Stripe payment, so a restart preserves it. A changed document, source origin, operation selection, protocol or language needs its own paid checkout. For older purchases with an archive already prepared, Studio counts one download because the previous version recorded preparation once.

The free homepage generates one standalone project. Studio Pro packages the selected operations in one ZIP with an operation and environment-variable index in `operations.json`. Each folder includes the same native implementation, a README and any necessary `.env.example` placeholders. Replace the applicable `REPLACE_ME` values and pass them through the process environment before running the project.

Set `API2AGENT_STRIPE_SECRET_KEY` on the trusted Studio server through its environment or secret store. Use the Api2Agent sandbox for test payments and keep keys out of repositories and browser code. A restricted key needs write access to Checkout Sessions and Payment Intents and permission to read and create refunds (shown under Charges for Stripe keys where Refunds is grouped with Charges). Checkout stays unavailable when the key is absent. See [Stripe API keys](https://docs.stripe.com/keys).

Studio uses Stripe API version `2026-11-18.endive` for checkout, payment verification and refunds. Checkout limits payment methods through `allowed_payment_method_types` and keeps the total fixed at £5. See [Stripe's Checkout Sessions migration](https://docs.stripe.com/changelog/endive/2026-09-30/remove-payment-method-types-checkout-sessions).

For a local run with PowerShell 7, enter the sandbox secret in the masked prompt. The key is passed to Studio only for this run.

```powershell
$env:API2AGENT_STRIPE_SECRET_KEY = Read-Host 'Api2Agent Stripe sandbox secret key' -MaskInput
try {
    java '-Dapi2agent.studio.port=8765' -jar api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar studio
} finally {
    Remove-Item Env:API2AGENT_STRIPE_SECRET_KEY -ErrorAction SilentlyContinue
}
```

If Studio cannot generate the first paid archive, it automatically requests a full £5 refund to the original payment method and shows the Stripe status. Use **Check refund status** for a refund in progress. Browser interruptions and repeat downloads can reuse the original payment. If Stripe repeatedly rejects or cannot confirm a refund, use the sanitized payment reference in the server log to reconcile it in the Stripe Dashboard. An order marked for refund is never fulfilled by a later retry. See [Stripe refunds](https://docs.stripe.com/api/refunds/create).

Users can choose **Open test setup** separately after import. The Studio verification steps retain their scoped operation review and Live execution approvals.

When Studio reports that the URL resolved outside its reviewed HTTPS peers, verify the destination and current IP addresses independently. Update the reviewed numeric peers for that source in the sandbox file and restart Studio. If the same host also serves Live operations, review its `business` entry separately.

Protocol inspection contacts the isolated MCP and A2A adapters and displays their actual discovery responses. Run either protocol or **Both**. The results distinguish the modes and protocols, show the reviewed response projection and preserve untested operations in the verification report. Open Studio after a passing test to inspect the supported schemas, operation mapping and Playground.

If the browser connection drops during **Run test**, keep the Studio process running and click **Run test** again when the connection returns. The current run stops and the next attempt clears previous results for the selected operation before invoking it again. Live mode requires a fresh confirmation. If the Studio process ended, start the launcher again and use the new tab it opens.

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
  ],
  "sources": [
    {"address": "https://sandbox.example/v3/api-docs", "peers": ["192.0.2.10"]}
  ],
  "secretRoots": ["/run/secrets"],
  "credentials": [
    {"operation": "getProduct", "scheme": "productKey", "address": "https://sandbox.example/v1", "reference": "file:upstream_key"}
  ]
}
```

Use your sandbox URLs, reviewed peers and a client ID when the selected alternative uses OAuth client credentials. The optional `sources` list authorizes exact HTTPS document URLs separately from business and token routes. Source downloads accept JSON or YAML and require the configured TLS trust and numeric peers. Studio sends no source credentials and follows no redirects. The optional `credentials` list scopes a file or environment reference to an operation, scheme and destination. Files require approved roots. Enter temporary credentials through the masked controls in Connection. Studio requires explicit placement consent for API keys in queries or cookies. Temporary values expire with the session. Studio withholds projected responses that reflect protected credentials. Use non-sensitive resource and argument values in reviews intended for download.

In Security, turn on **This operation does not require credentials** for each selected Live read that uses no upstream authentication. The operation already confirmed in Connection has its switch on. Finish reviewing the selected reads to enable **Continue**.

```powershell
java '-Dapi2agent.studio.sandbox=C:/path/to/studio-sandbox.json' -jar api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar studio
```

The verification report shows the selected mode. Run each approved operation through every enabled protocol until the checks pass. Both modes use the same operation and protocol coverage rule.

If a Live read destination has no provisioned peers, continue through Connection and Security to review operations. In Test, choose **Export deployment template**. Its README explains how to replace the configuration placeholders. Live testing and verified deployment export require the reviewed destination, applicable credentials and successful verification.

- **Live:** In Test, open **Your agent → Deploy → Deployment settings**. Enter the public HTTPS origin, issuer, authorized caller subjects and RSA public key. Provide a mounted file reference only for operations that require an upstream credential. After the Live checks pass, choose **Export deployment**. The ZIP uses the SPEC-008 package validator and excludes temporary credentials.
- An operator can pass `-Dapi2agent.studio.runtimeImage=REGISTRY/IMAGE@sha256:DIGEST` before `-jar` to prefill a trusted release image. Use the actual registry reference and manifest digest. Studio validates the reference at startup and again at export. Without a provisioned image, Deployment settings asks for a pinned image. The **Runtime and identity** section lets the operator override provisioned defaults.
- If Live export rejects a field, correct it in the same panel and retry. The verification results remain available.
- **Mock:** Use **Export deployment template** after all selected Mock checks pass. The ZIP contains the reviewed configuration and instructions for completing deployment settings via the CLI. Its README identifies the verification as synthetic.

The review download contains the versioned operation artifact, reviewed settings and canonical digests. Production runtime disables Studio.

## Run a reviewed agent locally

For an imported API, choose Live and review the anonymous reads you want to expose. In Test, **Connect a client → Start local agent** opens a loopback HTTPS listener and shows its actual endpoints. Use **Run Live A2A call** or the MCP equivalent to make the first reviewed call. **Download temporary connection** gives a client the session certificate and short-lived credential. Keep this file private.

For A2A, **Copy A2A call** or **Download script** provides a Node.js example for the selected operation, including the reviewed parameters and required extension activation. For a local agent, place the temporary connection file beside the script or pass its path as the first argument. Run `node call-a2a.mjs`. For a deployed agent, open **After deployment** and provide its token through `A2A_TOKEN`. The script contains no credentials.

On a Windows x64 distribution with the runtime template, click **Download agent**, then double-click `api2agent-local.exe`. Select an approved operation and protocol and click **Run test**. The executable includes Java and opens the test window directly.

For the portable ZIP, extract the package and run `.\start.ps1` on Windows or `sh start.sh` on macOS and Linux with Java 25. Use `java -jar api2agent.jar local --review review.json --ui` to open the test window directly from the extracted folder.

Studio hands the prepared package to the browser’s download manager. If the browser reports an interrupted download, click **Download agent** again in the active Studio session.

To build the Windows x64 template during distribution preparation, run this command with Python and OpenJDK 25 on PATH. The tool uses the Windows .NET Framework compiler and puts the template beside the packaged CLI.

```powershell
python scripts/build_windows_agent.py api2agent-cli/target
```

For command-line testing, start the extracted JAR with `java -jar api2agent.jar local --review review.json`. With A2A enabled, use the printed connection file path and reviewed operation ID from a second terminal.

```powershell
java -jar api2agent.jar local-call --connection 'C:/path/to/connection.json' --operation getHealth
```

Changing the review or ending the Studio session stops its local listener. A standalone launch lasts up to 15 minutes. See the [local agent contract](local-agent.md).

## Verify an authorized sandbox POST

Add an entry such as `{"operation":"submitFixture","address":"https://sandbox.example/v1","resourcePath":"/v1/fixture"}` to the `sandboxPosts` array in the operator file. The address must match a DNS-pinned `business` destination. Use an endpoint in an operator-controlled sandbox with a JSON request, a declared Bearer alternative and a typed boolean `ok` response. The OpenAPI operation ID and concrete request path must match the entry.

In Studio choose Live and Sandbox, configure the scoped Bearer credential for the operation, and approve that POST individually in Security. Select one protocol, review the JSON payload and confirm before each attempt. A blank body field omits the body. `null` sends the JSON literal. The response exposes only the boolean `ok`. A failed attempt may have reached the upstream, so check an unknown outcome before sending another request. Deployment export is available for reviewed reads after the sandbox POST is removed from the selection.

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
.\mvnw.cmd -B -ntp -pl api2agent-studio -am test '-Dtest=StudioBrowserFixture' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dstudio.browser.live=true' "-Dstudio.browser.directory=$evidence"
```

In a second shell set `$evidence` to the printed directory and `$chrome` to the Chrome executable. The Playwright test records the wizard, protocol results and failure recovery on desktop and mobile. The optional Live fixture verifies the approved HTTPS source, authentication, and a deliberately failed read. Only the screenshot files should be shared for review.

```powershell
$tools = Join-Path ([IO.Path]::GetTempPath()) ([Guid]::NewGuid().ToString())
npm install --prefix $tools --no-audit --no-fund playwright@1.60.0 axe-core@4.11.1
try {
    node api2agent-studio/src/test/interoperability/studio_browser.mjs $evidence "$tools/node_modules/playwright/index.mjs" $chrome "$tools/node_modules/axe-core/axe.min.js"
    if ($LASTEXITCODE -ne 0) { throw 'Studio browser verification failed.' }
} finally {
    New-Item -ItemType File "$evidence/stop" -Force | Out-Null
}
```

For sandbox POST, create a fresh evidence directory and repeat the two-shell procedure with `StudioSandboxPostFixture`, `-Dstudio.post.browser.directory=$evidence` and `studio_sandbox_post_browser.mjs`. The POST script takes the evidence directory, Playwright module and Chrome executable. Keep the fixture's launch file and temporary token private.
