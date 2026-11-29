# SPEC-004 — tasks

Branch: `feature/004-security`

| Task | Trace | Work | Test/evidence | Status |
| --- | --- | --- | --- | --- |
| T1 | SPEC-004/R1, SPEC-004/AC1 | Verify JWT and enforce principal, service identity and resource grants | [Inbound cases](../../../api2agent-security/src/test/java/io/api2agent/security/InboundSecurityTest.java), [Keycloak fixture](keycloak-fixture.md) | Verified locally |
| T2 | SPEC-004/R2, SPEC-004/AC2 | Resolve approved references and scope outbound credentials | [Secret providers](../../../api2agent-security/src/test/java/io/api2agent/security/SecretProvidersTest.java), [mounted credential and audit](../../../api2agent-security/src/test/java/io/api2agent/security/SecurityRuntimeTest.java) | Verified locally |
| T3 | SPEC-004/R3, SPEC-004/AC3 | Separate token routes and scope, bound and refresh credentials | [OAuth cases](../../../api2agent-security/src/test/java/io/api2agent/security/ScopedCredentialsTest.java), [HTTPS and redirects](../../../api2agent-rest/src/test/java/io/api2agent/rest/ExecutionDecisionsTest.java) | Verified locally |
| T4 | SPEC-004/R4, SPEC-004/AC4 | Enforce address, import, argument, secret path and local browser boundaries | [Peer policy](../../../api2agent-rest/src/test/java/io/api2agent/rest/OutboundNetworkTest.java), [browser guard](../../../api2agent-security/src/test/java/io/api2agent/security/AdminBoundaryTest.java), [import and reserved headers](../../../api2agent-openapi/src/test/java/io/api2agent/openapi/CatalogConversionTest.java) | Verified locally |
| T5 | All | Verify the build and review dependency, secret and source checks | [Development status](../../DEVELOPMENT_STATUS.md) | Local gates complete |

No task is complete until evidence is recorded.
