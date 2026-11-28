# SPEC-008 — CLI, Doctor and portable deployment

Status: Proposed
Approval: Pending
Dependencies: SPEC-002 through SPEC-007

## Scope and value
Single-command demo and reproducible export; Docker only in initial release.

## Requirements

| ID | Requirement |
| --- | --- |
| SPEC-008/R1 | CLI supports approved init/doctor/serve/export/demo workflow with human and machine-readable diagnostics. |
| SPEC-008/R2 | Export versioned config, sanitized snapshot, operation model, policy, lock, Compose and README without secrets. |
| SPEC-008/R3 | Container non-root, production profile, secret mounts, resource limits, health checks and no mandatory dependencies. |
| SPEC-008/R4 | Fail closed for invalid artifact/digest/version or missing credentials; clear instructions for TLS/auth/egress. |

## Acceptance criteria

| ID | Requirement | Given / When / Then |
| --- | --- | --- |
| SPEC-008/AC1 | SPEC-008/R1 | Given fresh installation and demo command, when executed, then Studio and both protocol fixture paths work without external keys or model. |
| SPEC-008/AC2 | SPEC-008/R2 | Given reviewed config, when exported, then package contains documented files, hashes and no real or temporary secrets. |
| SPEC-008/AC3 | SPEC-008/R3 | Given exported package and mounted credentials, when deployed on clean host, then independent clients invoke approved operations without compiling Java. |
| SPEC-008/AC4 | SPEC-008/R4 | Given tampered package or missing required secret, when starting runtime, then startup fails with safe diagnostics. |

## Contracts and constraints
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

## Open decisions and validation
Finalize CLI flags/config schema; validate Compose on clean environment and document exact requirements.

## Evidence
Pending; no implementation or tests executed.
