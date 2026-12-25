# Deployment and distribution

## Browser-only website preview

Run the following from `api2agent-studio/web` with the Node version specified in package.json.

```sh
npm ci
npm run check
npm run build:website
npm run preview:website
```

Open http://127.0.0.1:4173/ and stop the preview with Ctrl+C. The standalone output is `website/dist`. The regular Studio build in `dist` requires the local Java service and must remain private.

The website processes OpenAPI 3.0 and 3.1 files of up to 64 KiB and 256 operations in memory. It accepts a subset of parameter and body schemas and local references. Review diagnostics and the generated request before running a project. Browser conversion uses its own parser and the same project templates as Studio. A valid document can produce different eligibility results in the two builds.

The public build includes a live Stripe Payment Link for optional GBP contributions. Opening Support API2Agent navigates to Stripe in a separate tab, including during local preview. The build excludes administrative features, checkout credentials and the local session flow. The contact form only prepares an email draft.

Run `node ../src/test/interoperability/website.mjs http://127.0.0.1:4173/ PLAYWRIGHT_MODULE CHROME_EXECUTABLE OUTPUT_DIRECTORY [PETSTORE_JSON]` with absolute paths to the Playwright entry point, browser, an existing output directory and optionally the 19-operation Petstore document. The check blocks network requests after loading the example.

## Optional analytics for the public website

The default website build has no Google tag. Local Studio and exported projects have no analytics dependency. Keep the Search Console verification tag and the sitemap URL unchanged.

1. In Google Analytics, check for an existing property and web stream for `https://api2agents.com/`. Reuse a matching stream. Disable enhanced measurement and advertising features for this stream. Use the public measurement ID only. Never put an API secret in the build.
2. Set `API2AGENT_GA4_ID` in the website build environment and run `npm run build:website`. Publish the complete `website/dist` including `_headers` as Cloudflare Worker static assets on both existing site hostnames. For a Google container mapped to that same destination, also set `API2AGENT_GTM_ID` to its public GTM identifier. This selects one container script in place of the default loader. Verify the destination before promoting the build. Omit both variables and rebuild to remove the integration.
3. Confirm that the public page keeps `connect-src 'none'` and `script-src 'self'`. Only the sandboxed `/metrics/` frame can load the Google tag. The apex site loads that frame on www and vice versa. Both hostnames must serve the same files without redirects. The distinct origins keep the frame out of the editor while allowing the tag to use host-only cookies scoped to `/metrics/`. Check the deployed frame headers separately. The local Vite preview does not apply Cloudflare route overrides.
4. In a fresh browser profile, decline analytics and check that no tag or collection request runs. Accept via Privacy settings, perform a conversion and verify the canonical page and actions in GA4 Realtime. Withdraw consent and confirm that the frame disappears in other tabs and the scoped cookies are removed. Verify each hostname separately. Each origin stores its own opt-in or refusal for 180 days. Google receives ordinary connection and device metadata when enabled.
5. Register event-scoped custom dimensions `agent_protocol` and `code_language` to compare protocol and language usage. In Admin, link the web stream to the verified Search Console property under Product links. Check the sitemap report for the five public URLs. Inspect each URL before requesting indexing for missing pages. A successful sitemap read alone does not establish indexing.

Only canonical paths and fixed event fields are allowed. The page sends `page_view`, `protocol_selected`, `language_selected`, `conversion_completed`, `code_copied`, `cli_install_copied`, `project_download`, `studio_pro_clicked`, `consulting_clicked` and `donation_clicked`. The automatic initial example is excluded from conversions. Download requests and outbound clicks do not confirm file receipt, completed payments or sent emails. Referrers and query strings are intentionally omitted.

For an isolated browser test, use `API2AGENT_GA4_ID=G-123456789A` only in a disposable test build and run `node website/analytics/verify.mjs PLAYWRIGHT_MODULE` from the web directory with the Playwright entry file path and Chrome installed. The test serves local assets, intercepts tag requests and checks queued events. Repeat with `https://www.api2agents.com` as the last argument. Check that the real tag emits one canonical page view and no automatic scroll from the invisible frame before promoting the assets. Rebuild without the test ID before deployment.

## Hosted Studio Pro

Run `java -jar api2agent-studio/target/api2agent-studio-0.1.0-SNAPSHOT-exec.jar hosted` behind a tunnel from https://studio.api2agents.com to http://127.0.0.1:8080. Supply a restricted live Stripe key through the service environment variable `API2AGENT_STRIPE_SECRET_KEY`. Keep it out of the website, shell history and source control.

Use /studio/ to import a document, select operations and purchase a project. Sessions expire after 30 minutes of inactivity. The hosted service does not expose local administration, runtime tests or deployment. Verify the HTTPS route, secure session cookie and checkout return before publishing the website link.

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
