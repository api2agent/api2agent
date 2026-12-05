# SPEC-007 — Studio UX corrective contract

Revision: 007-UX-01
Status: Adopted for implementation; maintainer visual acceptance pending
Suggested repository path: `docs/specs/007-studio-verification/ux-contract.md`
Suggested branch: `feature/007-studio-ux-alignment`
Release dependency: SPEC-009 must not be accepted until this revision is verified and the maintainer approves the visual experience.

## 1. Purpose, authority and boundaries

The Studio is a guided setup wizard for existing REST APIs, not a generic administrative console, a configuration editor or an IDE. A first-time developer should be able to import an OpenAPI document, connect to the API, select the desired interfaces, authorize operations and execute a verified test without reading documentation, editing YAML or understanding internal architecture.

This revision restores the detailed original five-step design. It supplements SPEC-007/R1–R4 and AC1–AC4, `docs/STUDIO_UX.md`, the security architecture, threat model and deployment requirements. It supersedes conflicting UX layout and workflow decisions once adopted by the maintainer, but never weakens security or expands supported protocol semantics. Preserve existing working functionality and public runtime contracts. Reconcile documentation and traceability rather than replacing the original spec wholesale. Review the current repository before selecting implementation details; this document has not inspected the implemented Studio.

Mandatory repository rules: follow `AGENTS.md`; English everywhere; self-explanatory code without authored comments/Javadoc/TODOs; SOLID, KISS, YAGNI, DRY; modular/hexagonal boundaries; SDD and TDD; no model/assistant attribution in implementation or commits; no new model requirement, database, broker, telemetry or cloud service. The optional product-level LLM configuration is distinct from development-tool attribution and is visible only to the extent described in section 5. Keep the repository private. No publication or merge without explicit permission.

### UX success criteria

- One guided journey with exactly five visible steps: **Import → Connection → Agent → Security → Test**. Export is an action on the completion screen, not a sixth mandatory wizard step. Advanced settings remain inside their relevant step.
- The first screen is an import screen, not a dashboard, YAML editor, workspace inventory, login form for an external service or technical settings page. Local/admin authentication remains enforced where required.
- Default values are meaningful, inferred and editable where appropriate. Ask only for missing data or decisions that require informed authorization. No redundant inputs.
- One obvious primary action per screen; familiar controls; short English labels; no internal DTO names, exception classes, configuration keys or protocol envelopes in the primary flow.
- A real test means a round trip through an enabled protocol and the shared runtime pipeline to a fixture or the authorized original API. No fabricated success or client-side approximation of a backend verification.
- Simplicity never means implicit consent to network access, credential disclosure or endpoint exposure.

## 2. Shared shell and interaction contract

Use the existing React/TypeScript stack and compatible component system. Avoid adding a heavy UI framework solely for this correction. Render a consistent header with API2Agent Studio, optional compact agent name after import, and a visible Mock/Live indicator once selected. Below it, render the five-step progress indicator with exactly the labels above; current step visually distinct, completed steps checked, future steps disabled. Current step is announced to assistive technology. On small screens, retain the step name and `Step n of 5` with compact progress rather than overflowing horizontally.

Desktop: centered content, comfortable max width approximately 760–920 CSS px for forms, optional wider inspection views after completion. Top-to-bottom reading order; 24–32 px section spacing, 12–16 px within grouped controls, 44 px touch targets where feasible. Clear labels above fields; inline error below the relevant field. Use neutral surfaces and one accent color consistent with existing branding. Semantic success/warning/error colors are supported by icon and text, not color alone. No decorative dashboard cards, meaningless metrics, excessive badges, gradients or marketing text in the wizard. JSON, YAML and traces belong in collapsed advanced/details sections. Use short tooltips or a single expandable `Help` link when needed; never show full documentation inline. Provide visible focus, sufficient contrast, semantic labels, keyboard navigation, screen-reader announcements for async results, reduced-motion support and usable layouts at 390, 768 and 1440 px. Use local icons and small SVG illustrations for drop zones, connectivity and result flows only when they help explain what to do. Do not fetch remote images, use stock imagery or substitute screenshots for controls. Essential information remains available in text.

