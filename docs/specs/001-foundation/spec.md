# SPEC-001 — Foundation and dependency validation

Status: In Progress
Approval: Foundation specification and implementation plan approved by the maintainer on 2026-11-28.
Dependencies: None

## Scope and value
Establish reproducible build and secure engineering workflow; no feature implementation beyond scaffold.

## Requirements

| ID | Requirement |
| --- | --- |
| SPEC-001/R1 | Pin compatible Java 25, Maven, Spring Boot/Security, A2A and MCP SDK versions after official documentation and build verification. |
| SPEC-001/R2 | Create minimal modules, dependency boundaries, Maven wrapper and CI with least privilege; no database/broker/LLM. |
| SPEC-001/R3 | Establish feature branch, author identity, English, no source comments and spec traceability. |
| SPEC-001/R4 | Prepare local synthetic REST fixture and initial build/test baseline. |

## Acceptance criteria

| ID | Requirement | Given / When / Then |
| --- | --- | --- |
| SPEC-001/AC1 | SPEC-001/R1 | Given a fresh checkout, when the documented toolchain is used, then the pinned dependency matrix builds and records supported protocol versions. |
| SPEC-001/AC2 | SPEC-001/R2 | Given the scaffold, when architecture and CI checks run, then core has no transport/framework dependency and mandatory build checks pass. |
| SPEC-001/AC3 | SPEC-001/R3 | Given a feature commit, when metadata/diff is inspected, then author and committer match AGENTS.md, branch is feature/* and authored source follows conventions. |
| SPEC-001/AC4 | SPEC-001/R4 | Given the fixture, when a test runs locally, then a deterministic JSON response is returned without external accounts. |

## Contracts and constraints
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

## Open decisions and validation
The [foundation plan](plan.md) records the pinned build matrix, selected binding targets, schema validation checks and limits of the evidence. Feature specifications govern the public configuration format and supported input subset.

## Evidence
See the [task evidence](tasks.md) and [development status](../../DEVELOPMENT_STATUS.md). Hosted CI and maintainer acceptance remain pending.
