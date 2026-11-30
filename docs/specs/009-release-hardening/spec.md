# SPEC-009 — Public release gates

Status: Local candidate verified, publication approval pending
Approval: Local candidate implementation requested by the maintainer. Publication requires a separate decision.
Dependencies: SPEC-001 through SPEC-008

Publication also requires the [Studio UX corrective contract](../007-studio-verification/ux-contract.md) to pass its verification and maintainer visual review. Rebuild and verify the OCI candidate after integrating the corrected Studio.

## Scope and value
Quality, supply-chain and community readiness; no publication without explicit approval.

## Requirements

| ID | Requirement |
| --- | --- |
| SPEC-009/R1 | Run complete unit/integration/security and independent protocol test suites; report versions, scope and failures. |
| SPEC-009/R2 | Build signed OCI artifact with SBOM/provenance and dependency/image/secret scan; review Git history. |
| SPEC-009/R3 | Publish-ready English docs, quickstart/demo, compatibility matrix, contribution and private vulnerability reporting. |
| SPEC-009/R4 | Measure reference performance and verify installation with external testers; maintainer approves launch. |

## Acceptance criteria

| ID | Requirement | Given / When / Then |
| --- | --- | --- |
| SPEC-009/AC1 | SPEC-009/R1 | Given release candidate, when mandatory suites run, then all required checks pass with reproducible evidence and skipped cases documented. |
| SPEC-009/AC2 | SPEC-009/R2 | Given artifact and history, when scanned/verified, then no blocking security or secret issue remains and digest/signature/provenance verified. |
| SPEC-009/AC3 | SPEC-009/R3 | Given a new developer, when following README, then demo runs successfully and limitations are clear. |
| SPEC-009/AC4 | SPEC-009/R4 | Given candidate results, when maintainer reviews, then explicit go/no-go recorded; repository remains private absent go approval. |

## Contracts and constraints
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

## Open decisions and validation
Use the [local candidate guide](local-candidate.md) for building, signing and verifying the candidate. Record measured behavior, independent installation feedback, the dependency license review and the maintainer's publication decision in the release evidence.

## Evidence
See the [candidate evidence](candidate-evidence.md) for test scope, scan coverage, artifact digests, signed provenance and the remaining publication gates.
