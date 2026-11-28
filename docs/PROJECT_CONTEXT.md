# Consolidated project context

Baseline: 2026-11-28. This is a synthesis of planning discussions, not a verbatim transcript. Later decisions supersede exploratory suggestions. No code has been implemented or verified as part of this package.

## Agreed direction

- Product: API2Agent (provisional brand, namespace and trademark availability not verified here); proposed repository `api2agent/api2agent` initially private. Open-source-first, international, English-language project; public release only when ready. Apache-2.0 is the proposed license.
- Goal: meaningful developer adoption, repeat usage, downloads, contributors and GitHub stars; commercialization later. Robust, secure, simple, intuitive. No mandatory accounts, telemetry, database, broker, cloud service or LLM.
- Input: existing REST API's OpenAPI YAML/JSON, plus only the missing configuration needed for reliable execution. No changes to the upstream application for supported use cases.
- Output: a normalized versioned operation model, executable universal runtime configuration, Agent Card, MCP tools, policies, lock manifest, compatibility/verification report, portable Docker deployment and instructions. No generated Java project or compilation required by the user. Future OCI packaging and Helm are optional.
- Deterministic mode first; optional language interpretation and autonomy later. An A2A-compatible service is not necessarily an autonomous agent. MCP is the natural typed-tool protocol; A2A structured invocation requires a documented application-level contract/extension. Do not promise universal arbitrary natural-language compatibility without a model.
- Visual experience: local Studio with import wizard, operation selection, before/after mapping, Agent Card and tool inspection, Mock/Live Playground, request/response and sanitized trace inspection, security setup, verification and deployment export. Runtime production profile excludes or restricts administrative UI.
- Security: externalize secrets (BYOS); Secret Provider and Credential Provider separation; two independent trust boundaries (inbound and outbound). Reuse Spring Security for JWT/OAuth client; original backend remains final authority. Do not infer internal roles or replicate Spring Security. Shared service identity only for callers explicitly permitted to exercise it. Per-user delegation/Token Exchange outside initial scope. No generic token passthrough.
- First release: OpenAPI 3.0/3.1 supported subset; deterministic A2A + MCP, shared runtime, public API fixture, basic Studio/CLI/Doctor, mock and live verification, outbound credentials, inbound auth, operation allowlist, response filtering, Docker. Security and interoperability are release gates.
- Implementation: Java 25, Maven, Spring Boot, React/TypeScript; clean/hexagonal modular monolith; TDD + SDD; official SDKs where compatible. Source code without comments, English everywhere, feature branches, author/committer Adriano Sousa <adriano.dssousa@gmail.com>; no coding-model references in product implementation or routine attribution. See AGENTS.md.

## Deferred or rejected proposals

No mandatory Kafka, Redis, PostgreSQL, Kubernetes, Vault or paid provider. No internal credential vault, automatic Spring Security role extraction, generic role inference, unrestricted auto-exposure, model-driven authority, blind retries or mandatory code generation. Native cloud vaults, token exchange, OAuth user delegation, mTLS, persistent asynchronous tasks, dynamic multi-step planning, Spring Boot Starter, Helm, API diff, multi-API dashboard and SaaS are later work, not release promises. AgentLedger is a separate potential follow-on reliability product; do not implement it as part of this MVP.

## Open decisions

Verify name/legal clearance and actual repo ownership; official protocol and SDK versions and transport compatibility; extension URI ownership; schema validator/dialect support; exact CLI/configuration contract; inbound MCP authorization interoperability; dependency licensing; release/platform targets. Proposed values in this package are not binding until reviewed. A passing test does not certify production security.

## Market positioning

Prior discussions considered AgentGateway, FastMCP, AWS Bedrock AgentCore, Azure API Management, Kong and A2A Cloud as adjacent or direct solutions. The hypothesis is differentiation through one-command self-hosted conversion, visual inspection, deterministic execution, verification, portable exports and secure defaults. Competitor coverage and willingness to pay must be validated independently; no exclusivity or revenue claim is established.
