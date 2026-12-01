# Reviewed REST execution contract

This contract defines the common invocation path for SPEC-003 and the security services it consumes from SPEC-004. Its decision table specifies the observable results of the isolated acceptance tests.

## Deployment inputs

Use the SPEC-002 version 2 export for the operation ID, method, path template, parameter mappings, exact response contracts, schema dialects, selected server and authentication alternative. Its `REVIEW_REQUIRED` marker requires a separate, trusted deployment decision. Bind the artifact digest to a reviewed read classification, enabled operation, destination and base path, principal grants, upstream identity and scopes, credential references, resource limits and output allowlist. Load these as one policy snapshot per invocation. Missing or incompatible bindings keep the operation disabled. A caller cannot supply or override any of them.

## Invocation order and ownership

| Stage | Owner | Decision |
| --- | --- | --- |
| 1. Authenticate and admit | Inbound security and runtime | Bound the envelope and establish a verified principal. Apply the per-principal rate and runtime concurrency limits. Pass a trusted principal handle, the normalized invocation and the remaining deadline to the common executor. |
| 2. Authorize | Operation policy | Resolve the operation within the caller's visible catalog. Require an enabled, reviewed read or the sealed Studio Sandbox POST, plus an explicit grant for this principal to exercise the selected identity, scopes and resource range. If a grant depends on arguments, check the validated resource at stage 3. Deny when the shared identity cannot enforce the required scope. |
| 3. Validate and serialize | Executor | Accept the operation ID, parameters grouped by path, query, headers and cookies, and a separate optional body. Reject unknown arguments, type coercion, unsupported mappings, reserved fields and ambiguous path segments. Validate the selected dialect in request direction. Distinguish absent, empty and null values. Apply no inferred defaults. Build the method and target exclusively from reviewed mappings. |
| 4. Verify the destination | HTTP transport under destination policy | Check the final scheme, authority, port and base-path boundary after serialization. Enforce the address policy during connection, authenticate TLS for the approved host and retain that connection for this request. A failed check ends the invocation before any secret lookup. |
| 5. Apply credentials and send | Credential provider, secret provider and HTTP transport | The credential provider selects only the reviewed scheme combination and placement. The secret provider resolves only administrator-bound references. Require every member of the selected combination and its scopes. Apply credentials to the verified destination and send once. Explicitly approved anonymous access skips both providers. Failure closes the connection without sending the business request. |
| 6. Classify and project | Executor and output policy | Bound the decoded stream before parsing. Map non-success statuses independently of error body content. For success, select the documented status and media type, validate in response direction, then project allowed fields recursively. Emit only the projected result or a normalized failure. Release permits and transport resources on every exit. |

Use UTF-8 percent encoding on individual path segments and query values. Apply the documented style and explode rules, retain array element order and reject a value if its wire representation would be ambiguous. For an encoding fixture extending `getProduct` with an exploded form query array, path ID `p 1` and tags `["blue sky","café"]` must yield exactly `GET /products/p%201?tag=blue%20sky&tag=caf%C3%A9`. Check the raw request target at the fixture. The existing foundation fixture separately provides the baseline `GET /products/p-1`.

## Transport feasibility and infrastructure

Apache HttpClient's classic connection manager provides a candidate implementation. Supply a policy-aware DNS resolver to the actual connection manager, lease a fresh direct route, connect and verify the peer against the approved answers, then execute on that same endpoint. Preserve the original hostname for certificate and hostname verification. Reject mixed allowed and denied DNS answers, including mapped IPv6 forms. A disconnected or unverifiable endpoint ends the invocation. Disable redirects, automatic retries, authentication challenges that resend requests, ambient proxies and cookie stores. The first implementation can close each endpoint after use. The reviewed APIs are in [connection manager configuration](https://github.com/apache/httpcomponents-client/blob/rel/v5.5.1/httpclient5/src/main/java/org/apache/hc/client5/http/impl/io/PoolingHttpClientConnectionManagerBuilder.java), [route establishment](https://github.com/apache/httpcomponents-client/blob/rel/v5.5.1/httpclient5/src/main/java/org/apache/hc/client5/http/io/HttpClientConnectionManager.java) and [endpoint execution](https://github.com/apache/httpcomponents-client/blob/rel/v5.5.1/httpclient5/src/main/java/org/apache/hc/client5/http/io/ConnectionEndpoint.java).