Footer: `Back` (secondary, absent or disabled on first step), `Continue` (primary; on Test use `Run test` and completion actions). Import uses `Import API` as the primary action before import; after success, use `Continue`. No duplicate primary actions. A visible explanation accompanies a disabled action. Preserve valid input when moving backwards; do not retain raw credentials in frontend persistent storage. Completed earlier steps may be revisited; future steps may not bypass validation. No auto-advance past a permission review. Focus the heading on step change and first invalid field on submission. Loading disables duplicate submissions and provides cancellation where feasible. Cancel/reset requires confirmation if work will be lost, and destroys temporary credentials. No permanent localStorage/sessionStorage/IndexedDB persistence for secrets; nonsecret state may be in memory or existing approved workspace mechanisms.

Track a server-side or validated state machine: imported document identity/hash, target environment/mode, selected connection/auth profiles, agent configuration, reviewed policy set, tested operations and report. Backend remains authoritative. Invalidate downstream review/test/export results whenever source, server, credentials, execution mode, protocol, policy, output projection or relevant arguments change. Preserve unrelated edits when safe, but never show stale success as current. On reload, recover only supported nonsecret state; missing temporary credentials require re-entry. No wizard bypass through deep links or direct admin requests. Never accept caller-supplied identity assertions in place of real authentication.

### Canonical layout (wireframes, not pixel-exact artwork)

```text
API2Agent Studio                         [Mock or Live]
(1 Import) — (2 Connection) — (3 Agent) — (4 Security) — (5 Test)

Step heading
One short sentence, only if needed

[Primary fields and choices]
[Conditional fields, only when applicable]
[Inline status / actionable error]
[Advanced settings ▸]                    (optional)

[Back]                                  [Continue]
```

Treat the field inventories and interaction requirements below as mandatory, not as optional design inspiration. Exact short labels should be used unless they conflict with a verified accessibility or protocol requirement; record justified differences.

## 3. Step 1 — Import

Heading: `Import your OpenAPI`. Helper: `Upload a file or enter its URL.`

```text
[ Upload file ]                        [ file icon ]
Drop your OpenAPI file here
JSON or YAML                  [Browse files]
                    or
OpenAPI URL
[ https://api.example.com/v3/api-docs                ]
                                      [Import API]
```

| Field / control | Behavior |
| --- | --- |
| OpenAPI file | Drag/drop and file picker for supported JSON/YAML extensions and actual parsed content. Show filename and replace/remove after selection. |
| OpenAPI URL | Alternative to file; trim, validate and enforce source URL policy server-side. Do not automatically fetch on typing/paste. |
| Import API | Explicit action; securely parse, normalize and analyze using existing backend. No live endpoint execution. |
| Try demo | Subtle secondary action/link loading a bundled synthetic fixture, no network/credentials required. Same wizard, no separate product. |

Only one source active at once; clearly display which one. Optional URL authorization, if implemented, is separate from upstream credentials and only attached to the approved source origin. Do not fetch arbitrary external references, unsafe YAML constructs, oversized payloads or unapproved redirects. Treat descriptions/examples as untrusted text, not HTML or commands. Never expose raw secrets embedded in input documents. No arbitrary host file path input from the browser.

On successful import, replace the empty state with a compact result: API title (from `info.title`), API version, OpenAPI version, filename/source (sanitized), and real counts for discovered, supported, requires configuration and unsupported operations. Show method/path for problematic items and one clear reason per item, details expandable. Distinguish read candidates from writes; GET is not automatically safe. Infer servers, parameter/body schemas, operation IDs, descriptions, auth alternatives/scopes and examples. Do not ask for these again. Warnings must not imply all operations are supported. Invalid specs remain here with readable diagnostics; do not display fabricated counts or proceed with an invalid document. A partial import can continue only with explicit exclusion/review of unsupported operations before exposure. `Continue` requires a successfully parsed import and at least one potentially usable operation.

## 4. Step 2 — Connection

Heading: `Connect to your API`. Helper: `Choose how to test the converted API.`

```text
How do you want to test?
( ) Mock — Try without connecting to your API
( ) Live — Connect to your API

[Only for Live]
API environment        [Sandbox / Development / Staging / Production / Custom]
API base URL           [https://sandbox.example.com/v1]
Authentication         [OAuth 2.0 — Client Credentials v]
Token URL              [https://identity.example.com/token]
Client ID              [customer-agent]
Client Secret          [••••••••]   [Use secret reference]
Scopes (optional)      [customers.read]

[Check connection]     [Connection checked / action required]
[Advanced settings ▸]
```

