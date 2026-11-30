# SPEC-009 — tasks

Branch: `feature/009-release-hardening`

| Task | Trace | Work | Test/evidence | Status |
| --- | --- | --- | --- | --- |
| T1 | SPEC-009/R1, SPEC-009/AC1 | Run the reactor and independent protocol suites | [Candidate evidence](candidate-evidence.md) | Verified locally |
| T2 | SPEC-009/R2, SPEC-009/AC2 | Build, sign, verify and scan the OCI candidate | `release_candidate_test.py`, local candidate gate | Verified locally with ephemeral signing key |
| T3 | SPEC-009/R3, SPEC-009/AC3 | Document quickstart, compatibility, contribution and disclosure | CLI demo, Compose exercise, README | Verified locally, independent installation pending |
| T4 | SPEC-009/R4, SPEC-009/AC4 | Measure reference deployment and record launch decision | [Reference workload](candidate-evidence.md#installation-and-reference-workload) | Measurements recorded, maintainer decision pending |
| T5 | All | Record scope, exceptions and remaining release gates | [Publication decision](candidate-evidence.md#publication-decision) | Local evidence recorded |

No task is complete until evidence is recorded.
