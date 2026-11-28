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
