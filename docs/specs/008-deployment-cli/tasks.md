# SPEC-008 — tasks

Branch: `feature/008-deployment-cli`

| Task | Trace | Work | Test/evidence | Status |
| --- | --- | --- | --- | --- |
| T1 | SPEC-008/R1, SPEC-008/AC1 | Build the CLI and run the local demo | `StudioHttpTest`, `DeploymentPackageTest`, executable `demo --check --json` | Verified locally |
| T2 | SPEC-008/R2, SPEC-008/AC2 | Export reproducible review-bound packages | `DeploymentPackageTest`, clean container export | Verified locally |
| T3 | SPEC-008/R3, SPEC-008/AC3 | Run independent protocol clients against a constrained deployment | `verify_deployment.py`, Compose on Linux amd64 Podman | Verified locally |
| T4 | SPEC-008/R4, SPEC-008/AC4 | Reject an altered package and absent or invalid credentials before startup | `DeploymentRuntimeTest`, `DeploymentPackageTest`, `verify_deployment.py` | Verified locally |
| T5 | All | Record gates and integrate for maintainer review | [Development status](../../DEVELOPMENT_STATUS.md) | Local verification recorded |

No task is complete until evidence is recorded.
