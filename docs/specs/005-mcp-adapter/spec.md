# SPEC-005 — MCP tools and independent interoperability

Status: Verified locally, awaiting maintainer acceptance
Approval: MCP protocol contract, reference cases and adapter implementation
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
The [protocol contract](protocol-contract.md) defines stateless Streamable HTTP, protected-resource metadata, authorized tool discovery, invocation and failure mapping for revision 2025-11-25.

## Evidence
The [versioned exchanges](reference-2025-11-25.json) have been checked against the pinned MCP definitions. [Interoperability evidence](interoperability.md) records AC1–AC3 against the running adapter and isolated upstream.