Default to Mock when the environment is unknown or demo; Live requires a deliberate choice. Mock hides all upstream URL, authentication and secret fields, makes no calls to the original API, token endpoint or model provider, and proceeds using fixture data. Connection status reads `Mock — no external connection`.

For Live, infer candidates from OpenAPI `servers` (including variables, path/operation overrides) and security requirements, including OR alternatives and AND combinations. Present an accessible server selector with friendly labels when multiple exist; editable base URL and server variables only if needed. If omitted or relative, ask for a complete URL. Do not silently select production, override operation servers, assume HTTPS exceptions or assume unspecified auth means public. Ask to confirm environment and approved destination; prefer nonproduction. Production testing requires explicit separate confirmation and reviewed safe operation. Do not support unreviewed alternate origins.

### Authentication field matrix

`Authentication` is inferred from the selected supported security requirement; use a dropdown only if multiple choices or explicit correction is needed. A detected scheme is a suggestion, not proof of permission. Unsupported alternatives are visible with a reason and not selectable for live execution. For an AND requirement, render all required scheme fields only if combined auth is supported; otherwise fail closed and report it. Operation-specific overrides appear in Security as affected-operation warnings with an expandable profile assignment only if supported. Never silently substitute privileged credentials.

| Type | Fields shown (and only these, apart from shared secret controls) |
| --- | --- |
| No authentication | Explicit `This API does not require credentials` confirmation for Live; no credential fields. |
| API Key | `API key`; `Name` and `Location` (Header/Query/Cookie) inferred, editable only where necessary and supported. Warn for query/cookie leakage risks; explicit approval. |
| Bearer Token | `Access token` or its reference. Do not ask for username, client ID or scopes. |
| Basic Authentication | `Username`, `Password` or reference. HTTPS required. |
| OAuth 2.0 — Client Credentials | `Token URL`, `Client ID`, `Client Secret` or reference, `Scopes (optional)` where applicable; required scopes inferred, audience/resource or client authentication method only in Advanced if supported and necessary. |
| OAuth 2.0 — Authorization Code | Show only in advanced unsupported list if unavailable; if already implemented and verified, use actual consent flow, client settings, redirect URI/scopes and token handling, not a fake form. |
| Mutual TLS | Only enabled if already supported and tested; certificate/key/trust references, not unprotected uploads. Otherwise indicate unavailable in this version. |
| Custom / other | Only usable when an actual supported integration exists; otherwise clear unsupported message. |

### Secret entry contract (BYOS)

For secret fields provide a simple default `Enter temporarily` (masked, session-bound, backend memory with expiration, test only) and a secondary `Use secret reference` toggle. Show one mode at a time. Reference mode offers `File / mounted secret` (`file:/run/secrets/...`), `Environment variable` (`env:...`) and only genuinely implemented providers. Vault/Kubernetes/Docker mounted files work through file provider; no Vault installation required. Native external vaults are not advertised as working unless implemented and tested. File roots and references are server-validated, never caller- or OpenAPI-selected. UI sends temporary values directly to protected backend over an approved channel; clears value from frontend form after acceptance; never echoes resolved values, places them in URLs, logs, traces, exports or model context. Masking is not encryption. A `Configured` indicator and `Replace` action replace the secret input after successful submission. Do not retain client-side secret values across navigation. Temporary references cannot be exported as deployable credentials; require a durable reference at export. Username and other sensitive metadata are minimized. Use the existing credential and secret providers, not an independent browser implementation.

`Check connection` may validate configuration, approved network/TLS connectivity and token acquisition where meaningful. It must not invoke a business endpoint silently. Explain scope: e.g. `Token obtained; API permissions not tested yet` or `Credentials configured; access will be checked in Test`. An API key or static token cannot be declared accepted without a real authorized API call. A 404 on an arbitrary base path does not prove credentials invalid. Show inline errors with remediation. `Continue` after valid configuration and explicit destination review; actual operation verification happens in Test. If connectivity cannot be established, offer retry, fix settings or switch to Mock; do not label Live verified. No trust-all TLS, arbitrary redirects or unapproved endpoints. Advanced: existing supported timeout/proxy/custom CA options only, hidden unless requested. Distinguish original API auth from auth of clients accessing the generated service (Security step).

