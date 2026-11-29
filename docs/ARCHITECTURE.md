# Architecture

## Context and trust boundaries

```mermaid
flowchart TD
  U[Administrator] --> S[Studio / CLI]
  O[OpenAPI document] --> C[Conversion engine]
  S --> C
  C --> M[Versioned operation model and deployment package]
  M --> R[Runtime]
  A[A2A client] --> R
  B[MCP client] --> R
  R --> P[Policy and validation pipeline]
  P --> H[REST executor]
  V[External secret source] --> K[Secret and credential providers]
  K --> H
  H --> API[Existing REST API]
```

Control plane imports and normalizes untrusted specs, allows administrator review, builds immutable runtime configuration and exports non-secret artifacts. Data plane serves configured protocols only; it cannot import arbitrary specs, modify policies or expose administrative operations. Start with one distribution, separate profiles, one API per runtime; no required service mesh or database. Studio access local by default, authenticated administrative access if enabled remotely. Runtime supports stateless immediate responses; durable task persistence not in initial scope. Protocol state/session requirements must be handled correctly by the selected SDK and documented for replicas.

## Modules and dependencies

Suggested Maven modules; add only when required by an approved spec. `core` has no Spring, protocol SDK, HTTP client or storage dependency. Ports represent operations, input, execution result, policy decisions, credentials and observability. Adapters depend inward. Runtime composition root wires implementations; transport adapters must not call the upstream HTTP client directly.

| Module | Responsibility |
| --- | --- |
| api2agent-core | Universal Operation Model, ports, immutable execution context and normalized errors |
| api2agent-openapi | Secure parsing, dialect handling, normalization, compatibility report |
| api2agent-rest | Shared REST execution, HTTP serialization, validated destination and bounded response handling |
| api2agent-security | Authenticated principal, operation policy, credential provider and secret SPI |
| api2agent-transport | Bounded servlet uploads and shared read schemas for protocol adapters |
| api2agent-a2a | Agent Card, binding and structured invocation mapping |
| api2agent-mcp | Discovery, typed tools and result mapping |
| api2agent-server | Spring Boot composition root and runtime profiles |
| api2agent-cli | Picocli or equivalent, init/doctor/serve/export/demo |
| api2agent-studio | React/TypeScript embedded UI, administrative API client |
| api2agent-tests | Fixtures, interoperability, security and end-to-end harnesses |

Later: separate secret provider extensions, Spring Boot Starter, native executable, optional semantic routing and autonomous planner. Avoid separate Maven modules per tiny class or provider in the initial slice.

## Runtime sequence

1. Authenticate caller; construct immutable principal context from verified credentials, never request-body identity claims.
2. Discover only capabilities allowed by applicable policy and protocol discovery requirements. Authorize every invocation independently.
3. Resolve stable operation ID; enforce allowlist, read-only policy and caller permission. Validate argument schema and mapping; reject unexpected fields.
4. Construct canonical request from approved operation metadata, validate destination and network policy before adding credentials. Resolve selected security alternative; obtain credentials with least privilege.
5. Execute bounded HTTP request, no redirect by default, no implicit retries. Apply upstream status/error mapping and size limits. Reconcile unknown write outcomes without repeating.
6. Validate supported response contract; project/redact permitted fields before return, trace or model input. Emit sanitized audit/metrics; map result to requested protocol.

The future LLM may propose operations and arguments, never select credentials, bypass policy or execute network calls directly. No model needed in the initial deterministic runtime. Optional model integration is product functionality, not a coding dependency.

## Technology choices to validate

Java 25 LTS; Spring Boot and Security compatible release; Maven wrapper, Swagger Parser, Jackson, JSON Schema validator supporting relevant dialects, official A2A Java and MCP Java SDKs, Spring HTTP client, JUnit, Mockito, WireMock, Testcontainers, OpenTelemetry/Micrometer, React/TypeScript/Vite, accessible component library, Docker/GHCR, GitHub Actions. Resilience4j only if justified; do not introduce storage or messaging for synchronous requests. Pin versions and document SDK limitations in SPEC-001; never guess current versions. Verify license compatibility and dependency graphs. Frontend is built into distribution; users do not install Node or Java when running container.
