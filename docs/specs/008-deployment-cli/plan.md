# SPEC-008 — implementation plan

Status: Approved for implementation by the maintainer.

## Approach
Package the existing Studio and the production composition in an executable Java distribution. Use the Studio review as the source of approved operations and require a separate operator file for inbound trust, subjects, service identities, certificate-backed destinations and permanent credential references. Keep the container data plane isolated from Studio.

## Deployment contract

| Command | Contract |
| --- | --- |
| `demo [--check]` | Launch local Studio with the synthetic product source or run the isolated MCP and A2A fixture checks headlessly. |
| `init --review FILE --output FILE` | Generate an editable operator configuration template from a verified Studio review. |
| `export --review FILE --deployment FILE --output DIRECTORY` | Validate the versioned review and operator settings and write a new portable package. |
| `doctor [--package DIRECTORY --secrets DIRECTORY] [--json]` | Check the command environment or validate a package and its required secret mounts before startup. |
| `serve --package DIRECTORY --secrets DIRECTORY [--bind ADDRESS] [--port PORT] [--json]` | Validate the package, then start the production adapters with the shared inbound and outbound policy. |

The v1 package contains `config.json`, `policy.json`, `operations.json`, `openapi-snapshot.json`, `lock.json`, `compose.yaml` and `README.md`. The lock binds the version, source review digest, packaged file digests and pinned OCI runtime reference. The snapshot derives from normalized, reviewed operations and contains no original source document or text descriptions. The production policy fixes the reviewed protocols, destination, output projection, concrete route and non-path argument profile per operation. Operator inputs add approved numeric peers, the inbound RSA public key and audience origin, caller subjects, a service identity and file references scoped to selected schemes. The export excludes temporary session values, fixture destinations and secret files.

## Sequence
1. Pin the command, policy and package contract and exercise failed startup and package tampering in acceptance tests.
2. Implement the CLI, Studio fixture entry point, canonical package reader/writer and production composition.
3. Run a non-root OCI image against an isolated HTTPS upstream with mounted synthetic credentials and independent protocol clients. Verify denial and health behavior.
4. Run reactor, static and secret checks. Record verified results and merge locally into `develop` for maintainer review.

## Risks and rollback
Do not change public contracts without approval. Use a feature branch, isolated fixture and small commits. No irreversible upstream writes. Roll back by reverting reviewed change or restoring prior validated configuration.

## Approval and evidence
The maintainer approved implementation of SPEC-007 through SPEC-009. Record actual acceptance results in `tasks.md` and the development status.
