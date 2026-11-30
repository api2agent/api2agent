# SPEC-007 — tasks

Branch: `feature/007-studio-verification`

| Task | Trace | Work | Test/evidence | Status |
| --- | --- | --- | --- | --- |
| T1 | SPEC-007/R1, SPEC-007/AC1 | Import OpenAPI and record reviewed connection and permission settings | `StudioHttpTest`, React model tests | Verified locally |
| T2 | SPEC-007/R2, SPEC-007/AC2 | Inspect active protocol contracts and map typed arguments | `StudioProtocolRuntimeTest`, Chromium wizard | Verified locally |
| T3 | SPEC-007/R3, SPEC-007/AC3 | Verify an isolated fixture and an explicitly approved HTTPS sandbox | `StudioHttpTest`, `StudioLiveFixture`, Chromium wizard | Verified locally |
| T4 | SPEC-007/R4, SPEC-007/AC4 | Protect local sessions and credentials and disable production access | `StudioHttpTest`, `StudioLiveFixture`, Chromium storage check | Verified locally |
| T5 | All | Run checks and record evidence | [Development status](../../DEVELOPMENT_STATUS.md) | Local checks and review complete |

No task is complete until evidence is recorded.

The corrective work uses the [guided setup plan](ux-plan.md) and the [UX verification matrix](ux-evidence.md). Maintainer visual acceptance is part of the publication gate.
