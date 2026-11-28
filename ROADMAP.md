# Roadmap

All milestones are proposed, contingent on maintainer review and actual engineering evidence. No dates are commitments.

| Milestone | Scope | Exit criteria |
| --- | --- | --- |
| Private POC | Local API fixture, parser, operation model, safe GET, one protocol, smoke test | Reproducible request through actual client |
| Private MVP | SPEC-001 through SPEC-009; MCP and structured A2A, supported credentials, Studio, CLI, mock/live, export | Acceptance and negative tests pass, verified supported subset |
| v0.1.0 public candidate | Hardened build, independent protocol clients, docs, demo, signed release candidate, license and history review | Maintainer approves release; no unresolved blocking security issues |
| v0.2+ | Optional LLM semantic routing, delegated identity, native vault integrations, version diff, more OpenAPI features | Separate specs and threat model changes |
| Later | Helm, Spring Boot Starter, image build, native CLI, autonomous workflows, multi-API management, AgentLedger/SaaS if validated | Prioritize based on user feedback |
| v1.0 | Stable contracts and upgrade policy; wider validated production adoption | Defined compatibility and security gates, real-world validation |

Earlier estimates: POC 3–5 working days; private MVP 4–6 weeks; public candidate 8–12 weeks at roughly 30–40 human hours/week; v1.0 possibly 4–6 months. These are exploratory estimates, not measured effort or commitments. Re-estimate after the first vertical slice; do not trade safety or correctness for a calendar date.

Public launch checklist: real end-to-end demo; both advertised protocol bindings validated; supported subset documented; auth and policy negatives; secure export and secret scanning; clean dependency and image review; release artifacts signed with provenance/SBOM; README and examples independently reproduced; private history reviewed; maintainer explicitly authorizes visibility change and publication.
