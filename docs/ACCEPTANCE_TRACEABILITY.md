# Initial acceptance traceability

The foundation links to executable checks and their results. Later test IDs are proposed until their feature supplies evidence.

| Requirement | Acceptance | Proposed test ID | Status |
| --- | --- | --- | --- |
| SPEC-001/R1 | SPEC-001/AC1 | [DependencyCompatibilityTest](../api2agent-tests/src/test/java/io/api2agent/foundation/DependencyCompatibilityTest.java) | Verified in a fresh checkout |
| SPEC-001/R2 | SPEC-001/AC2 | [Core dependency rule](../api2agent-core/pom.xml), [CI job](../.github/workflows/verify.yml) | Verified locally, hosted run pending |
| SPEC-001/R3 | SPEC-001/AC3 | [Branch and commit inspection](specs/001-foundation/tasks.md) | Verified locally |
| SPEC-001/R4 | SPEC-001/AC4 | [ProductFixtureTest](../api2agent-tests/src/test/java/io/api2agent/foundation/ProductFixtureTest.java) | Verified on loopback |
| SPEC-002/R1 | SPEC-002/AC1 | [CatalogConversionTest](../api2agent-openapi/src/test/java/io/api2agent/openapi/CatalogConversionTest.java) | Verified locally |
| SPEC-002/R2 | SPEC-002/AC2 | [CatalogConversionTest](../api2agent-openapi/src/test/java/io/api2agent/openapi/CatalogConversionTest.java) | Verified locally |
| SPEC-002/R3 | SPEC-002/AC3 | [CatalogConversionTest](../api2agent-openapi/src/test/java/io/api2agent/openapi/CatalogConversionTest.java) | Verified locally |
| SPEC-002/R4 | SPEC-002/AC4 | [CatalogConversionTest](../api2agent-openapi/src/test/java/io/api2agent/openapi/CatalogConversionTest.java) | Verified locally |
| SPEC-003/R1 | SPEC-003/AC1 | [Raw request and serialization evidence](specs/003-rest-execution/tasks.md) | Verified on loopback and serializer fixture |
| SPEC-003/R2 | SPEC-003/AC2 | [Authorization, credential counts and TLS evidence](specs/003-rest-execution/tasks.md) | Verified on loopback |
| SPEC-003/R3 | SPEC-003/AC3 | [Limits and ambiguous-write evidence](specs/003-rest-execution/tasks.md) | Verified on loopback |
| SPEC-003/R4 | SPEC-003/AC4 | [Status, schema, projection and audit evidence](specs/003-rest-execution/tasks.md) | Verified on loopback |
| SPEC-004/R1 | SPEC-004/AC1 | [Verified caller and grant evidence](specs/004-security/tasks.md) | Verified with signed fixtures and local Keycloak |
| SPEC-004/R2 | SPEC-004/AC2 | [Secret and outbound credential evidence](specs/004-security/tasks.md) | Verified locally |
| SPEC-004/R3 | SPEC-004/AC3 | [Token lifetime, isolation and HTTPS evidence](specs/004-security/tasks.md) | Verified locally |
| SPEC-004/R4 | SPEC-004/AC4 | [Address, input, secret path and browser checks](specs/004-security/tasks.md) | Verified at the transport and administration guard boundaries |
| SPEC-005/R1 | SPEC-005/AC1 | `McpEndpointTest`, [client discovery](specs/005-mcp-adapter/interoperability.md#recorded-results) | Verified locally |
| SPEC-005/R2 | SPEC-005/AC2 | `McpEndpointTest`, [client round trips and conformance](specs/005-mcp-adapter/interoperability.md#recorded-results) | Verified locally |
| SPEC-005/R3 | SPEC-005/AC3 | `McpEndpointTest`, [tool failures and counters](specs/005-mcp-adapter/interoperability.md#recorded-results) | Verified locally |
| SPEC-006/R1 | SPEC-006/AC1 | `A2aHttpTest`, [Agent Card and TCK results](specs/006-a2a-adapter/interoperability.md#results) | Verified locally |
| SPEC-006/R2 | SPEC-006/AC2 | `A2aHttpTest`, [independent client round trip](specs/006-a2a-adapter/interoperability.md#results) | Verified locally |
| SPEC-006/R3 | SPEC-006/AC3 | `A2aHttpTest`, [failure and call-count evidence](specs/006-a2a-adapter/interoperability.md#results) | Verified locally |
| SPEC-007/R1 | SPEC-007/AC1 | `StudioHttpTest`, reviewed configuration and Chromium wizard | Verified locally |
| SPEC-007/R2 | SPEC-007/AC2 | `StudioProtocolRuntimeTest`, contract inspection and typed arguments in Chromium | Verified locally |
| SPEC-007/R3 | SPEC-007/AC3 | `StudioLiveFixture`, [Mock and Live checks](specs/007-studio-verification/usage.md#verification-commands) | Verified locally |
| SPEC-007/R4 | SPEC-007/AC4 | `StudioHttpTest`, HTTPS credential reflection and browser storage checks | Verified locally |
| SPEC-007 corrective UX | UX-01 through UX-24 | [Studio UX verification matrix](specs/007-studio-verification/ux-evidence.md) | Local evidence recorded, visual approval pending |
| SPEC-008/R1 | SPEC-008/AC1 | `StudioHttpTest`, `DeploymentPackageTest`, executable demo | Verified locally |
| SPEC-008/R2 | SPEC-008/AC2 | `DeploymentPackageTest`, reproducible secret-free package | Verified locally |
| SPEC-008/R3 | SPEC-008/AC3 | `verify_deployment.py`, independent MCP and A2A clients | Verified locally |
| SPEC-008/R4 | SPEC-008/AC4 | `DeploymentRuntimeTest`, `DeploymentPackageTest`, startup refusals in Compose fixture | Verified locally |
| SPEC-009/R1 | SPEC-009/AC1 | [Reactor and independent protocol suites](specs/009-release-hardening/candidate-evidence.md) | Verified locally |
| SPEC-009/R2 | SPEC-009/AC2 | OCI archive, SBOM, signed provenance and scans | Verified locally with ephemeral key |
| SPEC-009/R3 | SPEC-009/AC3 | README quickstart and Compose fixture | Verified locally, independent installation pending |
| SPEC-009/R4 | SPEC-009/AC4 | [Reference workload and launch gates](specs/009-release-hardening/candidate-evidence.md#publication-decision) | Maintainer decision pending |
