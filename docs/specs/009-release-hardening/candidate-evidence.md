# Local release candidate evidence

- Date `30 November 2026`
- Source commit `47fc2b8a177bfc73d0d69dd9ffd4c092800d2940`
- OCI manifest `sha256:f5cb727026f5395a1abbdd74ec00d9d77cfcded3342e7fe321646e8488cd62dc`
- Executable JAR `sha256:ac9d5d1f117f04376ac1ce0d707b355e56e383fb296d833b39efe0f25f72c5e6`

| Check | Observed result |
| --- | --- |
| Windows reactor | `.\mvnw.cmd -o -B -ntp clean verify` passed 95 JVM and six TypeScript tests with no failures or skips. A separate clean checkout produced an identical executable JAR with `clean package -DskipTests`. |
| Local candidate tests | `python -B scripts/release_candidate_test.py` passed four tests, including archive tampering and insufficient scanner coverage. |
| Studio and identity | Chromium 158 passed the Mock wizard for both protocols, including the configuration download and sign-out. `StudioLiveFixture` passed real HTTPS requests and credential reflection checks. Keycloak 26.7.3 accepted the configured audience and rejected a second audience. |
| MCP | Python SDK 1.30.0 and Inspector 2.17.0 passed the isolated interoperability cases. Conformance CLI 0.1.16 passed five selected scenarios. The suite scope and omitted capabilities are documented in the [MCP evidence](../005-mcp-adapter/interoperability.md). |
| A2A | Python SDK 1.3.1 passed the structured round trip. The selected TCK cases at `5daf0144b4a4adbdefb62180739b13c5bd7d8196` reported 22 passed, one skipped and one deselected. HTTP 415 is covered by JVM assertions. Persisted task cancellation is outside the immediate-message profile. |
| OCI, SBOM and signature | Podman client 5.8.5 built the Linux amd64 image. Trivy 0.74.0 generated the CycloneDX SBOM. Cosign 3.1.4 verified the signed in-toto statement and its archive, manifest and SBOM subjects using an ephemeral local key. |
| Dependency and image scans | Trivy found zero high or critical findings in the reported 76 packaged Java components, 108 OS packages, 255 Maven entries and 49 npm entries. Studio npm audit reported zero findings. The image secret scan and the license inventory completed. |
| Git history | Gitleaks 8.30.1 scanned 22 reachable commits with no leaks. The candidate retains the exact ref list and scan output. |

## Installation and reference workload

The exact OCI archive loaded into a rootless Linux amd64 Podman 5.8.1 server with Docker Compose 2.40.3, eight VM CPUs and cgroup v2. The runtime used the generated Compose service with the fixture trust store and local image as test inputs. The runtime limits were 512 MiB, two CPUs and 128 PIDs. The deployment VM did not compile Java. `verify_deployment.py --engine podman --image IMAGE --samples 20 --benchmark` exercised the fixture and checked startup failures, read-only mounts, dropped capabilities, health and absence of Studio on the production listener.

- Startup took 2.69 s. Twenty sequential invocations per protocol recorded p95 of 88.78 ms for MCP and 79.09 ms for A2A.
- The 120.73 s paced MCP run accepted all 100 invocations at concurrency four. Its p95 was 148.35 ms. Across 25 cgroup samples, memory rose from 133,402,624 to 138,391,552 bytes with a peak of 142,491,648 bytes.
- The burst at concurrency eight accepted 60 requests and rate-limited 12. The upstream observed 200 requests in total, each with the expected mounted key and no caller Authorization header. This is a short synthetic reference workload.

## Candidate with guided Studio

- Date `30 November 2026`
- Source commit `5adad67b44b52d565314af3275f6d88eff1ea84e`
- OCI manifest `sha256:ab5f89b272e42ce3c85577bab01c5e7ebde5621fa81b0f7f3ec25677dfaa4c98`
- Executable JAR `sha256:013d5e9e7e434895fb7b2d8378d5c4dca1c9b193b3eef64b681545dca7e968a6`

| Check | Observed result |
| --- | --- |
| Integrated `develop` | `.\mvnw.cmd -o -B -ntp clean verify` passed 101 JVM and six TypeScript tests at merge `3b39296`. |
| Studio | The clean reactor with both browser fixtures enabled passed 103 JVM and six TypeScript tests. Chromium verified Mock and Live for both protocols. The automated accessibility pass reported no violations on 11 screens. See [Studio acceptance evidence](../007-studio-verification/ux-evidence.md). |
| Executable CLI | `java -jar JAR demo --check --json` returned `DEMO_VERIFIED` for the bundled MCP and A2A fixtures. |
| Local candidate | `python -B scripts/release_candidate.py build --output DIRECTORY --ephemeral-key` passed image, dependency and secret scans and generated the CycloneDX SBOM and license inventory. Cosign verified the signature and the archive, manifest and SBOM subjects using the local candidate key. The dependency scans covered 75 packaged Java components, 108 OS packages, 253 Maven entries and 49 npm entries. |
| Candidate verifier | `python -B scripts/release_candidate_test.py` passed all four tests. |
| Linux installation | `verify_deployment.py --engine podman --image IMAGE --samples 5` started the signed OCI image through Compose on rootless Podman. The independent SDKs completed five MCP and five A2A calls. All ten HTTPS requests used the expected mounted key without forwarding caller authorization. The suite checked runtime health, container restrictions and startup denials. |

## Publication decision

The local candidate gate passed. Publication remains blocked pending the corrected Studio visual review, independent human installation feedback, hosted CI, distribution license review, trusted release signing, verification of the private vulnerability channel and the maintainer's explicit go/no-go. See the [local candidate procedure](local-candidate.md).
