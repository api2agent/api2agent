# Development status

The initial blueprint was planning-only. As of 28 November 2026, the foundation has local implementation evidence. The remaining specifications await individual approval.

| Spec | Status | Evidence |
| --- | --- | --- |
| SPEC-001 Foundation | In Progress | Local build, boundary checks, compatibility tests and HTTP fixture verified. Hosted CI and maintainer acceptance pending. |
| SPEC-002 Conversion | Proposed | Specification only |
| SPEC-003 Execution | Proposed | Specification only |
| SPEC-004 Security | Proposed | Specification only |
| SPEC-005 MCP | Proposed | Specification only |
| SPEC-006 A2A | Proposed | Specification only |
| SPEC-007 Studio and verification | Proposed | Specification only |
| SPEC-008 CLI and deployment | Proposed | Specification only |
| SPEC-009 Release hardening | Proposed | Specification only |

## Foundation verification on 28 November 2026

The baseline is `c6b7079` on `feature/000-project-blueprint`. The implementation is `277c557` on `feature/001-foundation`. Both commits have the repository-local author and committer required by AGENTS.md.

| Command or check | Result |
| --- | --- |
| `.\mvnw.cmd -B -ntp clean verify` | The three-project reactor passed on Windows. Five tests ran, with zero failures, errors or skips. Java 25.0.2 and Temurin 25.0.5.1+2 were exercised. |
| `git clone --local --single-branch --branch feature/001-foundation` followed by `.\mvnw.cmd -B -ntp "-Dmaven.repo.local=$repo" clean verify` | A clean local clone at `277c557` and a new Maven repository passed all five tests. The variable points to an empty directory outside the checkout. |
| `./mvnw -o -B -ntp "-Dmaven.repo.local=$repo" clean verify` | The POSIX wrapper also passed all five tests under Git Bash on Windows with the populated cache and offline dependency resolution. |
| `mvn -o -f <probe>/api2agent-core/pom.xml validate` | The isolated negative control failed with an Enforcer banned-dependency error for Spring Boot 4.2.0 in compile scope. The corresponding test-scope control passed. |
| `actionlint .github/workflows/verify.yml` | actionlint 1.7.12 passed. The Git index records the Unix wrapper as executable. |
| `mvnw.cmd -B -ntp -pl api2agent-tests org.apache.maven.plugins:maven-dependency-plugin:3.9.0:tree -DoutputType=json -DoutputFile=target/tree.json` | The resolved graph contains 68 external Maven coordinates. An OSV batch query for these exact coordinates and versions returned zero known findings on the verification date. This scope excludes build plugins, CI actions and the JDK. |
| `mvnw.cmd -B -ntp -pl api2agent-tests org.codehaus.mojo:license-maven-plugin:2.7.0:add-third-party -Dlicense.includedScopes=test` | Produced an inventory of the 68 verification dependencies. See the [matrix and license review](specs/001-foundation/plan.md). |
| `git diff --cached --check`, `gitleaks dir . --redact` and a staged-diff scan with `gitleaks stdin --redact` | Whitespace and secret checks passed for the baseline and foundation changes. Gitleaks 8.30.1 reported zero leaks in the scans. |

The build exercises the SDKs in process. Independent MCP/A2A clients, production authentication and deployment remain scheduled for their own specifications. The maintainer reviews the integrated changes on local `develop`. The first hosted CI result remains pending before acceptance. The next implementation item is the locally bounded OpenAPI conversion slice after SPEC-002 approval.
