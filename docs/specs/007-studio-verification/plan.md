# SPEC-007 — implementation plan

Status: Implemented and verified locally, awaiting maintainer acceptance.

## Approach
Embed the React and TypeScript wizard in a loopback Studio launcher. Apply the shared administration boundary on every Studio request. Use temporary isolated protocol listeners to exercise MCP and A2A, with both listeners backed by the reviewed REST executor.

## Sequence
1. Inspect prerequisites and pinned official contracts; document version constraints and relevant ADRs.
2. Define narrow interfaces and fixtures; add executable failing acceptance and negative tests for each criterion.
3. Implement minimum supported behavior in cohesive modules; preserve shared policy, bounded resources and reproducibility.
4. Run relevant unit/integration/protocol/security gates, inspect diff, update documents and traceability.
5. Record the checks and merge locally into `develop` for maintainer review.

## Risks and rollback
Do not change public contracts without approval. Use a feature branch, isolated fixture and small commits. No irreversible upstream writes. Roll back by reverting reviewed change or restoring prior validated configuration.

## Approval and evidence
The [Studio guide](usage.md) records the operator and verification workflow. The [development status](../../DEVELOPMENT_STATUS.md) records observed results.