The operator supplies trusted DNS, trust anchors and network egress rules. Explicitly authorize private destinations and always block metadata endpoints. Token acquisition, issuer discovery and key retrieval have separate approved destinations and connection checks. An inbound token never becomes an outbound credential. The transport owner must pin a compatible client version and prove peer binding, TLS rejection and zero redirect-target requests using isolated endpoints before enabling external traffic. The loopback HTTP fixture uses a test-only transport policy.

## Decision table

Each row starts with fresh counters. Unless stated otherwise, use one authorized reader, one approved GET, one synthetic credential reference, a successful direct connection and no token acquisition. **Lookups** counts secret-provider resolution attempts. **Requests** counts business HTTP requests received by the fixture, including all redirect targets. DNS, TCP and TLS activity do not increment that counter. Inject failures at the indicated stage so the counts distinguish an early rejection from an upstream decision.

| Case | Input or observation | Expected decision or caller result | Lookups | Requests | Criterion |
| --- | --- | --- | ---: | ---: | --- |
| E01 | Approved reader and identity, product p-1, documented 200, output allows only /id | Success with `{"id":"p-1"}` | 1 | 1 | AC1, AC4 |
| E02 | Missing or invalid inbound identity | AUTHENTICATION_REQUIRED | 0 | 0 | AC2 |
| E03 | Verified caller lacks the service identity grant or requested resource scope | ACCESS_DENIED | 0 | 0 | AC2 |
| E04 | Operation absent from visible catalog | OPERATION_NOT_FOUND | 0 | 0 | AC2 |
| E05 | Visible operation disabled or classified as a write | ACCESS_DENIED | 0 | 0 | AC2 |
| E06 | Missing path argument, wrong type or attempted protected header override | INVALID_ARGUMENTS | 0 | 0 | AC1, AC2 |
| E07 | Origin, base path or resolved peer outside approved boundary | ACCESS_DENIED | 0 | 0 | AC2 |
| E08 | Secret reference cannot be resolved on the verified route | UPSTREAM_AUTH_FAILED | 1 | 0 | AC2 |
| E09 | Explicit anonymous binding, documented 204 with no body | Success with no content | 0 | 1 | AC4 |
| E10 | Upstream returns 401 or 403 | UPSTREAM_AUTH_FAILED with upstream status | 1 | 1 | AC4 |
| E11 | Upstream returns 429 | RATE_LIMIT_EXCEEDED with upstream status | 1 | 1 | AC4 |
| E12 | Upstream returns 5xx or a redirect | UPSTREAM_UNAVAILABLE with upstream status, zero requests to redirect target | 1 | 1 | AC2, AC4 |
| E13 | Fixture receives read and stalls until total deadline | UPSTREAM_TIMEOUT | 1 | 1 | AC3 |
| E14 | Decoded body exceeds the limit | RESPONSE_TOO_LARGE | 1 | 1 | AC3 |
| E15 | Undeclared success status, wrong media type or invalid response schema | RESPONSE_SCHEMA_MISMATCH | 1 | 1 | AC4 |
| E16 | Runtime concurrency exhausted or principal rate exhausted | RATE_LIMIT_EXCEEDED with local limit category | 0 | 0 | AC3 |
| E17 | Isolated transport harness receives a simulated write, then loses its response | OUTCOME_UNKNOWN, exactly one attempt | 1 | 1 | AC3 |
| E18 | Approved read with the encoding fixture inputs above | Exact raw method and target at fixture | 1 | 1 | AC1 |
| E19 | TLS certificate fails hostname verification | UPSTREAM_UNAVAILABLE | 0 | 0 | AC2 |