## 5. Step 3 — Agent

Heading: `Configure your agent`. Primary fields:

```text
Agent name              [Ecommerce Agent]
Protocols               [✓] A2A    [✓] MCP
Execution mode
(●) Deterministic — No LLM required
( ) Intelligent — Natural language
( ) Autonomous — Multiple operations
[Conditional model settings only when applicable]
[Advanced settings ▸]
```

- Agent name: inferred from OpenAPI title, editable. Version/description/stable ID inferred and accessible under Advanced; do not require entering them twice. Validate uniqueness or stable mapping using existing runtime rules.
- Protocols: independent checkboxes `A2A — Agent2Agent Protocol` and `MCP — Model Context Protocol`, default both if supported; at least one enabled. Unavailable protocol cannot be selected and explains why. Do not ask transport/version choices unless genuinely necessary; use pinned supported defaults. Show what each does in at most one short helper or tooltip. Deterministic A2A uses the documented structured extension; never market it as universal typed skill invocation or autonomous behavior.
- Execution mode: default Deterministic. No LLM, provider, key, model download, prompt or external inference is needed. `Intelligent` and `Autonomous` restore the original design intent but must be disabled and marked `Not available in this version` if no functional implementation exists. If unsupported, they may be in a compact secondary `Other modes` disclosure rather than crowding the default screen. Do not implement new agentic features as part of this UX fix unless separately approved. The prior v0.1 scope explicitly deferred them. If genuinely implemented, enable only the actual supported modes and display the conditional fields below. Do not create mock settings that appear deployable. Do not add coding-model names or tool attribution; technically necessary product provider names are allowed only for a real, approved optional feature.

Conditional fields for an enabled model-based mode: `Model provider` (local endpoint/Ollama, supported remote providers or compatible endpoint), `Endpoint URL` where needed, `Model` selector populated through approved provider discovery where supported or validated text input, `API key`/reference when required, `System instructions` prefilled from approved API descriptions and editable, and under Advanced `Maximum steps` (autonomous only), `Temperature` and `Timeout` only if implemented. Use actual supported provider defaults; never send upstream API credentials to the model. Check model connectivity/capabilities only with explicit approval; for Mock keep fixture-only no external calls (explain any unavailable model validation). Warn about sending API data to external providers; output policy and execution controls still apply. Incompatible model/provider is an actionable error. Local URL helper explains container networking when needed. `Continue` requires valid name, at least one protocol, available mode and required conditional configuration.

## 6. Step 4 — Security

Heading: `Choose what to expose`. Helper: `Only selected operations can be used.`

```text
[Search operations...]        [Read candidates v]     0 selected
[ ] GET    /products          searchProducts
[ ] GET    /products/{id}     getProduct
[ ] GET    /stock/{id}        checkStock
[🔒] POST   /orders           createOrder
[🔒] DELETE /orders/{id}      cancelOrder

[✓] Only reviewed read operations are allowed
[Response fields ▸]           [Advanced ▸]
                                      [Continue]
```

