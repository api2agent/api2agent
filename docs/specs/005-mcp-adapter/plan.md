# SPEC-005 — implementation plan

Status: Protocol contract and adapter verified locally, awaiting maintainer acceptance.

## Approach
Use the [protocol contract](protocol-contract.md) and its reviewed read fixture as the acceptance baseline. Add a subject-filtered catalog projection alongside secured execution. Carry the verified per-request context into the SDK list filter and call handler.

## Sequence
1. Inspect prerequisites and pinned official contracts; document version constraints and relevant ADRs.
2. Define narrow interfaces and fixtures; add executable failing acceptance and negative tests for each criterion.
3. Implement minimum supported behavior in cohesive modules; preserve shared policy, bounded resources and reproducibility.
4. Run relevant unit/integration/protocol/security gates, inspect diff, update documents and traceability.
5. Merge locally into `develop` after the gates pass. Verify the integrated result for maintainer review.

## Risks and rollback
Do not change public contracts without approval. Use a feature branch, isolated fixture and small commits. No irreversible upstream writes. Roll back by reverting reviewed change or restoring prior validated configuration.

## Approval and evidence
The contract increment selected Java SDK 2.2.0 and MCP 2025-11-25. The adapter uses a bounded HTTP layer over the SDK stateless server. The [interoperability record](interoperability.md) documents HTTP admission, per-request filtering, independent clients and conformance.
