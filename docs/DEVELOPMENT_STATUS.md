# Development status

As of 1 December 2026, the foundation, local OpenAPI conversion, REST executor, security module, MCP adapter, A2A adapter, Studio and CLI deployment have implementation evidence.

| Spec | Status | Evidence |
| --- | --- | --- |
| SPEC-001 Foundation | In Progress | Local build, boundary checks, compatibility tests and HTTP fixture verified. Hosted CI and maintainer acceptance pending. |
| SPEC-002 Conversion | Verified locally | Local compatibility, diagnostics and export verified. Hosted CI and maintainer acceptance pending. |
| SPEC-003 Execution | Verified locally | [Execution contract](specs/003-rest-execution/execution-contract.md) and [acceptance evidence](specs/003-rest-execution/tasks.md). Maintainer acceptance and hosted CI pending. |
| SPEC-004 Security | Verified locally | [Runtime contract](specs/004-security/runtime-contract.md), [acceptance checks](specs/004-security/tasks.md) and local Keycloak evidence. Maintainer acceptance and hosted CI pending. |
| SPEC-005 MCP | Verified locally | [Protocol contract](specs/005-mcp-adapter/protocol-contract.md) and [independent client and conformance evidence](specs/005-mcp-adapter/interoperability.md). Maintainer acceptance pending. |
| SPEC-006 A2A | Verified locally | [Versioned extension](extensions/structured-invocation/v1.md) and [independent client and TCK results](specs/006-a2a-adapter/interoperability.md). Maintainer acceptance pending. |
| SPEC-007 Studio and verification | Local review | [Guided setup verification](specs/007-studio-verification/ux-evidence.md). Maintainer visual acceptance and hosted CI pending. |
| SPEC-008 CLI and deployment | Verified locally | [Package and Compose verification](specs/008-deployment-cli/tasks.md). Maintainer acceptance and hosted CI pending. |
| SPEC-009 Release hardening | Local candidate verified | [Candidate rebuilt with the guided Studio and publication gates](specs/009-release-hardening/candidate-evidence.md#candidate-with-guided-studio). |
| SPEC-010 Quick converter | Verified locally | [Native A2A and MCP examples](#native-quick-converter-examples-on-6-december-2026). Maintainer acceptance pending. |

## Foundation verification on 28 November 2026

The baseline is `c6b7079` on `feature/000-project-blueprint`. The implementation is `277c557` on `feature/001-foundation`. Both commits have the repository-local author and committer required by AGENTS.md.

| Command or check | Result |
| --- | --- |
| `.\mvnw.cmd -B -ntp clean verify` | The three-project reactor passed on Windows. Five tests ran, with zero failures, errors or skips. Java 25.0.2 and Temurin 25.0.5.1+2 were exercised. |
| `git clone --local --single-branch --branch feature/001-foundation` followed by `.\mvnw.cmd -B -ntp "-Dmaven.repo.local=$repo" clean verify` | A clean local clone at `277c557` and a new Maven repository passed all five tests. The variable points to an empty directory outside the checkout. |
| `./mvnw -o -B -ntp "-Dmaven.repo.local=$repo" clean verify` | The POSIX wrapper also passed all five tests under Git Bash on Windows with the populated cache and offline dependency resolution. |
| `mvn -o -f <probe>/api2agent-core/pom.xml validate` | The isolated negative control failed with an Enforcer banned-dependency error for Spring Boot 4.2.0 in compile scope. The corresponding test-scope control passed. |
| `actionlint .github/workflows/verify.yml` | actionlint 1.7.12 passed. The Git index records the Unix wrapper as executable. |
| `mvnw.cmd -B -ntp -pl api2agent-tests org.apache.maven.plugins:maven-dependency-plugin:3.9.0:tree -DoutputType=json -DoutputFile=target/tree.json` | The resolved graph contains 68 external Maven coordinates. An OSV batch query for these exact coordinates and versions returned zero known findings on the verification date. This scope excludes build plugins, CI actions and the JDK. |
| `mvnw.cmd -B -ntp -pl api2agent-tests org.codehaus.mojo:license-maven-plugin:2.7.0:add-third-party -Dlicense.includedScopes=test` | Produced an inventory of the 68 verification dependencies. See the [matrix and license review](specs/001-foundation/plan.md). |
| `git diff --cached --check`, `gitleaks dir . --redact` and a staged-diff scan with `gitleaks stdin --redact` | Whitespace and secret checks passed for the baseline and foundation changes. Gitleaks 8.30.1 reported zero leaks in the scans. |

The build exercises the SDKs in process. Independent MCP/A2A clients, production authentication and deployment remain scheduled for their own specifications. The maintainer reviews the integrated changes on local `develop`. The first hosted CI result remains pending before acceptance. The next implementation item at this milestone was the first local OpenAPI conversion.

## First local conversion on 28 November 2026

Implementation `91c1b27` on `feature/002-local-openapi-conversion` adds the immutable core model and a library converter for a single reviewed input shape. The [contract and golden output](specs/002-openapi-conversion/plan.md) specify canonical bytes, hash, default serialization, filesystem assumptions and unsupported inputs.

- The baseline offline wrapper build passed five foundation tests. The first conversion test run failed at compilation on the missing converter.
- Two regression tests then failed on legacy YAML boolean coercion and parent traversal. Both passed after the reader changes.
- `.\mvnw.cmd -o -B -ntp clean verify` passed 11 conversion tests and five foundation tests, with zero failures, errors or skips. The loopback reference target observed zero requests.
- `.\mvnw.cmd -o -B -ntp -pl api2agent-openapi -am org.apache.maven.plugins:maven-dependency-plugin:3.9.0:tree -Dscope=runtime` verified the adapter dependency graph. Jackson core, databind and YAML are 2.21.8, Jackson annotations is 2.21 and SnakeYAML is 2.7. The OSV batch query for those five external coordinates returned zero known findings. The core remains dependency-free at runtime.
- `git diff --cached --check` and `git diff --cached | gitleaks stdin --redact --no-banner` passed for the implementation. Hosted CI and maintainer acceptance remain pending.

The second conversion increment expands compatibility and introduces reviewed artifact export.

## Catalog conversion and export on 28 November 2026

Implementation `25c1225` on `feature/002-openapi-conversion` adds the version 2 catalog, diagnostics and reviewed artifact export. The first conversion API and golden hash have regression coverage.

- `.\mvnw.cmd -o -B -ntp -pl api2agent-openapi -am test` first failed to compile because the catalog API was absent. A later regression test failed on a JSON body assigned to HEAD. The converter now enforces bodyless responses for HEAD, 204, 205 and 304.
- `.\mvnw.cmd -o -B -ntp clean verify` passed 20 conversion tests and five foundation tests with zero failures, errors or skips. The new external-reference test observed zero requests. Catalog tests also verify configuration rejection, partial export consent, scoped security selections and reproducible bytes and hashes.
- `jdeps --print-module-deps api2agent-core/target/api2agent-core-0.1.0-SNAPSHOT.jar` reported only `java.base`. The conversion dependency set is unchanged, and an OSV batch query for its five external runtime coordinates reported zero known findings.
- `git diff --cached --check` and `git diff --cached | gitleaks stdin --redact --no-banner` passed. The maintainer reviews the integrated changes on `develop`. Hosted CI and acceptance remain pending.

The [compatibility matrix](OPENAPI_COMPATIBILITY.md) defines the supported subset. The artifact requires downstream runtime policy review.

## Execution contract on 28 November 2026

The contract branch `feature/003-execution-security-contract` starts at `65bf37c`. Its [decision table](specs/003-rest-execution/execution-contract.md#decision-table) defines expected secret lookups, HTTP request counts and results for AC1 through AC4. The client API review identified a direct-connection design. Peer binding and credential ordering still require integration tests.

The baseline command `.\mvnw.cmd -o -B -ntp clean verify` passed all 25 existing tests locally with zero failures, errors or skips. This increment changes documentation only. The next executor work item starts with failing fixture tests for the approved read and the zero-request denials. Concrete security providers remain in SPEC-004.

## Isolated REST executor on 28 November 2026

The executor branch `feature/003-rest-execution` starts at `69635fb`. The new module consumes the reviewed version 2 artifact and executes a bounded read against loopback HTTP or HTTPS. The acceptance cases observe requests and credential access independently. The OpenAPI exporter retains decimal precision when removing schema defaults.

- `.\mvnw.cmd -o -B -ntp -pl api2agent-rest -am test` initially failed at test compilation because the executor was absent. The first authorized read and zero-request denial test passed after implementation.
- `.\mvnw.cmd -o -B -ntp "-Dmaven.compiler.showDeprecation=true" clean verify` passed 20 conversion, 12 execution and five foundation tests with zero failures, errors or skips. The execution suite covers the [decision table](specs/003-rest-execution/execution-contract.md#decision-table), both schema dialects and cancellation while a credential callback is active.
- `.\mvnw.cmd -o -B -ntp -pl api2agent-rest -am org.apache.maven.plugins:maven-dependency-plugin:3.9.0:tree -Dscope=runtime` resolved the runtime graph. An OSV batch query reported zero known findings across 13 external Maven coordinates. `jdeps --print-module-deps api2agent-core/target/api2agent-core-0.1.0-SNAPSHOT.jar` reported only `java.base`.
- Local staged checks use `git diff --cached --check` and `git diff --cached | gitleaks stdin --redact --no-banner`. Maintainer acceptance and hosted CI remain pending.

SPEC-004 owns the concrete authentication and credential providers, external destination enforcement and production audit integration. The isolated executor only connects to loopback and delivers sanitized audit events through a bounded queue.

## Security runtime on 29 November 2026

The security branch `feature/004-security` starts at `6e235fa`. The production assembly uses provisioned JWT trust, explicit service identity and resource grants, reference-based credentials, separate reviewed business and token routes, and sanitized audit output. The local administration guard checks listener, peer, origin, authenticated session and CSRF. Studio adapter wiring and content rendering remain in SPEC-007.

- Focused tests initially failed for missing transport and authentication classes, an unreviewed tenant argument and an upstream routing override header. The controls now reject the denied cases. Tests cover exact peer binding, token and business redirect isolation, output redaction, protected browser sessions, token cache expiry and mounted file boundaries.
- `.\mvnw.cmd -o -B -ntp clean verify` passed 20 conversion, 16 REST, 22 security and five foundation tests with zero failures, errors or skips.
- The opt-in [Keycloak test](specs/004-security/keycloak-fixture.md) verified a signed access token from Keycloak 26.7.3. It accepted the configured audience and rejected a different audience. The default reactor remains offline and uses deterministic signed fixtures.
- The pinned runtime dependency graph was resolved with `.\mvnw.cmd -o -B -ntp -pl api2agent-security -am org.apache.maven.plugins:maven-dependency-plugin:3.9.0:tree -Dscope=runtime`. The OSV batch query reported zero known findings across 37 coordinates in the security module graph. Staged changes passed the whitespace and Gitleaks checks.

Use trusted writers for the mounted roots and their ancestors, independent runtime egress policy and a reviewed TLS trust store. The next protocol item is SPEC-005 after approval. The isolated tests leave deployment-specific egress and identity configuration for environment verification.

## MCP contract on 29 November 2026

The contract branch `feature/005-mcp-contract` starts at `f9a5131`. Inspection with `jar tf` and `javap` confirmed the stateless servlet transport, per-request tool callbacks and list filter in the local 2.2.0 SDK. The baseline wrapper build `.\mvnw.cmd -o -B -ntp clean verify` passed 63 existing tests.

Python jsonschema 4.26.0 validated ten [reference exchanges](specs/005-mcp-adapter/reference-2025-11-25.json) using the request, result and envelope definitions of the [official revision schema](https://raw.githubusercontent.com/modelcontextprotocol/modelcontextprotocol/2025-11-25/schema/2025-11-25/schema.json), SHA-256 `1ffe4c5577974012f5fa02af14ea88df4b7146679df1abaaad497c8d9230ca8a`. Draft 2020-12 checks also verified the sample tool schemas, the invalid argument case, projected successful outputs and their text equivalents. The adapter increment must demonstrate the HTTP exchanges, filtering, call counts and independent client round trip specified in the [acceptance handoff](specs/005-mcp-adapter/protocol-contract.md#adapter-acceptance-handoff).

## MCP adapter on 29 November 2026

The adapter branch `feature/005-mcp-adapter` starts at `359c87c`. The Spring Boot servlet registration uses the official SDK stateless server for MCP revision `2025-11-25`. Discovery checks for an applicable reviewed grant. Every invocation reuses the security and REST execution pipeline, including response projection.

- The wire acceptance tests initially failed to compile because the endpoint was absent. The targeted command `.\mvnw.cmd -o -B -ntp -pl api2agent-mcp -am test -Dtest=McpEndpointTest -Dsurefire.failIfNoSpecifiedTests=false` then exercised the HTTP and policy cases against the implementation.
- The full reactor command `.\mvnw.cmd -o -B -ntp clean verify` passed 69 tests with zero failures, errors or skips.
- [Independent client and conformance evidence](specs/005-mcp-adapter/interoperability.md) records the verified client versions, digest, projected results, security outcomes, counts and scenario exclusions.
- The dependency tree command `.\mvnw.cmd -o -B -ntp -pl api2agent-mcp -am org.apache.maven.plugins:maven-dependency-plugin:3.9.0:tree -Dscope=runtime` resolved successfully. The OSV batch query reported no known findings across 43 external coordinates in the adapter runtime graph. Staged whitespace and Gitleaks checks passed.

The deployment-level gates remain with the production runtime and selected identity provider. The next item is the A2A adapter in SPEC-006, subject to individual approval.

## A2A contract on 29 November 2026

The contract branch `feature/006-a2a-contract` starts at `74f8487`. The maintainer confirmed control of the extension namespace and approved its v1 URI. The [profile](extensions/structured-invocation/v1.md) specifies public discovery, per-caller catalog filtering, JSON-RPC invocation, immediate responses and bounded errors.

- Two contract tests first failed on the missing reference file. The completed `.\mvnw.cmd -o -B -ntp -pl api2agent-tests test -Dtest=A2aContractTest` run passed three checks covering the pinned SDK message types, the JSON-RPC reader and the reference input and output schemas.
- `.\mvnw.cmd -o -B -ntp clean verify` passed 72 tests across the reactor. The checks use existing pinned test dependencies.
- The next increment implements the HTTP adapter and runs independent A2A client and conformance tests. The [implementation plan](specs/006-a2a-adapter/plan.md) records the required failure cases and outbound counters.

## A2A adapter on 29 November 2026

The adapter branch `feature/006-a2a-adapter` starts at `700b6b8`. Its Spring Boot registration serves the public Agent Card, caller-filtered catalog and A2A 1.0 JSON-RPC binding. SDK payload processing preserves immediate A2A messages. The shared pipeline performs authorization, REST execution and sanitized audit. MCP and A2A reuse the same bounded upload listener and read schemas.

- The HTTP tests failed first on the missing adapter. A separate regression test captured the direct-message failure with `returnImmediately` before the fix. The targeted command `.\mvnw.cmd -o -B -ntp -pl api2agent-a2a,api2agent-mcp -am test -Dtest=A2aHttpTest,McpEndpointTest -Dsurefire.failIfNoSpecifiedTests=false` covers both registrations.
- `.\mvnw.cmd -o -B -ntp clean verify` passed 78 tests with zero failures, errors or skips. Staged whitespace and Gitleaks checks passed.
- The [independent client and TCK results](specs/006-a2a-adapter/interoperability.md) record versions, selected scenarios, exclusions, artifact digest and upstream counters.
- `.\mvnw.cmd -o -B -ntp -pl api2agent-a2a -am org.apache.maven.plugins:maven-dependency-plugin:3.9.0:tree -Dscope=runtime` resolved the runtime dependencies. The OSV batch query reported zero known findings across 54 external coordinates.

Production TLS and identity-provider verification remain deployment gates. The next specification is SPEC-007, subject to individual approval.

## Studio and verification on 30 November 2026

The Studio branch `feature/007-studio-verification` starts at `aff0047`. The separate loopback launcher serves a React wizard that imports an OpenAPI document, reviews exact read permissions, inspects the active protocol contracts and verifies approved calls with a synthetic REST fixture or a provisioned HTTPS sandbox. The configuration export is canonical and excludes temporary credentials.

- The first focused Maven run failed at test compilation because the Studio launcher was absent. The full reactor command `.\mvnw.cmd -B -ntp clean verify` passed 83 JVM tests and six TypeScript tests with zero failures, errors or skips and built the executable archive.
- The opt-in `StudioLiveFixture` checked a real HTTPS call through the authorized pipeline, explicit Live confirmation, scoped API key placement and redaction of a reflected temporary credential.
- The independent Chromium run exercised the complete mock wizard over MCP and A2A, protocol discovery, response projection, configuration download, desktop and mobile layout, transient browser state and sign-out. The browser made no off-origin requests.
- `.\mvnw.cmd -o -B -ntp -pl api2agent-studio -am org.apache.maven.plugins:maven-dependency-plugin:3.9.0:tree -Dscope=runtime` resolved the runtime graph. An OSV batch query reported zero known findings across 60 external Maven coordinates. `npm audit --json` reported zero findings for the Studio frontend lockfile.
- The workflow passed `actionlint` 1.7.12. The staged change passed Git whitespace checks and a Gitleaks 8.30.1 secret scan.

The [local Studio guide](specs/007-studio-verification/usage.md) covers launching the archive, provisioning HTTPS access and reproducing the independent browser and sandbox checks. Hosted CI and maintainer acceptance remain pending.

## CLI and portable deployment on 30 November 2026

The branch `feature/008-deployment-cli` starts at `30e1358`. The executable CLI launches the existing Studio with the demo fixture, validates operator settings and exports reproducible deployments from an approved review. The production composition registers just MCP, A2A and health, uses separate protocol JWT audiences and validates scoped mounted credentials before binding its listener.

- The first focused Maven compilation failed on the missing CLI classes. The regressions cover an unauthorized artifact field with recomputed hashes and a malformed Basic credential file. `DeploymentPackageTest` checks deterministic file bytes, startup preflight, CLI exit codes and the dual-protocol demo. `DeploymentRuntimeTest` checks the production listener, exact grants, pinned literal peers and audience isolation.
- `.\mvnw.cmd -B -ntp clean verify` passed 95 JVM tests and six TypeScript tests with zero failures, errors or skips. The CI workflow passed `actionlint` 1.7.12. Staged whitespace and the Gitleaks 8.30.1 scan passed.
- `java -jar api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar demo --check --json` returned `DEMO_VERIFIED`. The independent Chromium Mock wizard and opt-in local HTTPS Studio fixture also passed.
- The deployment exercise used the exported Compose configuration on Linux amd64, rootless Podman 5.8.1 server and Docker Compose 2.40.3. Both independent protocol SDKs invoked the real HTTPS fixture without compiling Java on the deployment host. Across ten successful upstream HTTPS reads, each used the mounted credential and excluded caller authorization. Missing credentials and altered package bytes stopped startup. The container ran with a read-only root, UID/GID 10001, dropped Linux capabilities, no new privileges and resource limits. The production listener served no Studio endpoint.

The [operator guide](specs/008-deployment-cli/usage.md) documents the CLI, private mounts, trust boundaries and container verification commands. SPEC-009 records candidate results and publication gates.

## Studio guided setup on 30 November 2026

The branch `feature/007-studio-ux-alignment` starts at `88e1c59`. The five-step wizard uses local visual cues, one primary action per step, projected protocol results and a separate inspection workspace. The `studio` CLI command supplies the deployment ZIP exporter. Import and Live routes require separately provisioned destinations. Changing connection or protocol choices revokes the corresponding review and test evidence.

- The clean Windows reactor passed 103 JVM tests, including the opt-in HTTPS and browser fixtures, and six TypeScript tests. The ZIP comparison confirmed the same file bytes as the CLI export. Staged whitespace and Gitleaks checks passed.
- The independent Chromium test exercised Mock and Live over MCP and A2A. The synthetic HTTPS fixture observed two approved spec imports, four explicitly confirmed business reads and one OAuth token check. Two successful reads supplied projected responses and two deliberately missing resources returned HTTP 404. A separate YAML source replaced the earlier catalog and exposed only its own read candidates.
- The browser checked keyboard entry, heading focus, layouts at 390, 768 and 1440 CSS pixels and no persistent browser storage or off-origin browser requests. axe-core 4.11.1 reported zero violations across 11 inspected screens within the configured WCAG rules.

The [UX verification matrix](specs/007-studio-verification/ux-evidence.md) records the replay commands and the remaining manual and browser coverage. Maintainer visual acceptance remains a publication gate.

## Studio test recovery on 30 November 2026

The `feature/007-studio-test-recovery` branch starts at `1a42508`. A connection error during verification now stops the current run. An explicit retry removes stale results for the selected operation before issuing a new invocation. Live requests still require fresh confirmation.

- The uninterrupted local demo passed in Chromium. Injecting a connection reset on the first protocol request reproduced the reported message and showed that the browser sent the second protocol request. A separate reset while invalidating previous results prevented the next attempt from running. The cause of the originally reported interruption remains unconfirmed.
- `.\mvnw.cmd -o -B -ntp clean verify '-Dtest=*Test,StudioBrowserFixture,StudioLiveFixture' '-Dstudio.browser.live=true' '-Dsurefire.failIfNoSpecifiedTests=false'` with a fresh `studio.browser.directory` passed 103 JVM and six TypeScript tests. Chromium passed both interruption regressions and the real Mock and Live round trips over MCP and A2A. The executable launcher returned `DEMO_VERIFIED` for `demo --check --json`.

## Studio import diagnostics on 30 November 2026

The `feature/007-studio-import-diagnostics` branch starts at `3f69baf`. Studio distinguishes unapproved URLs from unsupported document versions and leaves the current source intact after either rejection. The URL approval check still runs before outbound access.

- The focused `StudioCorrectiveContractTest` run first failed on both diagnostics because each rejection returned `REVIEW_REQUIRED`. A separate single-read Petstore OpenAPI 3.0 example passed Mock over both protocols with an empty outbound destination policy. Public Petstore operations were not invoked.
- `.\mvnw.cmd -o -B -ntp clean verify '-Dtest=*Test,StudioBrowserFixture,StudioLiveFixture' '-Dstudio.browser.live=true' '-Dsurefire.failIfNoSpecifiedTests=false'` with a fresh `studio.browser.directory` passed 104 JVM and six TypeScript tests. Chromium verified both new messages, approved HTTPS URL import, and the Mock and Live verification flows.

## Common OpenAPI constraints on 30 November 2026

The maintainer approved SPEC-002/AC5 for the `feature/002-format-and-constant-schema` branch from `40669fc`. The catalog preserves the three supported string formats and OpenAPI 3.1 constants. Validators assert the constraints before dispatch and on the raw response. Composite response constants stay out of projected protocol schemas so they cannot disclose hidden literal fields.

- The targeted `CatalogConversionTest` run first rejected a valid formatted read with `UNSUPPORTED_OPERATION`. The regression checks canonical export and explicit rejection of unknown formats and untyped schemas.
- Reimporting the public `nordbye.it` OpenAPI document found seven operations, five supported and two unsupported. All five supported operations returned HTTP 200 in Live through both MCP and A2A. `GET /api/v1/openapi.json` declares an array without `items`. `POST /api/v1/echo` declares a schema without an explicit type and remains outside the Studio read profile.
- `.\mvnw.cmd -o -B -ntp clean verify '-Dtest=*Test,StudioBrowserFixture,StudioLiveFixture' '-Dstudio.browser.live=true' '-Dsurefire.failIfNoSpecifiedTests=false'` with a fresh `studio.browser.directory` passed 107 JVM and six TypeScript tests. Chromium verified the import compatibility details and the existing Mock and Live workflow. The executor tests exercised invalid input and response formats, constant mismatch and projection of private fields. Dependency manifests were unchanged.

## OpenAPI compatibility and Studio sandbox POST on 1 December 2026

The `feature/002-unconstrained-json-schema` branch adds explicit empty schemas and OpenAPI 3.1 arrays with omitted items. The `feature/007-sandbox-post` branch adds an operator-provisioned, individually confirmed Live Sandbox POST. Default deployments retain their read-only policy.

- The public `nordbye.it` OpenAPI document imported with six supported operations, one requiring configuration and zero unsupported. `GET /api/v1/openapi.json` returned HTTP 200 over Live MCP and A2A. Projection returned the selected typed field and withheld the opaque array. The public POST was not invoked.
- The dedicated Studio POST test initially rejected the `sandboxPosts` configuration field. It now verifies reviewed destination and path, explicit Live Sandbox selection, per-operation approval and blocked exports.
- `.\mvnw.cmd -o -B -ntp clean verify '-Dtest=*Test,StudioBrowserFixture,StudioLiveFixture,StudioSandboxPostFixture' '-Dstudio.browser.live=true' '-Dsurefire.failIfNoSpecifiedTests=false'` with fresh `studio.browser.directory` and `studio.post.browser.directory` paths passed 129 JVM and 12 TypeScript tests. Both Chromium workflows passed. The private HTTPS fixture received one Bearer-authenticated request per separately confirmed protocol. The direct tests also verified rejection of replays and unreviewed calls, omitted body versus JSON null, and projection of the boolean `ok` only. Dependency manifests were unchanged.

The [Studio guide](specs/007-studio-verification/usage.md#verify-an-authorized-sandbox-post) covers operator configuration and test reproduction. Maintainer acceptance and hosted CI remain pending.

## Live read authentication review on 1 December 2026

The `feature/007-security-no-auth-confirmation` branch adds a confirmation in Security for each selected Live read using no upstream authentication. Connection and Security use the same test for an anonymous alternative, and the backend still requires explicit confirmation in each review.

- Chromium reproduced the disabled Continue button for `getHealth` with no confirmation control. The regression checks that the operation confirmed in Connection remains checked and that both an operation without a security declaration and an explicit empty alternative need their own confirmation before navigation to Test.
- `.\mvnw.cmd -o -B -ntp clean verify '-Dtest=*Test,StudioBrowserFixture,StudioLiveFixture,StudioSandboxPostFixture' '-Dstudio.browser.live=true' '-Dsurefire.failIfNoSpecifiedTests=false'` with fresh `studio.browser.directory` and `studio.post.browser.directory` paths passed 129 JVM and 12 TypeScript tests. Both Chromium workflows passed. Dependency manifests were unchanged.
- Chromium imported the public Nordbye document through the packaged Studio and reached Test with all six reads selected, including an explicit `getHealth` confirmation. No business operation was invoked during this check.

## Mode-specific Studio deployment verification on 1 December 2026

The `feature/007-mode-specific-deployment` branch limits verification results to the selected mode. Export checks every reviewed operation and enabled protocol. Live uses the existing package validator. Mock exports a template containing the sanitized review and instructions marked as synthetic.

- The targeted `StudioCorrectiveContractTest,StudioHttpTest` run initially exposed duplicate report entries for both modes. The regression checks incomplete operation and protocol coverage, revalidation after a single-protocol invalidation, rejection of an invocation in the other mode, and clearing evidence on a mode change.
- `.\mvnw.cmd -o -B -ntp clean verify '-Dtest=*Test,StudioBrowserFixture,StudioLiveFixture,StudioSandboxPostFixture' '-Dstudio.browser.live=true' '-Dsurefire.failIfNoSpecifiedTests=false'` with fresh `studio.browser.directory` and `studio.post.browser.directory` paths passed 130 JVM and 12 TypeScript tests. Chromium verified Live export after completing Protected service without repeating the tests, Mock template export after separate MCP and A2A runs, and the sandbox POST export restriction. Accessibility checks passed across 12 screens. Dependency manifests were unchanged.
- Chromium imported the Nordbye OpenAPI document and selected `getHealth` and `getOpenapi`. Live-only runs returned HTTP 200 on both protocols for both operations. The real CLI exporter produced the seven-file deployment ZIP and `doctor --json` returned `PACKAGE_READY` for the unpacked files using synthetic operator settings.

## Protected service export diagnostics on 1 December 2026

The `feature/007-deployment-field-diagnostics` branch gives the CLI and Studio fixed field guidance for rejected Live export inputs. Export validation and package format are unchanged.

- The targeted `DeploymentPackageTest#identifiesInvalidProtectedServiceFieldsWithoutEchoingTheirValues` run initially returned generic configuration guidance for an origin containing a path. The regression now checks all six Protected service fields and credential references at the package validator and Studio adapter boundaries.
- `.\mvnw.cmd -o -B -ntp clean verify '-Dtest=*Test,StudioBrowserFixture,StudioLiveFixture,StudioSandboxPostFixture' '-Dstudio.browser.live=true' '-Dsurefire.failIfNoSpecifiedTests=false'` with fresh `studio.browser.directory` and `studio.post.browser.directory` paths passed 131 JVM and 12 TypeScript tests. Chromium verified a sanitized image digest error and successful export after correcting the field without repeating the Live tests. Both browser workflows and accessibility checks across 12 screens passed. Dependency manifests were unchanged.

## Executable local agent on 1 December 2026

The `feature/007-local-agent` branch adds a runnable local agent and portable ZIP for approved anonymous Live reads. The listeners reuse the reviewed authorization pipeline and advertise their actual loopback HTTPS endpoints. Temporary connection credentials are separate from the archive and expire within the owning session.

- The new protocol listener test initially failed to compile because the local launcher was absent. The HTTPS check later verified discovery, successful invocation and rejection of invalid callers and unreviewed resources.
- The clean reactor verification with opt-in Studio fixtures passed 132 JVM and 12 TypeScript tests during the implementation. Both Chromium workflows and the 12-screen accessibility run passed.
- Chromium imported the Nordbye OpenAPI document, approved `getHealth`, started the local agent, received the projected `{"status":"ok"}` body through A2A and downloaded the portable ZIP. A separate CLI process launched the extracted JAR. Another process verified the Agent Card and made the same successful A2A call.

## Security defaults and Agent Card results on 1 December 2026

The `feature/007-review-defaults-agent-card` branch prefills concrete paths from the reviewed OpenAPI server and parameter defaults. Mock can use synthetic paths when no default is declared. Live requires a concrete reviewed path. Selectable response fields start checked and the response grid stays open while a selection changes.

The Agent Card view highlights the advertised interface, capabilities, caller authentication and authenticated operation catalog. With an active local agent it displays the actual endpoint. The current operation's latest projected A2A response appears alongside the contracts.

- Chromium reproduced the closed response field grid in the baseline. Frontend regression tests covered safe path defaults, exact response pointers and Mock samples scoped to Mock. The integrated browser regression first failed on the missing latest-result section.
- `.\mvnw.cmd -o -B -ntp verify '-Dtest=*Test,StudioBrowserFixture,StudioLiveFixture,StudioSandboxPostFixture' '-Dstudio.browser.live=true' '-Dsurefire.failIfNoSpecifiedTests=false'` with fresh `studio.browser.directory` and `studio.post.browser.directory` paths passed 132 JVM and 20 TypeScript tests. Chromium verified the integrated wizard and sandbox POST workflow. Accessibility checks passed across 13 screens. Dependency manifests were unchanged.

## OpenAPI source peer diagnostics on 2 December 2026

The `feature/007-import-peer-diagnostics` branch identifies an approved source that resolves outside its reviewed peers and preserves the existing workspace. The outbound policy continues to reject the DNS answer before opening a connection.

- The targeted `StudioCorrectiveContractTest#explainsImportPeerMismatchAndPreservesCurrentState` test initially received `REVIEW_REQUIRED`. It now receives `IMPORT_PEERS_CHANGED` without exposing peer addresses.
- `.\mvnw.cmd -o -B -ntp verify` passed 130 JVM and 20 TypeScript tests. Dependency manifests were unchanged.
- Chromium against Studio assets and classes from the executable JAR displayed the specific diagnostic with the previous operator configuration. The reviewed public example imported with the updated configuration and reported seven discovered operations, six supported and one requiring setup.

## Local agent ZIP transfer recovery on 2 December 2026

The `feature/007-local-agent-download` branch prepares the complete ZIP before returning its length and body. A browser interruption while reading the body triggers one retry. The review and verification results remain available during that Studio session.

- Chromium reproduced the reported `Failed to fetch` by cutting the loopback connection after the first ZIP response bytes. The two frontend regressions initially returned that raw error. The HTTP regression initially received a partial archive with status 200 after a simulated generation error.
- `.\mvnw.cmd -o -B -ntp verify` passed 131 JVM and 22 frontend tests. The change adds no dependencies.
- Chromium verified the public example using MCP and A2A, interrupted the first ZIP transfer and observed automatic recovery with one click. The download kept both passing results and issued no additional verification requests.

## Native local ZIP download and credential switch on 2 December 2026

Studio prepares the package with an authenticated, CSRF-protected POST and hands the complete ZIP to the browser as a one-time attachment. Same-origin checks and the Studio session protect retrieval. The anonymous Live operation confirmation in Security now uses a keyboard-accessible switch.

- The frontend regression initially received a blob URL. The HTTP regression initially received a ZIP from the POST. The corrected HTTP flow rejects unprepared, cross-origin, unauthenticated and repeated retrieval and preserves the reviewed state.
- `.\mvnw.cmd -o -B -ntp verify '-Dtest=*Test,StudioLiveFixture,StudioSandboxPostFixture' '-Dsurefire.failIfNoSpecifiedTests=false'` passed 133 JVM and 22 frontend tests. The independent Chromium wizard verified keyboard and mouse toggle behavior, including the Continue gate, and passed accessibility checks on 13 screens. Dependencies were unchanged.
- Chromium downloaded the complete public example as a native attachment with JavaScript ZIP body reads deliberately disabled. Both Live checks remained passed, and the download issued no new verification requests.

## Standalone Windows agent and local test window on 2 December 2026

The `feature/007-double-click-agent` branch adds a self-contained executable for Windows x64 when the runtime template is installed beside the CLI. The portable ZIP opens the same desktop window using Java 25. Both formats use the approved resource, parameter profile, destination and projection through the existing protocol runtime.

- `WindowsAgentPackageTest` initially failed to compile because the package writer did not exist. The test verifies the launcher and reviewed payload boundaries. The REST regression verifies that a reviewed path and fixed profile can produce invocation arguments without calling the upstream.
- `.\mvnw.cmd -o -B -ntp verify` passed 132 JVM and 22 frontend tests. The dependency manifests were unchanged.
- `python scripts/build_windows_agent.py <distribution-directory>` produced the Windows x64 template with the linked runtime. Chromium downloaded the public example executable. The Windows window opened from its bundled runtime, A2A and MCP returned HTTP 200 on the reviewed health operation, and closing the window removed the private working directory.
- Local Windows executables are unsigned. Native macOS and Linux packages require platform-specific builds and verification.

## Agent delivery in Studio on 2 December 2026

The `feature/007-agent-delivery-studio` branch adds a single delivery area showing the reviewed REST-to-agent mapping and the local, client and deployment actions. The dark theme applies throughout the Studio. Deployment settings can be completed in place, and the launcher accepts a pinned runtime reference for reuse across imports.

- The independent client tests first failed on the missing sample generator. The Compose regression first failed because the anonymous package still required a host secret directory.
- `.\mvnw.cmd -o -B -ntp verify` passed 132 JVM and 24 frontend tests. The browser reactor with opt-in Studio fixtures exercised Mock, Live, deployment field recovery and sandbox POST. Chromium accessibility checks passed across 14 screens. Dependency manifests were unchanged.
- Chromium copied and downloaded the Node.js example for the public health operation. A separate Node.js process used it to invoke the local A2A agent and obtained HTTP 200 without embedding the temporary token in the script. The executable download remained available.
- Studio and the CLI exported the anonymous review with synthetic deployment settings. `docker-compose config --format json` resolved the package with one read-only mount and no host secret path. `doctor --json` returned `PACKAGE_READY` without a secret directory. A production deployment still requires a trusted runtime image and caller configuration.

## Security operation list and Studio response recovery on 3 December 2026

The `feature/007-security-operation-list-and-recovery` branch applies method colors to mapped operations in Security and Operations, aligns read selection with the first checkbox and defaults the anonymous Live switch for eligible reads. Studio recovers recorded read outcomes and local startup state after an interrupted response.

- Chromium initially reproduced the alignment failure on the prior implementation. The updated browser checks verify alignment at 390 and 1440 CSS pixels, method colors, anonymous defaults, explicit read review and the absence of the switch on a protected operation.
- The browser drops the response to a completed Mock and Live verification and resumes from the exact recorded attempt. The fixture checks the Live call count. It also drops the response after starting a real local HTTPS listener, then simulates a busy session and verifies that Studio recovers the address with a single startup. An interruption before verification reaches Studio still requires an explicit retry. The sandbox POST checks preserve separate consent and invocation counts.
- `.\mvnw.cmd -o -B -ntp verify` with `StudioBrowserFixture`, `StudioLiveFixture` and `StudioSandboxPostFixture` passed 135 JVM and 24 frontend tests. The browser suites passed with accessibility checks on 14 screens. `npm audit --omit=dev --audit-level=moderate` reported zero findings and dependency manifests were unchanged.
- The source of the interruption in the reported browser session remains unconfirmed. Maintainer visual acceptance and hosted CI remain pending.

## Run Test recovery across transient disconnects on 5 December 2026

The `feature/007-reliable-run-test` branch adds bounded recovery to evidence invalidation, protocol discovery and read verification. The Studio server accepts at most one execution per read attempt ID in a session. An identical submission returns its recorded result while that evidence is current. The session rejects reuse with changed arguments or protocol, or after invalidation. An exhausted recovery identifies the interrupted phase.

- `StudioHttpTest` reproduced duplicate execution for the same attempt before the change. The regression verifies the original response is returned and that a changed or invalidated attempt cannot run again.
- Chromium drops a request before Mock verification reaches the server, drops an invalidation request, repeats a completed Live request and loses its response, and disconnects throughout one preparation. The browser recovers from transient faults within the same click and reports persistent interruption without stale evidence. The Live fixture counts upstream requests. The Sandbox POST browser test drops the reply and verifies that the separately confirmed request is sent only once.
- `.\mvnw.cmd -o -B -ntp verify` with `StudioBrowserFixture`, `StudioLiveFixture` and `StudioSandboxPostFixture` passed 136 JVM and 24 frontend tests. The browser suites passed with accessibility checks on 14 screens. `npm audit --omit=dev --audit-level=moderate` reported zero findings and dependency manifests were unchanged.
- The cause of the recurring interruption in the originally reported Chrome session has not been captured. Maintainer verification on that session remains pending.

## Packaged Studio protocol discovery on 5 December 2026

The `f19949c` executable CLI archive completed Studio login, review and evidence invalidation, then closed the `/studio/api/inspect` connection without HTTP headers. An isolated Java Flight Recorder capture identified a `ServiceConfigurationError` when MCP looked for its JSON Schema validator provider. The Studio servlet context inherited Tomcat's default parent loader, which could not discover providers in the executable archive's nested libraries. The servlet context now uses the Studio application loader as its parent.

- `./mvnw verify` runs `PackagedStudioIT` after the executable archive is built. The test failed on the original connection interruption and passed with the loader correction. It uses the packaged application over loopback HTTP for login, a synthetic review, MCP tool and A2A catalog discovery, and separate successful invocations.
- `.\mvnw.cmd -o -B -ntp verify` with the opt-in Studio fixtures passed 136 regular JVM tests, the packaged Studio integration test, and 24 frontend tests on Windows. The Chromium Mock, Live and Sandbox POST suites passed, including accessibility checks on 14 screens. The runtime dependencies were unchanged.

## Quick converter home on 5 December 2026

The Studio launcher opens the local quick converter with a synthetic OpenAPI example. Text or file input produces a downloadable Python, Java or Node.js launcher for one protocol. The output scopes eligible anonymous reads to one HTTPS destination and leaves Live inactive until the operator supplies approved peers. Studio Pro opens the authenticated Studio workflow. Commercial access remains outside this implementation.

- The new Studio HTTP test first returned 404 for the homepage. Its regression verifies same-origin conversion, a fixed reviewed path under a server prefix, exclusion of writes and protected reads, a safe response projection and no administrator session side effect. CLI tests reject altered reviews, duplicate peers and loopback upstreams and start only the selected protocol.
- `.\mvnw.cmd -o -B -ntp verify` with the Studio browser fixtures passed 139 JVM tests including packaged verification, and 24 frontend tests. Chromium verified JSON editing, YAML upload, the selected protocol, copy, downloads in all three languages and the Studio Pro handoff. Accessibility checks passed on 15 screens.
- An independent HTTPS client discovered the expected A2A operation after running the browser-downloaded Python and Java launchers, and the expected MCP tool after running the Node.js launcher. The launchers used the packaged CLI and a synthetic destination. `npm audit --omit=dev --audit-level=moderate` reported zero findings and runtime dependency manifests were unchanged.

## Converter visuals and additional A2A languages on 5 December 2026

The hero groups OpenAPI and Swagger on the left and A2A and MCP on the right. The secondary language selector offers Go, C#/.NET and Rust only while A2A is selected. The main Python, Java and Node.js choices still cover both protocols.

- Chromium verified the revised hero and footer, the secondary selector, all three downloads and the fallback to Python when switching to MCP. The full verification ran 139 JVM tests, 24 frontend tests and Chromium accessibility checks on 15 screens.
- Go 1.25.1, .NET SDK 10.0.404 and Rust 1.91.1 compiled and ran the browser-downloaded launchers. An independent HTTPS client discovered the expected operation from each packaged A2A agent. The existing packaged runtime supplies the protocol behavior for each launcher.

## Standalone Java A2A conversion on 5 December 2026

The quick converter defaults to A2A with Java. Its preview and Maven ZIP contain a Spring controller with official A2A SDK types for the Agent Card and HTTP+JSON message exchange. Generated skills and REST calls identify the converted OpenAPI operations. The project listens on loopback and covers anonymous GET and HEAD with optional integer path templates. The other language and protocol choices are labeled as launchers.

- `mvn -o verify` passed 139 JVM tests, including the packaged Studio integration test, and 24 frontend tests. The native conversion tests first failed before the new output format was implemented. The final tests cover the Customer specification, the Java source and ZIP contract, rejected inputs and destinations, and response projection.
- Chromium verified the Java default, source preview and clipboard, ZIP download, launcher selection and Studio Pro navigation. The downloaded Customer project built with `mvn -o package` independently of the converter. A local REST fixture verified the Agent Card, both JSON media types, `GET /customers/1`, the status-only default and opt-in JSON output. Tests rejected an invalid argument, a fractional value that rounds to an integer, an unsupported version and a redirect. A second downloaded project verified scalar response types and field selection.
- Apache HttpClient, Spring Boot, Tomcat and the A2A SDK versions were exercised by the standalone build. An OSV batch query across the 57 runtime Maven coordinates and `npm audit --omit=dev --audit-level=moderate` reported zero findings. Gitleaks and the staged whitespace check passed.

## Native quick converter examples on 6 December 2026

The homepage generates a short native example for one selected operation. A2A supports Java, Python, Node.js, Go, C# and Rust. MCP supports Java, Python and Node.js. The project includes the previewed source, dependency manifests, helpers, run instructions and a sample protocol request. Anonymous GET and HEAD are eligible within the request and response policy in [SPEC-010](specs/010-quick-converter-home/spec.md).

- The nine-target generation test initially failed because the conversion route rejected the language and operation fields. `mvn -o -B -ntp verify` passed the reactor and 24 frontend tests. The focused run with `NativeJavaConversionTest,StudioBrowserFixture` also covered C# string escaping and the browser interruption regression.
- Chromium verified the selected operation, language and protocol, clipboard contents, project downloads, recovery from a failed conversion and navigation to Studio Pro. The packaged browser fixture passed the Mock and Live workflow and accessibility checks on 15 screens.
- Unpacked projects ran independently against a synthetic REST service. Six Agent Cards and three MCP tool lists exposed `getCustomer`, accepted integer input and reached `GET /customers/1`. The client checks rejected unexpected origins and invalid path arguments. The Java and Node.js MCP projects also rejected fractional arguments that round to integers in binary floating point.
- The resolved Java, Python and Go packages returned zero OSV findings after updating the Go network and crypto dependencies. The Studio and generated Node.js projects passed `npm audit --omit=dev --audit-level=moderate`. NuGet reported no vulnerabilities for the C# project. The Rust graph includes the SDK's `chrono` dependency, which has an informational unmaintained notice ([RUSTSEC-2026-0543](https://rustsec.org/advisories/RUSTSEC-2026-0543.html)). Review it when the SDK publishes its next update.

## Quick converter compatibility details on 6 December 2026

The Petstore OpenAPI 3.0 document imported successfully and produced no eligible operations. Its remote HTTP destination was rejected. With HTTPS supplied, the order read still requires a mixed JSON and XML response contract and a bounded integer argument. The converter shows the first applicable reason per excluded operation and opens the list when no code is available. The destination, media type, authentication and argument policies are unchanged.

- The synthetic order regression originally received a generic unsupported-mapping message. It checks distinct HTTP and response media messages for A2A and MCP, with no generated project in both cases.
- A local Studio session inspected the supplied document using both protocol selections. The original, HTTPS-only and JSON-response probes confirmed the destination, media type and integer bounds reasons in sequence. No upstream calls were made.
- `mvn -o -B -ntp verify` with `StudioBrowserFixture` ran 143 JVM and 24 frontend tests. Chromium verified the automatically expanded reasons and passed accessibility checks on 15 screens.

## Petstore native examples on 6 December 2026

The maintainer approved generation for HTTP and HTTPS sources, JSON negotiation and inclusive integer path bounds in SPEC-010. The homepage selects the declared JSON success response, ignores XML serialization metadata for that schema, and carries the accepted path range into the generated example. Existing Java format, launcher and Studio Pro destination policies remain in force. Generated projects require both explicit opt-in and pinned public IPv4 peers for remote HTTP. The connection is unencrypted and intended for public data.

- The native regression initially returned no mapping for the HTTP fixture. The expanded tests cover decimal representations of integer bounds, JSON success with an XML alternative and XML-only errors, and a valid request sample for a range whose minimum exceeds one. A2A supports decimal strings for signed 64-bit path values outside the safe JSON integer range. MCP advertises numeric arguments.
- The supplied Petstore document generated `getOrderById` for all nine homepage targets with its original HTTP server and with an HTTPS server. Both generated Java projects passed loopback wire tests for IDs 1 and 10, rejected out-of-range arguments before dispatch, requested JSON and projected the declared fields. Synthetic protocol and startup checks also passed for Python, Node.js, Go, Rust and C#.
- The Chromium fixture verified generation and run instructions for the HTTP case, rejection of an XML-only success contract and the Studio Pro handoff. Accessibility checks passed on 15 screens. No live Petstore request was made. Dependency manifests were unchanged.

## Relative servers in the quick converter on 6 December 2026

The supplied Petstore 3 document declares `/api/v3` as its server path. The homepage prompts for the API origin and retains that prefix in the generated project. The explicit JSON success contract enables the order read. The default response is excluded from the generated status mapping. An untyped read with a default response remains ineligible.

- The relative server regression failed before the origin prompt was implemented. The focused `NativeJavaConversionTest` run and packaged Studio integration passed after the change. The tests cover missing and invalid origins, ambiguous relative paths, existing absolute destinations and an ineligible logout operation.
- Chromium imported the supplied document on a narrow screen, rejected an origin with an extra path, and downloaded A2A Java and MCP Python projects for `GET /api/v3/store/order/{orderId}` after the origin was entered. The converter made no outbound requests. Dependency manifests were unchanged.

## Paste-only conversion on 7 December 2026

The previous JAR reproduced a disabled download when the official Petstore 3 JSON was pasted without an API origin. The homepage now builds and downloads a native example immediately. Runtime configuration supplies the origin for the declared `/api/v3` prefix. A fixed origin supplied during conversion takes precedence.

- The new regression first failed against the earlier behavior. `mvn -o -B -ntp verify` with `StudioBrowserFixture` ran 145 JVM and 24 frontend tests. The packaged Studio integration exercises A2A and MCP generation without an origin. Chromium verified clipboard-style paste and project download at a narrow viewport using the official Petstore 3 document and an empty origin.
- Native runtime checks covered missing and invalid origins, fixed-origin precedence, path preservation and the existing network controls against synthetic loopback services. The generator made no requests to Petstore endpoints. Dependency manifests were unchanged.

## Petstore operation coverage on 7 December 2026

The maintainer approved protected reads using a configured header API key over HTTPS. The homepage reports every HTTP operation and the specific reason when an operation is excluded. It now generates examples for bounded string path segments and declared int32 response maps. Protected A2A examples require a separate caller bearer token before discovery or invocation. Protected MCP examples use the local stdio connection. Credentials are supplied at runtime.

- The new coverage test failed before the parameter and authentication changes. `mvn -o -B -ntp verify` passes with the added tests for full operation reporting, protected alternatives and rejection of an unsupported combined requirement. The Studio type check, production build, 24 frontend tests and npm runtime dependency audit passed.
- The official Petstore 3 JSON produced 19 operations in all nine generator targets. Four were available and 15 were excluded. Chromium verified the counts and exclusion details at a narrow viewport and downloaded example projects for user lookup and inventory. The excluded operations comprised 11 writes, two OAuth-only searches and two session operations.
- Native verification used synthetic services and credentials. It covered string path rejection, int32 map projection, caller authentication and HTTPS with pinned peers. No Petstore operations were called. Rust enabled the raw JSON feature of its existing pinned JSON parser to filter map values without floating-point rounding.

## Single-checkout development workflow on 7 December 2026

The maintainer approved using one checkout on `develop`. Start each feature branch in that checkout, merge it into `develop` after local checks, verify the integrated result and delete the local feature branch.

- Removed 11 linked worktrees and pruned one stale registration. A verified local archive preserves 30 uncommitted files from six worktrees.
- Confirmed all 55 existing feature branch tips were reachable from `develop` with `git for-each-ref --merged=develop` before deleting the branches using `git branch -d`.


## Full Petstore native examples on 8 December 2026

SPEC-010 now generates one native example for each selected operation, including writes, query arrays, JSON request objects and arrays, raw binary uploads, and session operations. Projects require explicit opt-in for sensitive operations. The README documents inert credential settings, separate A2A caller authentication, and HTTPS for remote sensitive operations. Studio Pro and the legacy launcher retain their reviewed execution policies.

- The new regression first produced zero available operations for its synthetic fixture. The final `mvn -o -B -ntp verify` passed 147 JVM and 24 frontend tests, including the packaged Studio integration. The production frontend build, `npm audit --omit=dev --audit-level=moderate`, `git diff --cached --check`, and the staged Gitleaks scan passed.
- The official Petstore 3.0.4 document generated 171 projects, covering all 19 operations in nine protocol and language combinations. Chromium showed 19 available and zero excluded, previewed a Java A2A binary upload and a Python MCP OAuth read, and downloaded both projects. Conversion made no source API calls.
- Local native wire checks exercised representative JSON and binary writes, query serialization, argument validation, authorization and response projection. Java A2A and Java MCP exercised generated Petstore projects against a loopback service. Rust wire checks used `rustc` with precompiled dependencies after the local Cargo GNU linker configuration failed. No live Petstore operation was invoked.


## Converter access and additional MCP targets on 14 December 2026

The homepage preserves the selected language across protocol changes. Go, C#/.NET and Rust now generate native MCP servers over stdio. The 56 px navigation includes a GitHub Star link when `API2AGENT_GITHUB_PUBLIC=true`. The footer reopens the cookie preference. Relative servers use `AGENT_UPSTREAM_ORIGIN` at runtime.

- The quick conversion quota runs before body parsing and returns HTTP 429 and `Retry-After` on exhaustion. Tests cover the burst, refill and consumer response. A regression for nested sample expansion first failed, then passed with a bounded sample budget and fallback for optional input.
- `mvn -o -B -ntp verify` passed 150 JVM tests and 24 frontend tests. A focused `verify` rerun covered the final optional-sample cases and the packaged Studio integration. Chromium verified both Star settings, cookie persistence, the compact header, relative-server generation, the three MCP downloads, recovery from HTTP 429, and hostile metadata rendered as text. The Petstore matrix generated 228 projects across twelve protocol and language combinations.
- Native stdio tests used local synthetic upstreams for Go, C#/.NET and Rust. The frontend dependency audit found zero vulnerabilities. The staged secret scan found no secrets. Its only initial match was a public OAuth module checksum in `go.sum`, verified against the Go checksum database.

## Studio Pro checkout and export refunds on 15 December 2026

SPEC-007/AC16–AC17 cover the primary £5 checkout action and paid project delivery. The button distinguishes all operations from a subset and opens Stripe in a separate tab. Stripe confirms the exact purchase before Studio prepares the archive. A failure preparing the first paid archive requests a full refund. Stripe metadata and the refund record let an interrupted request resume without a duplicate refund. A previously prepared project can be retrieved again with the original payment.

- `mvn -o -B -ntp verify` with `ProjectCheckoutTest,StudioCorrectiveContractTest,QuickOperationCoverageTest,HomepageSettingsTest` and `surefire.failIfNoSpecifiedTests=false` verifies the paid ZIP, payment amount and selection checks, refund recovery, and repeat downloads with a simulated Stripe provider. The runtime npm dependency audit found zero vulnerabilities.
- An independent Chromium run verified the centered primary action, separate checkout tab, blocked unpaid download and exact contents of the paid Petstore ZIP after one of 19 operations was deselected. The staged Gitleaks scan found no secrets.
- Provider activation requires a valid secret key from the Api2Agent sandbox. No Stripe payment or refund was submitted during development verification.

## Stripe sandbox verification on 16 December 2026

The first sandbox request identified an incompatible Checkout Session parameter. Studio now pins Stripe API version `2026-11-18.endive` and uses `allowed_payment_method_types` to allow card payments.

- `mvn -o -B -ntp verify` with `ProjectCheckoutTest,StudioCorrectiveContractTest` and `surefire.failIfNoSpecifiedTests=false` passed and rebuilt the executable CLI archive.
- Stripe Sandbox confirmed two £5 payments on Checkout Sessions created by Studio. The unpaid export requests returned HTTP 402. The first payment unlocked an A2A Java ZIP whose manifest contained all 19 Petstore operations. The second used a controlled archive failure after payment. Stripe confirmed one full refund of 500 GBP pence, and another download attempt returned HTTP 410 without issuing a duplicate refund.
- The verification used Stripe's test payment fixture and injected the archive failure in a temporary Studio test instance. The released checkout and refund service handled the Stripe calls.

## Studio navigation recovery on 16 December 2026

The converter previously cleared the one-time launch value while retaining it in React memory. Reloading the converter before opening Studio lost administrator access. The converter now exchanges the launch value for an HttpOnly session before clearing it. Studio and the checkout return page link back to the converter.

- Chromium first reproduced the sign-in screen after reloading the launched converter. The updated `studio_browser.mjs` passed reload and return navigation, checked that the imported workspace survived the round trip, and verified signed-out access denial. A separate run against the rebuilt CLI with Stripe Sandbox enabled passed the same navigation checks and both checkout return links.
- `mvn -o -B -ntp verify` with `ProjectCheckoutTest,StudioBrowserFixture,StudioCorrectiveContractTest,StudioHttpTest` passed 23 JVM tests, 24 frontend tests and the packaged CLI integration. The npm runtime audit reported zero vulnerabilities.

## Automatic Studio Pro download on 16 December 2026

The Stripe success URL includes its Checkout Session ID. The local return page signals the original tab, which finds that tab's saved order and requests the verified export. The checkout closes after the ZIP starts. The return message carries only the session ID. The server validates payment, amount, currency and project selection before sending the archive.

- Stripe Sandbox confirmed a £5 Checkout Session created by the packaged Studio. Chromium exercised the success URL after the original tab was reloaded. The checkout tab closed and the original tab downloaded the ZIP without a second click. The archive manifest contained all 19 Petstore operations.
- The focused Maven reactor build passed the Studio HTTP, payment, refund and frontend tests and rebuilt the executable CLI.
- The packaged Chromium suite verified cancellation, an unmatched return, retry while the payment was pending, automatic checkout closure and ZIP delivery, and a duplicate return that did not start another download. The npm runtime audit and staged secret scan passed.

## Paid project download limit on 16 December 2026

The converter displays its existing layout icons with accessible radio labels and tooltips. Studio Pro includes three downloads for a paid project configuration. Stripe PaymentIntent metadata records each authorized transfer. Changes to the document, origin, selected operations, protocol or language require the payment for that configuration. A legacy prepared payment starts with one recorded download.

- The HTTP regression first failed because the server did not return download availability. The final Maven reactor build passed 25 Studio JVM tests, 24 frontend tests and the packaged CLI integration. The checkout tests cover durable counting, concurrent reservations, refunds and retry after an ambiguous Stripe response.
- Chromium verified both icon-only layouts, the automatic first download, two repeat downloads, the disabled action after the third, and the checkout action for a changed language. The Stripe sandbox confirmed an actual £5 test payment, three authorized transfers and HTTP 409 on the fourth request. That payment also rejected changes to the language, protocol and operation selection. The npm runtime audit reported zero vulnerabilities.

## A2A consulting requests on 16 December 2026

SPEC-010/AC16 and AC17 add a quote request to the converter hero. Visitors choose turnkey delivery or a Forward Deployed Engineer and describe a task. The browser prepares a draft for the visitor to send or copy into webmail. Closing the dialog clears the form. No converter input or output is attached.

- The browser regression first failed on the missing consulting action. The packaged Chrome run of `studio_browser.mjs` checked both service options, draft encoding, clipboard and manual copy, keyboard focus, dismissal and workspace isolation. Accessibility checks passed on ten screens. The dialog fit widths from 320 through 1440 px.
- `mvn -o -B -ntp verify -Dtest=StudioHttpTest,HomepageSettingsTest,StudioCorrectiveContractTest,ProjectCheckoutTest -Dsurefire.failIfNoSpecifiedTests=false` passed 26 Studio tests, 24 frontend tests and the CLI integration test. The runtime npm audit reported zero vulnerabilities.
- Before public promotion, provision and verify mail delivery for `support@api2agents.com`. DNS checks returned no MX, A or AAAA records for the domain. No message was sent during verification.

## Static website preview on 16 December 2026

SPEC-010/AC18 and AC19 introduce the [standalone build](DEPLOYMENT.md#browser-only-website-preview). The initial build command failed because the website target was absent. The final preview served the converter on loopback with connections disabled by CSP and returned 404 for the Studio state endpoint. The browser parser supports a subset of the Java converter's input shapes.

- `npm run check`, `npm run build:website`, `npm run build`, `npm test` (24 tests) and `npm audit` passed. The static output contains eight files. The single Gitleaks match in the website bundle was the public golang.org/x/oauth2 v0.35.0 module checksum in go.sum.
- The Chrome website suite passed with connections blocked after the first render. It checked JSON, YAML, rejected references, contact, mobile layout, preview and ZIP agreement for six languages and both protocols, and all 19 Petstore operations in MCP Rust. The two downloaded Java example projects passed `mvn -o compile`. Other project runtimes were not exercised in this check.
- Cloudflare reported the support route active and the three MX records resolved. Mail delivery was not tested. Website publication was deferred by the maintainer. Production payments remain inactive pending Stripe onboarding and a server-side payment service. Recheck public DNS and TLS only after deployment is authorized.

## Live support link on 17 December 2026

SPEC-010/AC20 adds the verified GBP contribution link to the public website. The initial browser test found zero support links. The website build, TypeScript check, 24 frontend tests and npm runtime audit passed. Cloudflare deployed version 10ccc983. The public Chromium check passed the Petstore fixture, both protocols, six languages, archives and responsive layout after allowing resize to settle. Following the public support link opened Stripe with Google Pay available. No charge was submitted. Studio Pro checkout requires a separate server-side deployment.

## 2026-12-18 - Hosted project export (SPEC-007/AC21)

The isolated hosted entry point passed `mvn -o -pl api2agent-studio -am verify -q` with a simulated checkout. Live tunnel, production checkout and delivery verification remain pending.

## 2026-12-18 - Public homepage navigation (SPEC-010/AC21)

The previous website failed the Studio Pro link assertion. The new build includes the agent image and respects reduced motion. Switching protocols restarts the stream effect without reloading the image. The consulting action opens the quote form and the footer opens an email draft.

Passed npm run check, npm test (24 tests), npm run build:website, the offline website.mjs Chrome test with 19 Petstore operations and five viewport widths, and mvn -o -pl api2agent-studio -am verify -q (47 Studio tests). The public hosts responded over HTTPS. The Studio hostname did not resolve. Verify the tunnel and live checkout before deploying the nine website files.

## 2026-12-18 - README quickstart (SPEC-010/AC9, AC21)

The README shows the converter with the built-in Status API and Python selected. Checked the A2A and MCP downloads for getHealth, verified the local Markdown links and confirmed HTTP 200 for the converter and hosted Studio. The CLI demo --check --json returned DEMO_VERIFIED with the existing build. This documentation change did not require a new runtime build.

### SPEC-010/AC22 · Public search discovery

The public converter and both protocol guides have canonical URLs and static HTML. Keep the public verification tag in place. The packaging check failed on missing robots.txt before implementation. The final npm run check, npm test (24 tests) and npm run build:website passed. Chrome preview at 375 px served all three pages with and without JavaScript. Production HTTPS checks returned 200 on both hostnames. Search Console verified the URL prefix and read the sitemap successfully with three pages discovered. Check indexing and search impressions after processing. Discovery does not establish ranking or citations.

### SPEC-010/AC23–24 · Command-line conversion and local serving

The checkout launchers build the CLI on first use. The CLI shares the Studio example generator and local protocol runtime. Four new CLI tests initially failed with INVALID_USAGE. All five final command tests passed in ./mvnw.cmd --batch-mode --no-transfer-progress verify, including one-operation live plan validation without outbound traffic.

PowerShell and Git Bash exercised the packaged JAR on Windows. The health fixture passed both mock checks and a separate A2A local-call returned HTTP 200 with status ok. All twelve language and protocol ZIPs passed integrity, source and request checks. A repeated export preserved the existing file. Native macOS and Linux launch, generated project execution and external live calls remain separate checks. The next step is to exercise the checkout launchers on clean CI hosts.

### SPEC-010/AC25–26 · npm distribution

The isolated install test failed before packaging. After node distribution/pack.mjs and node distribution/verify.mjs, npm installed the six-file tarball offline on Windows. Both mock protocols passed, including output path and overwrite checks. The release job requires matching cli-v tags and a successful Linux verification including the Docker test with an explicit fixture subnet. Verify the public release URL before linking it from the guides.

The first Linux distribution run passed the offline npm checks and reached Docker. Its upstream fixture timed out after network creation. The CI fixture process now runs as the owner of its mode-0600 temporary files, keeping all capabilities dropped. Recheck Docker on the hosted runner.

### SPEC-010/AC27 · CLI walkthroughs

The website packaging test failed on the missing A2A guide before implementation. npm run check, npm test (24 tests) and npm run build:website passed. Chrome exercised both guides at widths of 320, 375 and 1100 pixels including clipboard and language selection. CI checks the website package alongside the CLI archive. Confirm the release download and public deployment before promoting the links.

### SPEC-010/AC28 · Clean shutdown of packaged CLI checks

The installed 0.1.0 A2A check returned exit code zero and HTTP 200, then Tomcat failed to resolve JdbcLeakPrevention.class at shutdown. The package test initially failed on stderr. The protocol context now uses the application class loader, matches optional leak inspections to open JVM modules, and explicitly enables TLS 1.3 and 1.2. The CLI uses the managed SLF4J JUL provider. The default check console keeps warnings and errors, and success follows shutdown.

The targeted offline Maven verify run passed 14 tests across OpenApiCommandTest, StudioProtocolRuntimeTest, DeploymentRuntimeTest and PackagedStudioIT. The standalone Studio test classpath still reports a missing SLF4J provider. The packaged CLI passed node distribution/pack.mjs and node distribution/verify.mjs on Windows in both text and JSON modes with empty stderr. A missing input still returned INPUT_UNAVAILABLE with status 1.

### SPEC-010/AC28 - CLI 0.1.1

On Windows, node distribution/verify.mjs also caught a timing warning when Tomcat took 108 ms to initialize its session random generator. Default check logging excludes that method's warning without a throwable. Severe records, exceptions and other methods remain visible. The targeted offline Maven verify run passed 15 tests. The rebuilt npm archive passed node distribution/pack.mjs and node distribution/verify.mjs for both protocols in text and JSON modes. The website build produced 18 files with both guides pointing to cli-v0.1.1. Verify the public archive and Windows installation after publication.

### SPEC-010/AC29 - CLI 0.1.2

The CLI used the preview's default selection and exported one project for a 19-operation input. The regression test failed on the missing exported count. Conversion now shares the Studio archive writer for multiple eligible operations. Single projects keep their original ZIP layout. The local command does not start Studio, contact a checkout service, invoke upstream routes or change the web download flow.

Targeted offline Maven verify passed 19 tests across OpenApiCommandTest, ProjectCheckoutTest, QuickOperationCoverageTest, QuickReadCoverageTest, StudioProtocolRuntimeTest and PackagedStudioIT. The npm archive passed node distribution/pack.mjs and node distribution/verify.mjs outside the checkout. Local Petstore 3.0.4 conversion produced 19 matching projects and zero exclusions for A2A and MCP in all six languages. Checks covered IDs, methods, paths, source, sample requests, setup files, ZIP integrity and Python parsing. No live requests or generated projects ran. Recheck the installed package after release.

### SPEC-010/AC30 - Illustrated CLI guides and README

The static guides pair the Petstore 3 example with a ZIP preview. A2A opens in Python and MCP opens in Java. The selector changes the example command, language, project count and output tree. The README illustrates the conversion and the sample request for order 1.

The new packaging checks initially failed against the old A2A guide. npm run build:website now produces 18 files. npm run check and npm test passed (24 tests). Local Chrome checks covered both protocols at 320, 390, 768, 920, 1024 and 1280 px, all language selections, copy text with a simulated clipboard, and script-free examples. The installed CLI produced 19 projects, one order project or a listing for each protocol. The README rendered with local assets in light and dark themes. Changes are for review on develop. Production and main remain unchanged.

### SPEC-010/AC31 - Converter navigation and project support

The header now opens the existing quote dialog from Talk to an A2A expert. The protocol rail links to the corresponding CLI guide. Both guides and the README point to the same public support checkout. The website build checks the expected checkout link and the favicon declaration on all six HTML pages.

The initial packaging check failed for the missing icon in 404.html. npm run build:website now produces 19 public files. npm run check and all 24 web tests passed. Local Chrome checks covered 320 to 1440 px, the quote dialog, both guide destinations, the README support image and links, and favicon delivery. The offline website browser fixture passed conversion, ZIP content, invalid input and Petstore checks. No payment or inquiry was submitted.

### SPEC-010/AC32 · Optional public website analytics

The website build accepts a public GA4 measurement ID. Visitors can decline, opt in or withdraw in Privacy settings. The converter keeps its local-only network policy and sends only predefined events to a sandboxed frame after consent. The unconfigured build has no tag, frame or analytics prompt.

The analytics tests initially failed on the missing policy module. TypeScript, 26 frontend tests, both website builds, the offline Chrome consent test across five pages and ten events, and the existing offline website regression with Petstore passed. The regression covered both protocols and all six languages. The runtime npm audit reported no vulnerabilities. The isolated browser test used a stub tag and never contacted Google. Production activation, GA4 Realtime delivery, Search Console linkage and the five indexing results require authenticated verification. No production release is recorded here.

### SPEC-010/AC32 � GA4 delivery verification

A real tag with intercepted collection requests queued events but sent none from an opaque origin. The public hosts now serve each other's sandboxed measurement frame. Set the canonical page and opt-in settings before initialization to suppress a duplicate page view. Give the inert frame a small viewport with content taller than that viewport to prevent automatic scroll measurement on load. Restrict analytics cookies to the frame host and path and clear them on withdrawal.

The two-host offline Chrome checks passed for all five pages and ten events, including cross-origin editor isolation, revocation and cookie removal. A real tag with collection intercepted emitted one canonical page view, protocol selection and conversion without the test query or fragment, duplicate views or scroll. TypeScript and the 26 frontend tests passed. Analytics administration and live reporting are separate from these browser tests.

### SPEC-010/AC32 � Google container selection

Each of the five public pages declares one consent-aware loader at the start of the head. A container ID selects the supplied Google container URL. The measurement frame checks the requested loader against its build configuration and loads it only after consent. The default build remains disabled.

The selection test first failed on the missing export. The two-host offline checks passed. Chrome with the real container and intercepted collection requests produced one canonical page view, protocol selection and conversion, with no duplicate view, automatic scroll or query string. Cookie removal passed.
