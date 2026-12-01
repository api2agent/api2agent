# SPEC-006 — A2A discovery and structured invocation

Status: Verified locally, awaiting maintainer acceptance
Approval: Protocol contract, reference cases and adapter implementation. The maintainer confirmed the extension URI and namespace on 29 November 2026.
Dependencies: SPEC-002; SPEC-003; SPEC-004

## Scope and value
A2A-compatible deterministic service, not autonomous agent. No unsupported plain-text interpretation.

## Requirements

| ID | Requirement |
| --- | --- |
| SPEC-006/R1 | Generate valid Agent Card with supported binding, modes, security and capabilities. |
| SPEC-006/R2 | Specify versioned open structured extension and operation catalog; reject incompatible input honestly. |
| SPEC-006/R3 | Execute supported messages through shared core and map immediate result/task semantics correctly; bounded state only if needed. |

## Acceptance criteria

| ID | Requirement | Given / When / Then |
| --- | --- | --- |
| SPEC-006/AC1 | SPEC-006/R1 | Given the runtime, when independent client discovers its Agent Card, then card validates against pinned spec and advertises only implemented features. |
| SPEC-006/AC2 | SPEC-006/R2 | Given extension-aware client with valid structured payload, when called, then the original fixture returns expected filtered result; unsupported text is rejected clearly. |
| SPEC-006/AC3 | SPEC-006/R3 | Given denied/invalid request, when sent via A2A, then protocol-defined failure occurs and zero unauthorized HTTP requests are made. |

## Contracts and constraints
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

## Open decisions and validation
The [versioned contract](../../extensions/structured-invocation/v1.md) fixes the extension URI and A2A 1.0 JSON-RPC binding. The adapter implements direct messages and enforces its authorization and transport boundaries in the shared runtime.

The ephemeral Studio sandbox POST listener uses the local extension `urn:api2agent:studio:sandbox-post:1`. Production discovery and invocation retain the published read extension.

## Evidence
The [reference exchanges](reference-1.0.json) have executable checks against SDK 1.5.1.Final and the caller-visible JSON schemas. The [interoperability record](interoperability.md) documents AC1–AC3 against the live adapter and isolated upstream.
