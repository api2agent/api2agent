# Deployment and distribution

## Planned interfaces

`api2agent init openapi.yaml`, `api2agent doctor`, `api2agent serve`, `api2agent export --target docker`, `api2agent demo`, `api2agent studio`. Names and flags are proposed; freeze after SPEC-001/008. Interactive and non-interactive workflows; no mandatory local Java/Node for container. Runtime reads configuration and resolves secret refs, no source compilation. Versioned immutable images, pin digest for production. Proposed GHCR namespace `ghcr.io/api2agent/api2agent`; not verified or published.

Generated bundle: `api2agent.yaml`, sanitized `openapi.yaml` or normalized snapshot, `operations.json`, `agent-card.json` preview (runtime generates actual public URLs as configured), `policies.yaml` or integrated equivalent, `api2agent.lock`, `readiness-report.json`, `compose.yaml`, `.env.example` containing variable names/placeholders only, `README.md`. No raw credentials, no temporary in-memory secret dependency, no customer PII by default; review imported examples and defaults before export. Checksums cover normalized artifact contents; lock file documents runtime/schema/protocol versions. Runtime validates package consistency on startup; do not hot-import untrusted specs into production. Avoid duplicated policy sources of truth.

## Proposed local quickstart

```bash
docker run --rm -p 127.0.0.1:8080:8080 ghcr.io/api2agent/api2agent:0.1.0 demo
```

Not yet functional. Demo is a deterministic embedded REST fixture (not fake protocol response), synthetic data, no network/credentials/LLM. Studio uses actual clients. Local loopback binding and origin controls; do not expose demo externally.

## Proposed Compose export

```yaml
services:
  api2agent:
    image: ghcr.io/api2agent/api2agent:0.1.0
    ports:
      - "127.0.0.1:8080:8080"
    volumes:
      - ./api2agent.yaml:/app/config/api2agent.yaml:ro
      - ./operations.json:/app/config/operations.json:ro
    secrets:
      - upstream_client_secret
    read_only: true
    cap_drop:
      - ALL
    security_opt:
      - no-new-privileges:true
    tmpfs:
      - /tmp
secrets:
  upstream_client_secret:
    file: ${UPSTREAM_SECRET_FILE}
```

Illustrative only; final export must mount all referenced artifacts and use validated startup arguments. Pin release digest, enforce non-root in image, resource limits and health checks, configure TLS/auth/egress, protect host file and choose environment-specific upstream. Studio disabled in production profile. Docker Compose secrets are files, not encrypted vault. No secret in build arguments, image layers, Git or exported YAML. Runtime may need a bounded writable tmpfs; no persistent database required. Test fresh deployment from export with independent clients. Stop deployment for missing mandatory settings, invalid checksum, incompatible version or missing credentials. Distinguish readiness from liveness; avoid expensive upstream call on every health probe.

## Future

Helm/Kubernetes manifests, replicas and session behavior, managed secret mounts/CSI, OCI build of config-only images, native CLI, starter integration, advanced config diff and migration. These require explicit specs. v0.1 does not require Kubernetes, cloud registry access beyond image pull, Kafka, Redis, Postgres or native vault SDKs.
