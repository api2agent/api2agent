# MVP backlog

SPEC-001 is approved and under verification. SPEC-002 through SPEC-007 are verified locally and await maintainer acceptance. Subsequent specifications await approval. See [development status](DEVELOPMENT_STATUS.md) for evidence. Dependencies are logical gates. Feature branches are created from the approved current base.

| Spec | Branch | Depends on | Outcome |
| --- | --- | --- | --- |
| [SPEC-001](specs/001-foundation/spec.md) | `feature/001-foundation` | None | Foundation and dependency validation |
| [SPEC-002](specs/002-openapi-conversion/spec.md) | `feature/002-openapi-conversion` | SPEC-001 | OpenAPI ingestion and UOM |
| [SPEC-003](specs/003-rest-execution/spec.md) | `feature/003-rest-execution` | SPEC-002; security interfaces coordinated with SPEC-004 | Deterministic REST executor |
| [SPEC-004](specs/004-security/spec.md) | `feature/004-security` | SPEC-001; SPEC-002; SPEC-003 interfaces | Inbound, credentials and secret providers |
| [SPEC-005](specs/005-mcp-adapter/spec.md) | `feature/005-mcp-adapter` | SPEC-002; SPEC-003; SPEC-004 | MCP tools and independent interoperability |
| [SPEC-006](specs/006-a2a-adapter/spec.md) | `feature/006-a2a-adapter` | SPEC-002; SPEC-003; SPEC-004 | A2A discovery and structured invocation |
| [SPEC-007](specs/007-studio-verification/spec.md) | `feature/007-studio-verification` | SPEC-002 through SPEC-006 | Studio wizard and verification |
| [SPEC-008](specs/008-deployment-cli/spec.md) | `feature/008-deployment-cli` | SPEC-002 through SPEC-007 | CLI, Doctor and portable deployment |
| [SPEC-009](specs/009-release-hardening/spec.md) | `feature/009-release-hardening` | SPEC-001 through SPEC-008 | Public release gates |
| [SPEC-010](specs/010-quick-converter-home/spec.md) | `feature/010-quick-converter-home` | SPEC-002 through SPEC-008 | Local converter and one-protocol launch code |

## Implementation order
Foundation -> supported conversion -> narrow safe execution -> security -> MCP -> A2A -> Studio -> CLI/deployment -> hardening. Start with one local fixture GET and actual protocol round trip; do not make real upstream accessible before SPEC-004 controls pass. Parallelize only independent work after contracts are approved.

## Release exclusions
Optional LLM, autonomous planning, delegated identity, native vault integrations, full OpenAPI coverage, Helm, Spring Boot Starter, persistent tasks, version diff and SaaS require separate later specs.
