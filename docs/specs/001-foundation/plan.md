# SPEC-001 implementation plan

The maintainer approved the foundation scope on 28 November 2026.

| Trace | Implementation and verification |
| --- | --- |
| AC1 | Build on Java 25 with the checksum-pinned Maven Wrapper. Exercise the protocol SDKs, parser and schema validator on one test classpath alongside Spring Boot and Security. Record the resolved versions, protocol targets and limitations. |
| AC2 | Start with a framework-independent core and a test harness. Check the core dependency boundary in the Maven build. Run the same wrapper verification in a read-only CI job. |
| AC3 | Work on the foundation feature branch. Review the staged paths, source conventions and verified author and committer before delivery. Preserve the upstream Apache notices in the wrapper scripts. |
| AC4 | Run a synthetic read against a loopback REST fixture on an ephemeral port. Exercise it through an HTTP client and verify status, content type and deterministic JSON. |

Use Java 25 and Maven 3.9.14 for the foundation. The wrapper downloads the Maven binary distribution from Maven Central and checks its SHA-256 digest. Continuous integration uses Temurin on Linux. Local verification also covers the Windows launcher. Both use the same root build.

The foundation establishes dependency compatibility and local test infrastructure. Production binding interoperability, authorization, UOM serialization and safe handling of untrusted imports belong to subsequent feature specifications. The fixture uses synthetic data only. Reverting the foundation branch has no upstream or deployment side effects.

## Verified dependency matrix

| Component | Version | Foundation check |
| --- | --- | --- |
| JDK, Maven and Apache Maven Wrapper | Java 25, Maven 3.9.14, Wrapper 3.3.4 | Enforce Java 25 and Maven 3.9.14 in the reactor. Verify the downloaded Maven archive against the pinned SHA-256. |
| Spring Boot and Spring Security | 4.2.0 and 7.2.0 | Start a non-web application context and retrieve a registered security authority. |
| MCP Java SDK | 2.2.0 | Construct the Streamable HTTP client transport and check its advertised support for revision 2025-11-25. |
| A2A Java SDK | 1.5.1.Final | Check the JSON-RPC interface default of 1.0 and the client configuration with redirects disabled. |
| Swagger Parser V3 | 2.1.49 | Parse synthetic in-memory OpenAPI 3.0.3 and 3.1.0 documents. |
| NetworkNT JSON Schema Validator | 3.0.9 | Exercise Draft 2020-12 tuple validation with allowed and rejected inputs. |
| JUnit Jupiter | 6.1.3 | Run the compatibility and local HTTP fixture suites. |

Spring Boot's dependency management selects Jackson Databind 2.21.8 on the parser side and 3.1.8 in the Jackson 3 family. The five tests exercise these libraries together for the cases above. Dialect details, supported serialization options, the public configuration format and extension ownership remain feature-level decisions. The network clients are constructed locally. The first independent protocol round trips belong to SPEC-005 and SPEC-006.

Upstream references for this matrix include the [Spring Boot requirements](https://docs.spring.io/spring-boot/system-requirements.html), [Maven Wrapper](https://maven.apache.org/wrapper/), [MCP SDK release](https://github.com/modelcontextprotocol/java-sdk/tree/v2.2.0), [A2A SDK release](https://github.com/a2aproject/a2a-java/tree/v1.5.1.Final), [OpenAPI versions](https://spec.openapis.org/oas/), [Swagger Parser](https://github.com/swagger-api/swagger-parser) and [schema validator](https://github.com/networknt/json-schema-validator).

The inventory for the verification module contains 68 resolved dependencies. The MCP SDK declares MIT. Spring, the A2A SDK, Swagger Parser and NetworkNT declare Apache-2.0. The test graph includes EPL-2.0 and dual-licensed Jakarta artifacts. These dependencies have test scope. Re-evaluate the distributed dependency graph and notices when implementing production adapters.