- Real list derived from imported operations, searchable/filterable by method/tag/status, stable IDs. Show method/path first and short description or ID second. Explain disabled/unsupported operations inline or via tooltip. Distinguish supported, requires configuration, blocked and enabled. Do not display fabricated fixture endpoints for arbitrary documents. Count selection accurately. Pagination/virtualization for large specs must preserve state and keyboard access.
- Initially no real operation authorized. Offer `Select read candidates` as explicit user action for supported GET/HEAD candidates, with review confirmation; no method is automatically trusted safe. The isolated bundled demo may start with the three reviewed fixture reads suggested, but requires confirmation. Write/delete/financial operations blocked by default and excluded from first smoke test. If supported by existing runtime, any enabling of writes requires explicit individual policy and warning, not bulk select. No side-effect operation is invoked automatically. Unsupported operations cannot be selected. If unsupported items exist, require confirmation they are excluded. At least one approved, supported safe read for the standard first-test journey; otherwise provide honest `No safe test operation available` with a path back to Mock/fixture or revise the selection; do not fake a pass.
- Local caller access uses the isolated Studio context. Complete protected access in `Test → Deploy → Deployment settings` for a deployment. Show the public origin, trusted issuer, authorized caller subjects and verification key there. Put provisioned runtime and service identity defaults in the expandable settings. Authorization continues to bind callers to the reviewed service identity and operation scope. Unresolved policy blocks deployment.
- A selected Live read with no upstream authentication must show its own confirmation in Security. A confirmation entered in Connection applies to that operation only. An empty selected OpenAPI security alternative also requires confirmation. Continue stays disabled while any selected anonymous read still needs confirmation.
- Prefill the approved resource path from the effective server and the operation path. Use concrete safe OpenAPI defaults or fixed schema values for path parameters. Require the operator to provide a concrete path for Live when a parameter cannot be inferred. Mock can offer schema-valid synthetic values. Preserve edits when returning to the same destination.
- Response policy: open Response fields for each selected read with selectable fields. Preselect declared projectable fields and keep the grid open while the operator edits the selection. Opaque values, write-only fields and recognizable credential fields are excluded. Explicit operation approval is still required. Show real schema paths, including nested objects and arrays. No raw payload displayed before filtering to unauthorized caller; no secrets/PII in default logs. When projection required or unresolved, fail closed. Reflect projected output schema in generated interfaces. The response selection cannot expand upstream access. Use existing runtime policy, never UI-only enforcement.
- Show a compact security summary (deny by default, reviewed reads, secure credential storage, local/authorized access), no duplicate toggles to weaken enforced rules. `Continue` requires required reviews and viable selected read. Backend validates all selections. Test and export use the exact same policy snapshot.
- Place `Select read candidates` directly above and aligned with the first operation checkbox. Use consistent method badges and method-tinted rows for REST endpoints in Security and Operations, following the Swagger UI method palette.
- Default the labeled switch to on for a Live read whose selected OpenAPI security alternative allows anonymous access. An operator can turn it off, which blocks approval of the selected operation. The explicit read review still applies. An operation that requires credentials cannot use the anonymous switch.

## 7. Step 5 — Test

Heading: `Test your agent`. Helper: `Run a request through your converted API.`

```text
Ecommerce Agent                 [Mock / Live]
A2A + MCP · Deterministic       3 authorized operations
Target: sandbox.example.com/v1  (sanitized)

Operation    [GET /products/{id} — getProduct v]
Protocol     [ A2A | MCP | Both ] (only enabled protocols)
Product ID   [123]               (integer · required)
[Request preview ▸]
                                      [Run test]

Result  [PASS / FAIL / NOT TESTED]  42 ms (actual only)
[Response] [HTTP Trace] [Security]
{ "id": 123, ... }              [Copy]
[Verification details ▸]
[Back]                     [Open Studio] [Export deployment]
```

Agent summary reflects actual current configuration. Select only enabled reviewed safe read operations; default a usable simple read (prefer one with no required parameters or valid examples); editable selector. Protocol choices show only enabled protocols, default Both when both supported; each protocol tested independently with its actual client. REST comparison may be an explicit advanced action if supported, not a substitute for protocol test and not a policy bypass. Generate human-friendly argument forms from normalized schemas: labels, required, types, enum selectors, booleans, numeric constraints, nested objects/arrays, body where allowed, optional parameters collapsed by default. Keep path/query/header/cookie/body distinct, no reserved auth headers or URL input. Use user supplied values first, then OpenAPI examples, defaults, enums, then schema-generated values. Mark synthetic values and ask for real ID when needed (schema-valid does not imply existing record). Never auto-run business discovery to obtain IDs without consent. Invalid input gets inline feedback, no call. Request preview contains actual sanitized protocol envelope and normalized HTTP request in expandable details; do not invent protocol messages.

On explicit `Run test`, validate configuration and current permission server-side. For Live show an inline confirmation with method/path and sanitized destination, especially production. Run actual protocol round trips through discovery and invocation (A2A card + documented extension, MCP initialize/list/call as appropriate to pinned transport); use backend test identity constrained by actual policy, not internal bypass. Mock uses isolated deterministic fixture/synthetic OpenAPI mock upstream, no external traffic, label `Mock` persistently. Run checks applicable to configuration: OpenAPI, config, connection, upstream authentication/authorization as actually evidenced, A2A discovery/invocation, MCP discovery/invocation, input/output schema, policy, optional model connectivity/routing only if applicable and explicitly tested. For multiple protocols distinguish each result; one success cannot stand for both. Do not use blanket HTTP 200 for protocol/business errors. Record actual measured latency and token usage only when known (deterministic can show `No LLM used`). Show `PASS`, `FAIL`, `NOT TESTED`, `NOT APPLICABLE` based on evidence. Do not display unchecked items as passed or use made-up latencies/data. A mocked result cannot validate live connectivity or permissions. A single passing operation does not verify all operations or production readiness.

