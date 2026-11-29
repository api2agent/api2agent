# SPEC-006 — tasks

Contract branch: `feature/006-a2a-contract`. Adapter branch: `feature/006-a2a-adapter`.

| Task | Trace | Work | Test/evidence | Status |
| --- | --- | --- | --- | --- |
| T0 | SPEC-006/R1–R3 | Pin the binding and extension URI, define card, catalog, invocation and errors | [Versioned contract](../../extensions/structured-invocation/v1.md), `A2aContractTest` | Contract verified locally |
| T1 | SPEC-006/R1, SPEC-006/AC1 | Serve the public Agent Card and authorized catalog | `A2aHttpTest`, [client and TCK checks](interoperability.md#results) | Verified locally |
| T2 | SPEC-006/R2, SPEC-006/AC2 | Invoke reviewed reads and map immediate responses | `A2aHttpTest`, [independent client](interoperability.md#results) | Verified locally |
| T3 | SPEC-006/R3, SPEC-006/AC3 | Map failures and preserve outbound isolation | `A2aHttpTest`, [failure and counter evidence](interoperability.md#results) | Verified locally |
| T4 | All | Run checks, review the diff and record results | [Development status](../../DEVELOPMENT_STATUS.md) | Local checks and review complete |

No task is complete until evidence is recorded.
