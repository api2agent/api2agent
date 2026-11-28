# Technical specification

Status: proposed v0.1 contract. Review official versions and approve feature specs before freezing public schemas. Examples below are illustrative and not implemented.

## Universal Operation Model (UOM)

Each operation has stable `operationId`, source location, summary/description, method, normalized path template, approved server reference, input and output schemas with dialect, parameter mappings (path/query/header/cookie name, style, explode, required), request media type, response status/media contracts, authentication alternatives (OR across alternatives, AND within one), risk classification and policy reference. Model version is separate from runtime and upstream versions. Preserve distinctions between omitted/null/empty and request versus response schema semantics. No raw secrets or untrusted executable expressions. Reject missing mappings, ambiguous IDs and unsupported semantics. Generate deterministic fallback IDs from method/path and detect collisions; persist reviewed overrides. Use canonical ordering and hashes for reproducible outputs.

Normalized invocation example (internal contract, not A2A envelope):

```json
{"operation":"getProduct","parameters":{"path":{"id":123},"query":{},"headers":{},"cookies":{}}}
```

Keep request body distinct (`body`) and prevent ambiguous same-name parameters in different locations. MCP schema and structured A2A contract derive from the same model. Protected headers are never accepted as user inputs. Reject unknown arguments rather than silently discarding them. Normalize statuses and results, with safe metadata only. JSON-only bodies initially; no implicit transformation of binary/streaming data.

## Configuration

```yaml
schema-version: 1
agent:
  id: ecommerce
  name: Ecommerce Agent
  version: 0.1.0
source:
  file: ./openapi.yaml
  base-url: https://sandbox.example.com/v1
protocols:
  a2a: true
  mcp: true
execution:
  mode: deterministic
  connect-timeout: 5s
  request-timeout: 30s
  max-response-bytes: 1048576
security:
  deny-by-default: true
  read-only: true
  allowed-destinations:
    - https://sandbox.example.com
  inbound:
    type: jwt
    issuer: https://identity.example.com/realm
    audience: ecommerce-agent
  upstream:
    type: oauth2
    grant-type: client_credentials
    token-url: https://identity.example.com/realm/token
    client-id: ecommerce-agent
    client-secret:
      ref: file:/run/secrets/upstream_client_secret
operations:
  allow:
    - searchProducts
    - getProduct
  policies:
    getProduct:
      output-allow:
        - /id
        - /name
        - /price
```

The approved JSON Schema/config specification must define all fields, defaults, validation, version migration and rejection of unknown security-sensitive settings. Relative paths resolved from config root, not arbitrary working directory. Credentials scoped to reviewed destination and selected security scheme; token destination separately approved. The identity provider URL also requires network policy. Operation-specific security overrides and server overrides need explicit review. Inbound policy must define which trusted principals can exercise the shared identity; valid JWT alone is insufficient. Configuration illustrative, not a substitute for these mandatory policies.

## Transport and errors

Expose proposed `/.well-known/agent-card.json`, `/a2a`, `/mcp`, `/studio` (studio only), and minimal authenticated/restricted health/metrics endpoints. Actual A2A binding and MCP Streamable HTTP/session/authorization behavior must match the pinned official specs. No protocol-specific assumptions in core. Advertise only supported features, input/output modes and versions. Do not invent a standard skill invocation signature. See A2A_EXTENSION.md.

Internal error codes: INVALID_ARGUMENTS, AUTHENTICATION_REQUIRED, ACCESS_DENIED, OPERATION_NOT_FOUND, UNSUPPORTED_OPERATION, UPSTREAM_UNAVAILABLE, UPSTREAM_TIMEOUT, UPSTREAM_AUTH_FAILED, RATE_LIMIT_EXCEEDED, OUTCOME_UNKNOWN, RESPONSE_SCHEMA_MISMATCH, RESPONSE_TOO_LARGE. Map protocol parse/request errors separately from tool/business errors; do not return all failures as successful payloads. Upstream 401/403 do not automatically mean inbound authentication failure. Sanitized metadata may include upstream status, correlation ID and actionable diagnostic category, never credentials/raw exception/PII. Do not retry failed writes or presume outcome from timeout.

## Resource limits

Initial tuning targets: 5s connect, 30s total request, 1 MiB decoded response, 20 concurrent requests/runtime, 60 requests/minute per authenticated client; configurable and validated. Bound request size, decompression, schema/ref depth, file count, regex/validation complexity, parser memory, token response size, logging, execution and rate limiting. No silent JSON truncation. Preserve upstream pagination metadata; automatic pagination disabled. Metrics must not label arbitrary user input. Future LLM step budget proposed 5, separately approved.

## Compatibility and versions

Independent semantic runtime release, config schema version, converted agent version, OpenAPI revision, protocol/binding versions. Lock source/normalized artifact checksums and runtime digest. Canonical conversions must be reproducible. Changes to operation IDs, schemas, policies and destinations require explicit review; no automatically enabled newly discovered operations. Future `diff` tool detects breaking changes, never changes exposure without approval.
