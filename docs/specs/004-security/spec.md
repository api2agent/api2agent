# SPEC-004 — Inbound, credentials and secret providers

Status: Proposed
Approval: Pending
Dependencies: SPEC-001; SPEC-002; SPEC-003 interfaces

## Scope and value
Secure access using existing identity and secret infrastructure. No internal vault or per-user delegation.

## Requirements

| ID | Requirement |
| --- | --- |
| SPEC-004/R1 | Authenticate remote callers and apply explicit principal-to-operation/service identity policy; deny by default. |
| SPEC-004/R2 | Implement memory/env/file secret providers with safe paths and no export; support none/API key/basic/bearer/client credentials upstream. |
| SPEC-004/R3 | Use separate inbound/outbound tokens, scoped token cache, expiry/reacquisition, validated TLS and destinations. |
| SPEC-004/R4 | Enforce SSRF, browser admin boundary, reserved headers, redaction, limits and negative tests per threat model. |

## Acceptance criteria

| ID | Requirement | Given / When / Then |
| --- | --- | --- |
| SPEC-004/AC1 | SPEC-004/R1 | Given invalid audience, expired token or disallowed principal, when invoked, then denial occurs before any REST request. |
| SPEC-004/AC2 | SPEC-004/R2 | Given mounted secret and least-privilege account, when executing approved read, then upstream receives valid auth and exported/logged data has no secret. |
| SPEC-004/AC3 | SPEC-004/R3 | Given expired cached token, wrong issuer/destination or redirect, when called, then only valid scoped token is acquired and no credential is forwarded to unapproved destination. |
| SPEC-004/AC4 | SPEC-004/R4 | Given malicious spec, path escape, rebinding/redirect, secret-file escape or remote Studio request, when tested, then respective control blocks it and evidence shows no leakage. |

## Contracts and constraints
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

## Open decisions and validation
Use Keycloak fixture; test shared-identity boundaries; explicitly exclude individual-resource delegation; verify MCP auth requirements with SPEC-005.

## Evidence
Pending; no implementation or tests executed.