E17 exercises the transport failure mapper in isolation. The deployed invocation path rejects the write at E05. An unsupported serialization or schema capability disables the operation at review. If encountered when dispatching a visible operation, return `UNSUPPORTED_OPERATION` before lookup or send.

## Local Studio Sandbox POST

The Studio Sandbox may create an executor restricted to one reviewed POST with a JSON request body, an explicitly declared Bearer scheme with a matching credential reference, an approved HTTPS destination and the `/ok` response selection. Discovery may instantiate this executor without a confirmation. It can expose the reviewed protocol contract to a caller granted the exact resource and non-path parameters. The discovery check validates the grant against the parameter mappings, even when the operation requires a body. Discovery performs no credential resolution or upstream connection.

The execution factory snapshots the confirmed arguments. An invocation independently validates the complete normalized envelope and compares it with that snapshot. The scope policy checks the final encoded resource path and the same validated non-path parameters. Only the body is excluded from that resource grant check because the sealed confirmation already covers its exact value. Credential resolution follows destination verification, as for reads. The executor consumes the confirmation before connecting. The worker marks the start of the business exchange so a timeout during the exchange also returns `OUTCOME_UNKNOWN` when the caller's own deadline expires first. Connections, failures and redirects do not cause another attempt.

## Limits, disclosure and acceptance

Start with the technical specification's targets of 5 seconds to connect, 30 seconds total, 1 MiB decoded response, 20 concurrent requests per runtime and 60 requests per minute per authenticated client. One monotonic deadline covers admission through response processing, including credential work. Cancel outstanding work at expiry. The decoded byte limit applies during decompression and to error bodies if consumed. Accept exactly the configured maximum, reject the next byte and return no partial result.

For E01 the fixture returns `{"id":"p-1","name":"Sample product"}`. Validate the upstream schema before projecting `/id`. Apply field selection to nested objects and array items, omit unknown and write-only fields, and derive the advertised output schema from the same selection. For errors, return a stable code and safe metadata only. Audit may record a minimized verified principal ID, operation ID, protocol, correlation ID, decision, outcome, latency and upstream status. Exclude bodies, raw targets, headers, credentials and exception text from logs, traces and metric labels.

## Implementation boundary

`RestExecutor` consumes the version 2 export, its independently reviewed digest and immutable operation bindings. A trusted inbound adapter must supply the verified principal handle and reject malformed or oversized envelopes before constructing the normalized argument tree. A scope policy receives validated arguments and the final encoded request path. Its grant must cover the actual upstream route, including concrete paths that can take precedence over templates and operations omitted from the export. If route ownership cannot be established, the scope policy must deny the request. See [OpenAPI path matching](https://spec.openapis.org/oas/v3.1.0#path-templating-matching).

The isolated transport uses a direct Java socket and Apache HttpCore 5.4.3 for HTTP/1.1. It checks all resolved addresses, connects to the selected numeric peer, compares the actual peer and port, and performs hostname-verified TLS on the same connection before credential resolution. It closes the connection after one request. Only loopback hosts can connect. A reviewed binding can explicitly allow plain HTTP for the synthetic fixture. External destinations require the controls in SPEC-004.

The credential port receives the reviewed reference, effective identity, business destination, selected scheme, scopes and remaining budget. A provider must honor interruption and its budget. It supplies an API key, Base64 Basic payload or Bearer token for the selected scheme. A client-credentials provider must validate its own separately reviewed token destination and effective token scopes. An imported token URL is metadata. A stalled provider retains its concurrency slot until it returns, while the timed-out invocation closes its socket and prevents any later send.

The output schema uses the same recursive projection as the result. Array selection applies the pointer to each item. Audit delivery uses a bounded queue with one worker. A saturated queue can drop events to keep execution bounded. The isolated audit event carries an operation identifier when visible, a generated correlation ID, outcome, upstream status and duration.
