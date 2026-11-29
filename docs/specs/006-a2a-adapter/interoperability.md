# A2A adapter interoperability

## Wiring

Construct `A2aEndpoint` with its reviewed configuration and a `SecuredInvocation`. Register its `registration()` bean with the Spring Boot servlet runtime. It maps `/.well-known/agent-card.json`, `/a2a/catalog` and `/a2a` and enables asynchronous uploads. Configure the canonical public HTTPS resource, the JWT issuer, allowed browser origins, reviewed descriptions and transport limits. The resource URL must equal the JWT audience. Run behind trusted HTTPS ingress. The servlet limits concurrent requests, input bytes, parser depth and upload duration. The shared executor enforces upstream time, response and caller rate limits.

The adapter uses the Java SDK 1.5.1.Final protobuf model for Agent Cards and message payloads. Its strict JSON-RPC envelope reader preserves numeric IDs, handles notifications without dispatch, and keeps raw requests out of SDK diagnostics. The original JSON data reaches the shared pipeline with precision intact. A2A integers must be exactly representable as binary64 and decimals must round-trip to the same JSON number. Extension errors carry safe normalized data. MCP and A2A share transport upload handling and generation of read input and projected output schemas.

## Results

The isolated HTTP acceptance tests exercise the production servlet registration, access-token validation and the shared executor against a synthetic REST upstream. They check per-caller catalog filtering, direct authorization, projection, JSON null versus no content, unrepresentable input and output, protocol errors, and zero unauthorized credential lookups and upstream requests. The audit checks verify that hidden names stay out of denial records and that the recorded execution outcome reflects an unrepresentable response.

The independent official Python SDK `a2a-sdk==1.3.1` discovered the public Agent Card, used JSON-RPC 1.0 and confirmed catalog isolation across two subjects. It exercised a wrong audience, missing extension activation, unsupported text, invalid arguments, ungranted resources and upstream 403. Successful replies carried `{"status":200,"body":{"id":"p-1","price":null}}`, `{"status":200,"body":null}` and `{"status":204}`. Together with the upstream rejection, the external run recorded four credential lookups and four business requests. Every request carried the fixture API key and omitted the caller's bearer. The reviewed synthetic artifact SHA-256 was `094f03dd7f8d7a9529d5239c68cf2a5cb598bb8cd850e929004cbb9a753f9eee`. A new fixture port changes the digest.

The official A2A TCK `1.0.0.alpha3` at commit `5daf0144b4a4adbdefb62180739b13c5bd7d8196` ran against the same socket. The targeted Agent Card, JSON-RPC error and capability checks reported 22 passed, one skipped and one deselected. The suite skipped its wrong-media-type check on HTTP 415, which the Maven HTTP test verifies directly. The deselected cancellation check requires a terminal persisted task. The profile uses direct messages, so persisted-task workflows, alternative transports, streaming and push delivery are outside the selected scenarios. The Python and Maven clients provide evidence for the structured extension. The pytest scenario counts describe this selected run. [Official TCK](https://github.com/a2aproject/a2a-tck/tree/5daf0144b4a4adbdefb62180739b13c5bd7d8196)

## Reproduce

Use a new temporary directory for each run. Start the fixture from the repository root. It writes synthetic tokens to the selected temporary directory.

```powershell
$evidence = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
New-Item -ItemType Directory $evidence | Out-Null
$evidence
.\mvnw.cmd -B -ntp -pl api2agent-a2a -am test '-Dtest=A2aExternalFixture' '-Dsurefire.failIfNoSpecifiedTests=false' "-Da2a.fixture.directory=$evidence"
```

Use the printed path as `$evidence` in the shell running the clients. Set up Python 3.14 and install the tools before starting the fixture if installation may take several minutes.

```powershell
$clients = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
New-Item -ItemType Directory $clients | Out-Null
uv venv --python 3.14 "$clients/python"
uv pip install --python "$clients/python/Scripts/python.exe" 'a2a-sdk==1.3.1'
& "$clients/python/Scripts/python.exe" api2agent-a2a/src/test/interoperability/python_client.py "$evidence/fixture.json"
```

The test plugin routes the advertised fixture URL to the loopback server and supplies the test credentials. Leave the production Agent Card intact. The Python client tests extension negotiation separately.

```powershell
git clone https://github.com/a2aproject/a2a-tck.git "$clients/tck"
git -C "$clients/tck" checkout 5daf0144b4a4adbdefb62180739b13c5bd7d8196
$env:API2AGENT_A2A_FIXTURE = "$evidence/fixture.json"
$env:PYTHONDONTWRITEBYTECODE = '1'
$env:PYTHONPATH = (Resolve-Path api2agent-a2a/src/test/interoperability).Path
$fixture = Get-Content "$evidence/fixture.json" -Raw | ConvertFrom-Json
$origin = ([uri]$fixture.endpoint).GetLeftPart([System.UriPartial]::Authority)
Push-Location "$clients/tck"
uv sync --python 3.14
$core = 'tests/compatibility/core_operations/test_error_handling.py'
$scenarios = @(
    'tests/compatibility/agent_card/test_agent_card.py',
    'tests/compatibility/jsonrpc/test_error_codes.py',
    'tests/compatibility/jsonrpc/test_error_info.py',
    "${core}::TestCoreInputValidation::test_malformed_request_rejected_jsonrpc",
    "${core}::TestCapabilityPushNotifications::test_push_not_supported_jsonrpc",
    "${core}::TestCapabilityStreaming::test_streaming_not_supported_jsonrpc",
    "${core}::TestCapabilityExtendedCard::test_extended_card_not_supported_jsonrpc",
    "${core}::TestVersionErrors::test_empty_version_treated_as_default_jsonrpc"
)
uv run --no-sync pytest -q -rs -p a2a_tck_fixture --sut-host $origin --transport jsonrpc @scenarios -k 'not task_not_cancelable'
Pop-Location
New-Item -ItemType File "$evidence/stop" | Out-Null
```

The fixture writes `counts.json` and exits. The ordinary Maven reactor runs its A2A HTTP acceptance tests offline.
