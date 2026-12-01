# SPEC-003 — Deterministic REST executor

Status: Verified locally
Approval: Execution contract, isolated executor increment and Studio sandbox POST
Dependencies: SPEC-002; security interfaces coordinated with SPEC-004

## Scope and value
Validate, authorize and execute reviewed read operations. Allow one explicitly confirmed, authenticated POST in the local Studio Sandbox. No production writes or arbitrary URLs.

## Requirements

| ID | Requirement |
| --- | --- |
| SPEC-003/R1 | Strict input schema validation and correct supported path/query/header/cookie/body serialization. |
| SPEC-003/R2 | Use approved destination and policy/credential ports before outbound call; all production paths fail closed. |
| SPEC-003/R3 | Enforce bounded time, decoded size and concurrency; no silent truncation; no automatic write retries. |
| SPEC-003/R4 | Map status, errors, 204, response schema and output allowlist; sanitize audit. |
| SPEC-003/R5 | Bind a sandbox-only POST to one reviewed operation, exact normalized arguments, a scoped resource grant, a verified HTTPS destination, one selected Bearer credential and the `/ok` output selection. Admit at most one network attempt per confirmation. |

## Acceptance criteria

| ID | Requirement | Given / When / Then |
| --- | --- | --- |
| SPEC-003/AC1 | SPEC-003/R1 | Given valid path/query inputs, when executed against fixture, then exact expected HTTP method, escaped path and parameter encoding arrive. |
| SPEC-003/AC2 | SPEC-003/R2 | Given invalid inputs, blocked operation or unapproved origin, when invoked, then zero upstream requests occur. |
| SPEC-003/AC3 | SPEC-003/R3 | Given timeout/oversized response or simulated write timeout, when handled, then bounded error or unknown outcome is reported and no write repeats. |
| SPEC-003/AC4 | SPEC-003/R4 | Given 200, 204, 401, 403, 429, 5xx and schema mismatch fixtures, when mapped, then normalized result is correct and restricted fields/credentials are absent. |
| SPEC-003/AC5 | SPEC-003/R1, SPEC-003/R5 | Given a securely reviewed sandbox POST, MCP and A2A advertise its exact JSON body contract, including required or optional presence and explicit JSON null where the schema admits it. Discovery and requests with missing confirmation, authorization, scope or credentials cause zero upstream requests. Production discovery and execution continue to deny POST. |
| SPEC-003/AC6 | SPEC-003/R3–R5 | Given confirmation of exact arguments, one matching invocation may send a credentialed request and return only the allowed output. A changed envelope or repeated confirmation causes zero additional business requests. A lost or timed-out response after dispatch returns `OUTCOME_UNKNOWN` and cannot trigger a retry. |

## Contracts and constraints
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

## Open decisions and validation
The [execution contract](execution-contract.md) defines the executor and security boundaries. Prove connection enforcement against isolated endpoints before enabling any external destination.

## Evidence
The [decision table](execution-contract.md#decision-table) specifies observable results and call counts for AC1 through AC4. The [task evidence](tasks.md) links the executable cases. External execution and concrete security providers remain scheduled for SPEC-004.
