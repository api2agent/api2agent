# SPEC-005 — implementation plan

Status: Protocol contract defined. Adapter implementation awaits approval.

## Approach
Use the [protocol contract](protocol-contract.md) and its reviewed read fixture as the acceptance baseline. Add a subject-filtered catalog projection alongside secured execution. Carry the verified per-request context into the SDK list filter and call handler.

## Sequence
1. Inspect prerequisites and pinned official contracts; document version constraints and relevant ADRs.
2. Define narrow interfaces and fixtures; add executable failing acceptance and negative tests for each criterion.
3. Implement minimum supported behavior in cohesive modules; preserve shared policy, bounded resources and reproducibility.
4. Run relevant unit/integration/protocol/security gates, inspect diff, update documents and traceability.
5. Report results and residual gaps; maintainer review before merge.

## Risks and rollback
Do not change public contracts without approval. Use a feature branch, isolated fixture and small commits. No irreversible upstream writes. Roll back by reverting reviewed change or restoring prior validated configuration.

## Approval and evidence
The contract increment selected Java SDK 2.2.0 and MCP 2025-11-25. The adapter increment owns HTTP challenges, SDK behavior and interoperability evidence with pinned independent clients.
