# SPEC-001 — tasks

Branch: `feature/001-foundation`

| Task | Trace | Work | Test/evidence | Status |
| --- | --- | --- | --- | --- |
| T1 | SPEC-001/R1, SPEC-001/AC1 | Compile and exercise the pinned matrix in a fresh checkout | Four compatibility tests passed at `277c557`. See [versions](plan.md). | Verified locally |
| T2 | SPEC-001/R2, SPEC-001/AC2 | Enforce the core dependency boundary and configure read-only CI | In a separate probe, adding Spring Boot in compile scope failed Maven validation. The same test-scope dependency passed. The workflow passed actionlint. | Hosted CI pending |
| T3 | SPEC-001/R3, SPEC-001/AC3 | Inspect branch, commit identity and conventions | `git log -1 --format=fuller 277c557` confirmed the required author and committer. The implementation and tests were reviewed on the feature branch. | Verified locally |
| T4 | SPEC-001/R4, SPEC-001/AC4 | Test repeatable reads against a local synthetic service | The test first failed to compile because the fixture was missing. After implementation, two HTTP GET requests returned the expected content type, status and JSON. | Verified locally |
| T5 | All | Run build, dependency and secret checks and record evidence | [Verification record](../../DEVELOPMENT_STATUS.md). | Local checks complete, maintainer review pending |

No task is complete until evidence is recorded.
