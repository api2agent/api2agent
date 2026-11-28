# SPEC-003 — tasks

Contract branch: `feature/003-execution-security-contract`. Executor branch: `feature/003-rest-execution`.

| Task | Trace | Work | Test/evidence | Status |
| --- | --- | --- | --- | --- |
| T0 | SPEC-003/R1–R4 | Define execution order, security ownership, transport feasibility and expected observations | [Execution contract and decision table](execution-contract.md) | Design complete |
| T1 | SPEC-003/R1, SPEC-003/AC1 | Validate and serialize reviewed arguments | [Raw request](../../../api2agent-rest/src/test/java/io/api2agent/rest/RestExecutorTest.java), [serialization and dialect cases](../../../api2agent-rest/src/test/java/io/api2agent/rest/SerializationAndProjectionTest.java) | Verified locally |
| T2 | SPEC-003/R2, SPEC-003/AC2 | Enforce operation, identity, destination and credential ordering | [Early denial, redirects and TLS](../../../api2agent-rest/src/test/java/io/api2agent/rest/ExecutionDecisionsTest.java) | Verified locally |
| T3 | SPEC-003/R3, SPEC-003/AC3 | Bound execution and report ambiguous writes | [Limits, cancellation and single attempt](../../../api2agent-rest/src/test/java/io/api2agent/rest/ExecutionDecisionsTest.java) | Verified locally |
| T4 | SPEC-003/R4, SPEC-003/AC4 | Normalize status, validate and project output, and sanitize events | [Status and audit](../../../api2agent-rest/src/test/java/io/api2agent/rest/ExecutionDecisionsTest.java), [projection and schema](../../../api2agent-rest/src/test/java/io/api2agent/rest/SerializationAndProjectionTest.java) | Verified locally |
| T5 | All | Run gates, inspect diff and record evidence | [Development status](../../DEVELOPMENT_STATUS.md) | Local gates complete |

No task is complete until evidence is recorded.