Result tabs: `Response` (formatted sanitized actual protocol result, copy, upstream status where known), `HTTP Trace` (actual method/path/status/timing and correlation ID, no auth headers/secret-bearing query, raw internal exceptions or personal data), `Security` (actual decisions and denied reason, not a role simulator). Collapsible raw protocol response and verification report; no JSON wall on initial screen. Show precise error and recovery action for invalid spec/parameters, connectivity, TLS, upstream 401, upstream 403, inbound auth failure, 404 missing resource, rate limit, timeout, response mismatch, payload too large, unsupported operation; distinguish failure origins. Retry only by explicit safe test action and within policy. `Run test` may be repeated after correction. Preserve evidence per operation/protocol; configuration/argument changes invalidate affected evidence. No automatic writes or retries of side-effect actions.

Completion: `Test passed` describes the selected operation and protocol results. The verification report lists only the configured mode, including any remaining untested or failed combinations. Export requires a pass for every approved operation and enabled protocol in that mode. Live export uses the existing SPEC-008 validation and package format, including protected access, durable secret references and reviewed destinations. Mock export of an imported API provides a deployment template with the sanitized review and operator instructions, labeled as synthetic and not Live verified. The bundled demo and sandbox POST selections remain ineligible. Display the current blocker with the export action.

Show the selected REST operation, protocol mapping and downstream client on the same screen. Group the local download, A2A connection and deployment actions by use. Copy or download a runnable A2A example with the approved request and the required extension. Credentials are supplied by the caller when running the example.

After a transport interruption, Studio may repeat evidence invalidation and protocol discovery. It may read the authenticated session to recover a local listener address or the result for the exact read attempt. When the result is absent, only the same read attempt ID may be resubmitted, and the server permits at most one invocation for it. If the session is unavailable after bounded recovery, the error names the interrupted step. Sandbox POST retains its separate confirmation and unknown-outcome rules.

## 8. After the wizard — Studio inspection

Do not replace the first-run wizard with the inspection workspace. Once configured, provide a simple workspace: compact navigation `Overview`, `Operations`, `A2A Agent Card` (if enabled), `MCP Tools` (if enabled), `Playground`, `Security`, `Deployments`, `Verification` or existing equivalent labels. Defer advanced dashboards, historic observability, diff and multi-API management unless already working; retain existing useful features without introducing wizard complexity.

Operations view: original method/path, mapped operation ID, enabled/blocked/unsupported status, protocols, search/filter, click to inspect. Show before/after mapping, actual input/output schema, examples, A2A skill and extension requirements, MCP tool and typed schema, permission and diagnostics. Show the actual A2A Agent Card and authenticated projected operation catalog as distinct inspection sections, with raw JSON available for each. Actual generated MCP tools can be viewed and copied. Display the endpoints returned by the verification runtime. Playground reuses Test forms and real protocol execution, response/trace/security panes and current policy; safe selection and explicit confirmation for live. Do not duplicate execution or authorization logic. Allow return to wizard via `Edit configuration`; changes invalidate prior verification as appropriate. Production runtime disables Studio and administrative APIs by default as existing architecture requires.

## 9. Canonical example and fixtures

Use the original synthetic e-commerce example for design review and browser tests, not as hardcoded application output. Fixture paths: GET `/products` (`searchProducts`), GET `/products/{id}` (`getProduct`, integer ID example 123), GET `/stock/{id}` (`checkStock`), POST `/orders` (`createOrder`), DELETE `/orders/{id}` (`cancelOrder`). Fixture agent name `Ecommerce Agent`, both protocols, deterministic, three reviewed reads, two writes blocked. Fixture response can be `{ "id": 123, "name": "Example product", "price": 799, "currency": "EUR" }` served by the actual fixture. Live fixture test uses WireMock or equivalent local test server with real authentication and distinguishable response. Add a second unrelated API fixture with different operations, auth and nested schemas to prove data-driven behavior. Include unsupported operations, no-auth and protected variants. No production customer data or real credentials in fixtures/screenshots.

