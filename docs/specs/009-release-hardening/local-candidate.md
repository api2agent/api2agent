# Local release candidate

Use this procedure from a clean, committed API2Agent checkout. It covers the local supply-chain checks for [SPEC-009](spec.md).

## Prerequisites

- Java 25 and the Maven wrapper for the application build. Python 3.12 or later for the candidate command.
- [Podman 5.8.5](https://github.com/containers/podman/releases/tag/v5.8.5), with a running Linux container engine. The candidate targets Linux on AMD64.
- [Trivy 0.74.0](https://github.com/aquasecurity/trivy/releases/tag/v0.74.0), [Gitleaks 8.30.1](https://github.com/gitleaks/gitleaks/releases/tag/v8.30.1) and [Cosign 3.1.4](https://github.com/sigstore/cosign/releases/tag/v3.1.4) on PATH. Verify downloaded binaries against the upstream release checksums or signatures. Allow disk space for the extracted OCI image and Trivy databases. The first scan downloads vulnerability and Java databases.
- A new output directory outside the worktree. Use a parent directory accessible only to the operator because scanner reports may contain sensitive repository or image details.

## Build and verify

On Windows PowerShell:

```powershell
.\mvnw.cmd clean verify
$Candidate = Join-Path $env:TEMP "api2agent-candidate-$([guid]::NewGuid())"
python scripts/release_candidate.py build --output $Candidate --ephemeral-key
Get-Content (Join-Path $Candidate gate.json)
python scripts/release_candidate.py verify --output $Candidate --public-key (Join-Path $Candidate candidate.pub)
```

On Linux:

```sh
./mvnw clean verify
candidate="$(mktemp -d)/candidate"
python3 scripts/release_candidate.py build --output "$candidate" --ephemeral-key
cat "$candidate/gate.json"
python3 scripts/release_candidate.py verify --output "$candidate" --public-key "$candidate/candidate.pub"
```

Run the wrapper successfully before creating the candidate. The candidate command packages the executable JAR already in the build directory and records its SHA-256. The source revision identifies the checkout used for the image recipe. A reused JAR may represent an earlier build, so retain the fresh Maven output and check the JAR hash when reviewing evidence.

For operator signing, replace `--ephemeral-key` with `--signing-key /secure/path/release.key --public-key /secure/path/release.pub`. Keep both keys outside the worktree. Supply a private key password through the operator environment or Cosign's prompt. Use a separately trusted copy of the operator public key for verification. The ephemeral key is removed after signing and its exported public key supports local rehearsal only.

## Evidence and gates

- `api2agent.oci.tar` contains the local image and `api2agent.cdx.json` contains its CycloneDX SBOM. The verifier checks the manifest digest, every referenced blob, and the archive and SBOM digests in the signed statement.
- `provenance.json` is an in-toto statement with an API2Agent local predicate. It records the checkout, platform, built image ID, Dockerfile and JAR hashes, tool versions, and signing mode. `provenance.sigstore.json` is a detached Cosign bundle signed with the selected key. It uses no transparency log or timestamp authority.
- `gate.json` records the local result. Trivy checks the executable JAR, tracked Maven and npm dependency descriptors and assembled image for high or critical vulnerabilities. Each vulnerability scan requires package inventory for its expected package types. The gate also records the image's secret scan and license inventory. Maven descriptor analysis covers supported compile and runtime scopes. Build plugins and Maven test dependencies require separate review. Gitleaks reviews commit patches reachable from local refs and HEAD, with output redacted. `history-refs.txt` enumerates the refs present at scan time. Historical branches absent from this clone and objects unreachable from the scanned refs require separate review. Keep scanner reports and references in private evidence storage.
- The command exits zero when the local checks pass, one for a failed scan gate and two for command or verification errors. A verified signature can accompany a blocked scan gate. Review lower-severity vulnerabilities, licenses, test and performance evidence separately before recording the release decision.

The OCI candidate uses the deployment-level health check described in the deployment documentation. Local evidence substantiates the selected build and scans. Hosted CI, trusted release signing, independent installation feedback, license review and the maintainer's explicit go/no-go remain publication gates. Registry publication and a release require separate maintainer authorization.
