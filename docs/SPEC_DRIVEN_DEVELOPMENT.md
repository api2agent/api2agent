# Spec-Driven Development

## Source of truth

AGENTS.md defines engineering rules; product vision and ADRs establish constraints. A numbered feature spec under docs/specs defines bounded behavior. A plan describes implementation and a task list tracks evidence. Do not code from exploratory chat or assume examples are final schemas. Initial feature specs in this package are Proposed, not approved. Maintainer approval is required before implementation. If a spec conflicts with an ADR/security requirement, propose a revision first.

## Lifecycle

1. Specify: user problem, scope/non-goals, functional and non-functional requirements with stable IDs, observable scenarios, failure behavior, security/privacy, contracts, dependencies and unknowns. Review and approve.
2. Plan: map to modules and interfaces, version dependencies and official references, migration/rollback, threat changes, test strategy. No implementation until material decisions resolved.
3. Tasks: decompose into vertical, independently reviewable tasks. Link each to requirement/acceptance IDs. Branch `feature/<id>-<slug>`. Capture baseline tests.
4. Test first: write executable acceptance/negative tests where feasible; observe expected failure; implement the smallest complete change; refactor without changing behavior. For scaffolding or non-code, record an equivalent validation gate.
5. Verify: run relevant checks and independent protocol clients where applicable; review security/compatibility, inspect diffs, log real output. No manufactured results or silent omissions.
6. Deliver: update docs and DEVELOPMENT_STATUS with traceability, limitations and next work. Commit under the required identity, merge locally into `develop` after local verification, and check the integrated result. The maintainer reviews from `develop`. Push, pull requests, promotion to another branch and publication require explicit authorization. Mark Accepted only after review and evidence.

## Spec state

Proposed -> Approved -> In Progress -> Verified -> Accepted. Rejected/Superseded available. Record approval and date only when actually given. Changes after approval require documented delta and reapproval for material behavior. ADRs are immutable decision records; supersede rather than silently edit accepted history. Use templates in docs/templates. Feature specs use IDs such as SPEC-003/R1 and SPEC-003/AC1. Backlog and test matrix must map to these IDs. No unapproved scope expansion.

## Example acceptance format

Given a caller lacks permission for an operation, when they invoke it through an enabled protocol, then the runtime rejects it with the protocol-appropriate denial and the fixture upstream receives zero requests. The test must prove both the response and no side effect.

## Reference verification

Before implementation, check pinned protocol versions and compatibility against official sources: https://spec.openapis.org/oas/ ; https://a2a-protocol.org/ ; https://github.com/a2aproject/a2a-java ; https://github.com/a2aproject/a2a-tck ; https://modelcontextprotocol.io/specification ; https://github.com/modelcontextprotocol/java-sdk ; https://github.com/modelcontextprotocol/inspector ; https://docs.spring.io/spring-security/reference/ ; https://docs.spring.io/spring-boot/ ; https://cheatsheetseries.owasp.org/ ; https://docs.docker.com/compose/how-tos/use-secrets/ ; https://www.rfc-editor.org/rfc/rfc8693 . These are reference entry points, not a current compatibility audit. Record verified versions and exact links in plan/ADR. Do not rely on historical model or vendor claims.