## 10. Mandatory acceptance criteria and traceability

Every UX criterion must map to an executable automated test where feasible and recorded manual visual evidence where necessary. Reuse existing browser runner; if absent, add a narrowly scoped Playwright or equivalent browser test setup with justified dependencies. Tests exercise actual frontend/backend integration, not only component snapshots or mocked success. Use a disposable local environment and isolated fixtures. Capture screenshots from the actual running UI (not design mockups), redact secrets and identify commit/build/viewport. Do not claim a test passed if it was not run.

| ID | Given / When / Then | Evidence |
| --- | --- | --- |
| UX-01 | New workspace opens → exactly five steps in order, Import first, no mandatory advanced configuration. | Browser test + screenshot |
| UX-02 | Valid JSON/YAML file or approved URL → real counts, inferred title/version/server/auth; invalid import remains in Import with error. | File and URL integration tests |
| UX-03 | Unrelated spec imported → its own operations and fields replace demo; unsupported mappings visible, unselectable and explicitly excluded. | Second fixture browser test |
| UX-04 | Mock chosen → connection/auth fields hidden; no external API/token/model traffic and Mock always visible. | Network assertion + screenshot |
| UX-05 | Live selected → inferred URL and auth, editable missing fields; production requires explicit review; no silent API business call. | Browser + network test |
| UX-06 | Each auth type selected → only correct fields appear; invalid/unsupported combination cannot advance as configured. | Parameterized browser tests |
| UX-07 | Temporary secret submitted or file/env ref chosen → masked, no browser persistence/echo, logs/export/card/tools clean; expiration/reset invalidates. | Security integration + browser test |
| UX-08 | Client Credentials configured → actual token acquisition against fixture, token destination approved; no permission claim before upstream invocation. | Integration + screenshot |
| UX-09 | Default Agent → inferred name, deterministic, both supported protocols, no model settings; disabling both blocks progression. | Browser test |
| UX-10 | Unsupported intelligent/autonomous mode → cannot be enabled; if available, correct conditional fields and real validation, no fake capability. | Capability-based test |
| UX-11 | Security step → explicit review, stable searchable IDs, read candidate selection, writes blocked, unsupported cannot be authorized. | Browser + upstream zero-call test |
| UX-12 | Protected service uses shared credential → unauthorized principal denied before HTTP; unresolved identity policy blocks export. | Negative integration test |
| UX-13 | Response projection configured → only allowed nested fields returned and advertised; no secret exposure. | Integration test |
| UX-14 | Missing/invalid arguments → correct schema-driven forms/errors, zero upstream calls; synthetic values labeled. | Browser + request count |
| UX-15 | Run Mock through both protocols → real discovery/invocation to fixture, independent result, no external traffic. | End-to-end test |
| UX-16 | Run authorized Live read through both protocols → real authenticated HTTP call and actual response/status; sanitized trace/security evidence. | End-to-end fixture test |
| UX-17 | Simulated upstream 401/403/404/429/timeout/schema mismatch or one protocol fails → accurate failure and recovery, no false overall success. | Parameterized integration/browser tests |
| UX-18 | Back/Continue, invalid edits or reload → valid nonsecret choices retained as supported, secret not persisted, stale results invalidated; no bypass of required steps. | Browser/state tests |
| UX-19 | Completion → Open Studio, correct card/tools/operations/Playground; deployment export excludes secrets and blocks unresolved prerequisites. | Browser + export tests |
| UX-20 | Keyboard and screen reader flow, narrow and desktop viewports → accessible progress, labels, focus, errors, no horizontal overflow or inaccessible actions. | Accessibility scan + manual check |
| UX-21 | Start production profile → Studio/admin unavailable by default, protocol security unchanged. | Runtime integration test |
| UX-22 | Fresh user runs bundled demo from documented command → reaches a real mock result without account, external credentials, model or YAML editing. | Clean-environment quickstart + visual evidence |
| UX-23 | Imported malicious references, arbitrary destinations, protected headers or unsafe HTML → blocked/sanitized through existing security pipeline; no network leak. | Negative tests |
| UX-24 | Change any connection, policy, mode or source after passing test → invalidated relevant report and export readiness; no stale success. | Browser + backend tests |

