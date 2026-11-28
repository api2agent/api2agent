# SPEC-004 — implementation plan

Status: Proposed; approve spec before implementation.

## Approach
Use Keycloak fixture; test shared-identity boundaries; explicitly exclude individual-resource delegation; verify MCP auth requirements with SPEC-005.

## Sequence
1. Inspect prerequisites and pinned official contracts; document version constraints and relevant ADRs.
2. Define narrow interfaces and fixtures; add executable failing acceptance and negative tests for each criterion.
3. Implement minimum supported behavior in cohesive modules; preserve shared policy, bounded resources and reproducibility.
4. Run relevant unit/integration/protocol/security gates, inspect diff, update documents and traceability.
5. Report results and residual gaps; maintainer review before merge.

## Risks and rollback
Do not change public contracts without approval. Use a feature branch, isolated fixture and small commits. No irreversible upstream writes. Roll back by reverting reviewed change or restoring prior validated configuration.

## Approval and evidence
Pending. Record exact modules, versions, commands and results after inspection.
