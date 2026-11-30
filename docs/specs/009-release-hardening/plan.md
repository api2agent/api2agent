# SPEC-009 — implementation plan

Status: Approved for local release candidate implementation by the maintainer.

## Approach
Produce a local Linux amd64 OCI candidate from a clean commit and a verified executable distribution. Use digest-pinned images, portable Compose smoke tests, independent protocol clients and signed provenance. Keep the image, reports and trust materials separate from public publication.

## Sequence
1. Verify the Maven and Studio suites, independent MCP and A2A clients, selected conformance cases, the disposable identity provider and both Studio modes.
2. Build the OCI archive and generate a CycloneDX SBOM. Hash the archive and all referenced blobs. Sign and verify provenance that binds the source revision, archive, SBOM and image digest.
3. Scan runtime and build dependency descriptors, the assembled image and reachable Git history. Inventory licenses and record release-impacting findings or unavailable checks.
4. Load the actual OCI candidate into a clean container engine. Verify the installation with the exported Compose package and measure the synthetic reference workload.
5. Prepare English quickstart, contribution and private disclosure paths. Record the release decision and independent installation evidence after the maintainer reviews the candidate.

## Risks and rollback
Do not change public contracts without approval. Use a feature branch, isolated fixture and small commits. No irreversible upstream writes. Roll back by reverting reviewed change or restoring prior validated configuration.

## Approval and evidence
The [local candidate guide](local-candidate.md) defines commands and trust requirements. Record the actual protocol, supply-chain and load results in the candidate evidence after verification.