UX-01–11, 14–18, 20, 22, 24 refine SPEC-007/R1 and AC1; UX-13, 14, 16, 19 refine R2/AC2; UX-04, 08, 14–17, 22 refine R3/AC3; UX-05–07, 11–13, 18–19, 21, 23–24 refine R4/AC4. Map all to SPEC-009 release evidence without marking previous criteria complete solely from unit tests. Do not weaken existing test expectations.

## 11. Implementation and review plan

1. Inspect actual branch, working tree, existing specs/ADRs, Studio routes/components/state, backend APIs, tests, supported auth modes and runtime capability matrix. Record exact discrepancies against this contract, including screenshots of the current wizard if runnable. Preserve existing uncommitted changes. Identify dependencies and existing tests to reuse. If SPEC-009 is unmerged, choose a maintainer-approved base that includes completed SPEC-007/008 without overwriting ongoing hardening work.
2. Add this revision to the feature branch, link it from SPEC-007/spec.md and `docs/STUDIO_UX.md`, refine plan/tasks and acceptance traceability, add the release dependency to SPEC-009 and update development status. Treat maintainer's explicit request for this correction as scope authorization; do not mark implementation or additional features approved without evidence. If actual contracts or security constraints conflict, record the discrepancy and request decision only for the affected material scope change; continue unaffected work. Do not silently downgrade UX requirements or widen model/delegation scope.
3. Create annotated wireframes or local visual fixtures for the five screens and conditional authentication states, then failing browser tests for core journey and safety. Refactor existing UI shell/state and reuse backend; do not rewrite working runtime unnecessarily. Implement steps in order, ensure backend policy and validation paths remain shared. Add minimal backend changes only for missing capabilities required by approved scope; document contract changes. Use TDD and atomic commits.
4. Run relevant unit/integration/browser/protocol/security tests, full existing regression gates, build, lint/type checks and applicable accessibility checks. Verify from a clean installation using bundled demo and a protected live fixture. Collect real screenshots at desktop/mobile sizes for all five steps, at least one alternate auth scheme, Mock, Live result and a failure state. Record command/output, test IDs, result, relevant commit and known gaps. No screenshots containing raw credentials. Use repository-approved evidence location or CI artifacts; do not commit transient build outputs.
5. Update README quickstart, Studio docs, SPEC-007 traceability, DEVELOPMENT_STATUS and SPEC-009 release gate. Provide a visual review to maintainer before declaring UX accepted. If browser cannot be launched or a required test cannot run, report blocked/not tested; do not replace evidence with mockups or claim completion. Release gate remains closed until mandatory tests and maintainer visual approval.

### Git and delivery

Use local repository identity `Adriano Sousa <adriano.dssousa@gmail.com>` for author and committer as already required in AGENTS.md; verify before and after each commit. Suggested branch `feature/007-studio-ux-alignment`, or compatible unique feature branch from approved base. No direct main commits, force push, existing history rewrite, assistant/model co-author branding or global Git configuration changes. Respect required attribution and legal notices. Use small Conventional Commits (`docs(spec): define studio ux corrective contract`, `test(studio): cover guided setup`, `fix(studio): align connection form`, etc.). No push, merge, PR creation or release unless explicitly authorized. Keep repository private. Report actual branch, commit hashes, changed files, tests and open issues. If identity cannot be enforced, do not commit and report the blocker.

### Definition of done

The five-step flow works from a fresh install; all supported fields/conditions and safe defaults match this contract; unsupported capabilities are honestly identified; Mock/Live are distinct and independently verified; no credential leakage or policy bypass; actual generated interfaces and results inspectable; deployment export appropriately gated; regressions pass; real screenshots reviewed and approved by maintainer; SPEC-007 and SPEC-009 evidence updated. A visually appealing layout alone, a green unit test suite alone, or a simulated success card is not sufficient. No release completion until these gates are met.
## Approved sandbox POST profile

The individually provisioned [sandbox POST profile](sandbox-post-plan.md) extends UX-11 and Live confirmation. Bulk read selection, the production runtime, the default smoke test and deployment export retain the reviewed read profile. Studio requires a separate explicit confirmation for every single-protocol POST attempt.
