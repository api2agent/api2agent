# SPEC-003 — Deterministic REST executor

Status: Verified locally
Approval: Execution contract and isolated executor increment
Dependencies: SPEC-002; security interfaces coordinated with SPEC-004

## Scope and value
Validate, authorize and execute reviewed read operations. No production writes or arbitrary URLs.

## Requirements

| ID | Requirement |
| --- | --- |
| SPEC-003/R1 | Strict input schema validation and correct supported path/query/header/cookie/body serialization. |
| SPEC-003/R2 | Use approved destination and policy/credential ports before outbound call; all production paths fail closed. |
| SPEC-003/R3 | Enforce bounded time, decoded size and concurrency; no silent truncation; no automatic write retries. |
| SPEC-003/R4 | Map status, errors, 204, response schema and output allowlist; sanitize audit. |

## Acceptance criteria

| ID | Requirement | Given / When / Then |
| --- | --- | --- |
| SPEC-003/AC1 | SPEC-003/R1 | Given valid path/query inputs, when executed against fixture, then exact expected HTTP method, escaped path and parameter encoding arrive. |
| SPEC-003/AC2 | SPEC-003/R2 | Given invalid inputs, blocked operation or unapproved origin, when invoked, then zero upstream requests occur. |
| SPEC-003/AC3 | SPEC-003/R3 | Given timeout/oversized response or simulated write timeout, when handled, then bounded error or unknown outcome is reported and no write repeats. |
| SPEC-003/AC4 | SPEC-003/R4 | Given 200, 204, 401, 403, 429, 5xx and schema mismatch fixtures, when mapped, then normalized result is correct and restricted fields/credentials are absent. |

## Contracts and constraints
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

## Open decisions and validation
The [execution contract](execution-contract.md) defines the executor and security boundaries. Prove connection enforcement against isolated endpoints before enabling any external destination.

## Evidence
The [decision table](execution-contract.md#decision-table) specifies observable results and call counts for AC1 through AC4. The [task evidence](tasks.md) links the executable cases. External execution and concrete security providers remain scheduled for SPEC-004.
