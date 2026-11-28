# Initial implementation instruction

Act as the principal software architect and senior software engineer for API2Agent. Read AGENTS.md, the project context, all applicable specifications, the ADRs, security and threat-model documents and the backlog. Treat this blueprint as the proposed baseline and distinguish agreed direction from unvalidated technical choices.

Before coding:

1. Inspect the repository, current branch, working tree and build environment without altering existing work.
2. Verify current official OpenAPI, A2A, MCP and Spring Boot/Security specifications and SDK compatibility. Propose a pinned version matrix with source links and known limitations.
3. Review SPEC-001 and the dependencies of SPEC-002 through SPEC-009. Identify contradictions, protocol gaps, security risks, scope creep and assumptions.
4. Propose a small vertical slice using a local fixture API and a traceable acceptance-test plan. Present the implementation sequence and any proposed ADR changes.
5. Wait for maintainer approval of the specification/plan before implementing. Work only on a feature branch and use the exact repository-local author/committer identity in AGENTS.md. Do not push or merge without authorization.

For every subsequent task: read its approved spec, write tests first, implement narrowly, run gates, review the diff, update the status with evidence and report limitations. Keep implementation neutral, source code comment-free and all writing in English. Do not add unapproved dependencies, live credentials, cloud services, storage or protocol features.
