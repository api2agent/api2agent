# SPEC-005 — MCP tools and independent interoperability

Status: Proposed
Approval: Pending
Dependencies: SPEC-002; SPEC-003; SPEC-004

## Scope and value
Expose typed tools via pinned MCP transport; no parallel execution engine.

## Requirements

| ID | Requirement |
| --- | --- |
| SPEC-005/R1 | Generate stable tool names/descriptions and input/output schemas from authorized UOM. |
| SPEC-005/R2 | Implement initialization, discovery and calls using official SDK and required auth/transport behavior. |
| SPEC-005/R3 | Map normalized success and errors to protocol-defined tool/request responses; share policy and limits. |

## Acceptance criteria

| ID | Requirement | Given / When / Then |
| --- | --- | --- |
| SPEC-005/AC1 | SPEC-005/R1 | Given allowed and blocked operations, when an authorized client lists tools, then only appropriate tools and correct schemas are returned. |
| SPEC-005/AC2 | SPEC-005/R2 | Given independent MCP client and fixture, when initialized and tool invoked, then actual REST request and mapped result succeed. |
| SPEC-005/AC3 | SPEC-005/R3 | Given invalid args or denied caller, when invoked, then protocol-correct failure occurs, with zero unauthorized upstream calls. |

## Contracts and constraints
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

## Open decisions and validation
Pin transport/version; validate MCP Inspector and independent client; include OAuth protected-resource metadata where required.

## Evidence
Pending; no implementation or tests executed.
