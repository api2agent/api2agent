# SPEC-007 — Studio wizard and verification

[Studio UX corrective contract](ux-contract.md) governs the guided wizard and visual acceptance for the release candidate.

Status: Verified locally, awaiting maintainer acceptance
Approval: Studio implementation requested by the maintainer.
Dependencies: SPEC-002 through SPEC-006

## Scope and value
Local embedded visual setup, operation inspection, mock/live testing; no multi-tenant console.

## Requirements

| ID | Requirement |
| --- | --- |
| SPEC-007/R1 | Implement import, connection, agent mode/protocol, permissions and verification steps; infer fields where possible. |
| SPEC-007/R2 | Show endpoints, mapping, generated card/tools, typed argument form, sanitized results and trace. |
| SPEC-007/R3 | Execute real mock fixtures, explicitly authorized live reads and individually confirmed Live Sandbox POSTs using protocol clients. Record a per-operation verification report. |
| SPEC-007/R4 | Protect temporary secrets, admin endpoints and browser data; production Studio disabled by default. |
| SPEC-007/R5 | Gate the Studio Pro project bundle behind a fixed £5 Stripe payment for the exact selection. Automatically request a full refund if Studio cannot prepare the first paid download. |

## Acceptance criteria

| ID | Requirement | Given / When / Then |
| --- | --- | --- |
| SPEC-007/AC1 | SPEC-007/R1 | Given supported spec, when wizard completed, then configuration produced with only missing fields requested and unapproved operations blocked. |
| SPEC-007/AC2 | SPEC-007/R2 | Given selected operation, when inspecting protocols, then displayed schemas and request mapping match actual runtime. |
| SPEC-007/AC3 | SPEC-007/R3 | Given demo fixture or explicitly selected sandbox, when verified, then actual independent round trip is recorded with MOCK/LIVE status and untested operations distinguished. |
| SPEC-007/AC4 | SPEC-007/R4 | Given temporary secret and runtime profile, when browser storage/export/admin endpoints inspected, then secret absent and production admin inaccessible. |
| SPEC-007/AC5 | SPEC-007/R3, R4 | Given a transient connection interruption during Test, retry only the safe preparation or resume the same read attempt. Clear previous evidence before execution. If connectivity does not return within the recovery window, identify the interrupted step and stop before starting another protocol. |
| SPEC-007/AC6 | SPEC-007/R1, R4 | An unapproved import URL, an approved source resolving outside its reviewed peers and an imported Swagger 2.0 document receive distinct guidance. Each leaves the current workspace intact. An unapproved URL or peer is refused before download. |
| SPEC-007/AC7 | SPEC-007/R2, R3, R4 | A provisioned Bearer-authenticated JSON POST can be reviewed and verified in a Live Sandbox. Each confirmation permits one protocol and one attempt. Replays, missing credentials or approval, out-of-scope paths and other environments cause zero upstream requests. The report exposes only the reviewed `ok` boolean. |
| SPEC-007/AC8 | SPEC-007/R3, R4 | The report includes only the selected mode. Export requires a pass for every approved operation and enabled protocol in that mode. Live produces the validated deployment ZIP. Mock produces a deployment template marked as synthetic. Changing mode clears the previous evidence. |
| SPEC-007/AC9 | SPEC-007/R4, SPEC-008/R4 | A rejected Live export identifies the invalid Protected service field when the package validator can classify the failure. The browser receives fixed guidance without supplied values and the operator can correct the field and retry with the same verification evidence. |
| SPEC-007/AC10 | SPEC-007/R2, R3, R4 | An approved anonymous Live read can start a loopback HTTPS agent from Studio or the portable ZIP. A separate authenticated A2A client can discover and invoke the reviewed operation with the same projection. |
| SPEC-007/AC11 | SPEC-007/R4 | A CSRF-protected request prepares the complete local archive. The browser downloads it as a native attachment in the same authenticated session and origin. Each prepared archive can be retrieved once and is discarded when replaced or when its session ends. Packaging and repeat downloads preserve the review and verification results and make no upstream calls. |
| SPEC-007/AC12 | SPEC-007/R2, R3, R4 | When a Windows x64 runtime template is installed beside the CLI, Download agent saves one portable executable with its Java runtime. Opening it presents a local test window without extraction by the user, a terminal or separate Java installation. The operator selects an approved operation and protocol and explicitly runs the test against the reviewed request. The portable ZIP offers the same window through its launch scripts when Java 25 is available. Startup and download make no upstream calls. |
| SPEC-007/AC13 | SPEC-007/R1, R2, R3, R4 | Test presents the reviewed REST-to-agent mapping and actions to run locally, connect a client and deploy. The A2A connection shows the active local Agent Card or the configured production URL, and provides a runnable example for the selected approved read without embedding credentials. Deployment inputs can be completed in place after verification. A pinned operator-provisioned runtime image prefills the image field. The release validator and verification requirements still apply. |
| SPEC-007/AC14 | SPEC-007/R1, R2, R4 | If the connection drops during Mock or Live read verification or local startup, Studio reconciles the result with the current session. A read attempt ID permits at most one protocol invocation in that session. An identical submission may recover the current result. An expired or changed result cannot cause re-execution. A distinct read attempt still requires the operator's test action. Sandbox POST retains its separate confirmation and unknown-outcome behavior. |
| SPEC-007/AC15 | SPEC-007/R3, R4 | The executable CLI archive serves authenticated Studio HTTP requests. An approved Mock read discovers its MCP tool and A2A operation from the packaged protocol providers and passes a separate invocation over each protocol. Maven verifies this flow using the nested dependencies from the archive. |
| SPEC-007/AC16 | SPEC-007/R5 | The centered primary action states the price and whether all or selected operations are included. The server returns the ZIP only for a confirmed matching payment with no refund. An incomplete or mismatched payment never releases a ZIP or triggers a refund. |
| SPEC-007/AC17 | SPEC-007/R5 | A server-side archive preparation failure after matching payment marks the order for refund and requests the full 500 GBP pence once. Retries reconcile the existing refund. A completed refund blocks export. A browser or network interruption can retry with the same payment. A failure preparing a repeat download preserves the original delivery. |
| SPEC-007/AC18 | SPEC-007/R1, R4, R5 | A CLI launch establishes the local administrator session before leaving the converter. Reloading the converter or returning from Studio preserves access while the session is active. Studio and the checkout return page provide direct links to the converter. A browser without an active session or launch link cannot access Studio administration. |
| SPEC-007/AC19 | SPEC-007/R5 | After a successful hosted Checkout redirect, the original Studio tab matches the returned Checkout Session, verifies the payment on the server and initiates one ZIP download automatically. The checkout tab closes when delivery begins. Cancelled, unrelated and unpaid sessions cannot trigger a download. A manual retry uses the saved payment when the return cannot reach the original tab. |
| SPEC-007/AC20 | SPEC-007/R5 | Each payment permits three ZIP downloads in total for its original OpenAPI document, source origin, operation selection, protocol and language. The server authorizes each download and rejects a fourth before building another archive. Restarting Studio or changing a browser session preserves the limit. A different configuration requires its own paid checkout. |
| SPEC-007/AC21 | SPEC-007/R4, R5 | An explicit hosted project service accepts a visitor's import and operation selection in an isolated, expiring session. Only the configured HTTPS origin can submit changes. Expose the project checkout, download and payment return pages. Deny administrator, execution, credentials and deployment routes. Require a live Stripe credential before serving production. Preserve AC19 and AC20. |

## Contracts and constraints
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

## Open decisions and validation
Build accessible UI with React/TypeScript, no fake live result; test backend and browser integration.

## Evidence
The [Studio guide](usage.md) documents the local launcher, approved sandbox provisioning and reproducible Live and browser checks. `StudioHttpTest`, `StudioProtocolRuntimeTest` and the React model tests cover the read workflows. The [sandbox POST plan](sandbox-post-plan.md) maps the sandbox controls to their acceptance checks.
