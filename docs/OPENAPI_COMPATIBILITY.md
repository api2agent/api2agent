# OpenAPI compatibility matrix

Initial target: explicitly documented subsets of OpenAPI 3.0.x and 3.1.x in JSON/YAML. Version declarations must be validated. No claim of all-version support. 3.2 and Swagger 2.0 deferred. Every operation classified SUPPORTED, REQUIRES_CONFIGURATION or UNSUPPORTED with stable diagnostic code and reason. Whole-file fatal errors (invalid syntax, dangerous reference, unresolvable approved dependency) prevent export. Partial conversion is opt-in and must never expose unsupported operations. Unknown dialects fail closed.

| Feature | v0.1 target / constraint |
| --- | --- |
| servers and variables | explicit selected URL; validate overrides including operation/path-level servers; no arbitrary destination |
| Local references | resolve bounded within document, cycle-aware |
| External references | disabled by default; defer or explicit allowlisted controlled resolver |
| operationId | unique stable ID or deterministic fallback with collision detection |
| Path/query | support tested style/explode combinations; reject unimplemented variants |
| Header/cookie | documented allowed inputs only; reserved/auth headers and session cookies restricted |
| JSON body | application/json, supported schema dialect and constraints |
| JSON response | documented status/media selection, size limits and output projection |
| 204 | explicit no-content handling |
| Required/default/enum | preserve semantics; default does not establish a real resource |
| nullable, readOnly/writeOnly | dialect-aware request/response behavior |
| allOf/oneOf/anyOf | only demonstrably correct supported cases; never flatten lossily |
| additionalProperties, arrays | supported according to pinned validator and tested serialization |
| OAuth security | preserve OR/AND, global vs operation override; unresolved alternatives block operation |
| API key / bearer / basic | configured credentials, protected mapping |
| OAuth client credentials | supported tested flow; interactive/delegated OAuth deferred |
| XML, multipart, binary, SSE, callbacks, webhooks | deferred, explicit unsupported diagnostic |

Tests must cover UTF-8/escaping, encoded path segments, repeated query keys, arrays, objects, null/empty, style/explode, duplicate IDs, malformed docs, global security overridden by empty array, combined schemes, nested refs/cycles, safe parser limits, invalid schema and status/media mismatch. Never assume GET is safe, an OpenAPI example is real, or missing security docs means public access. Imported docs are data, not policy. `doctor` reports limitations and remediation; no arbitrary readiness score until reproducible rubric exists.

## Catalog conversion subset

| Area | Verified contract and explicit boundaries |
| --- | --- |
| Documents | Local JSON and YAML declaring a 3.0.x or 3.1.x revision with a supported default dialect. The reader rejects external references and resolves only typed component pointers. Path-item components require 3.1. |
| Parameters | Segment placeholders with required path parameters. Simple path and header mappings support scalars and arrays of scalars. Form query mappings support scalars and arrays, including explicit explode values. Form cookies support scalar values. Object parameters, alternate styles, reserved headers and auth-field overlaps are rejected. |
| Bodies and responses | JSON request bodies for POST, PUT and PATCH. Exact status codes and JSON response schemas. HEAD and status 204, 205 and 304 have no content. Status ranges, default responses, response headers and non-JSON media types are unsupported. TRACE is unsupported. |
| Schemas | Inline or locally referenced typed objects, arrays and scalar types. OpenAPI 3.1 JSON bodies and responses also support explicit empty Schema Objects (`{}`) and arrays with omitted or empty `items`. The catalog preserves supported size and numeric constraints, additional properties, required lists, enum, defaults, read-only and write-only indicators, and dialect-specific nullability. The runtime asserts `uri`, `date`, and `date-time` on strings, and asserts `const` in OpenAPI 3.1. Other formats, composition, regex and custom dialects are rejected. Output projection omits object or array literals that could expose unselected fields. Projection also omits unconstrained response subtrees, including arrays with unconstrained items. An unconstrained response root yields a status-only result. Default annotations are retained for inspection and omitted from export. |
| Destinations and security | Concrete HTTPS server choices, including operation and path overrides. The operator supplies a reviewed base URL for the default relative root. Other relative servers and server variables are unsupported. Security preserves OR alternatives, AND requirements and operation overrides. API key, Basic, Bearer and OAuth2 client credentials are recognized. The catalog and artifact grant no runtime authorization. |
| Diagnostics and export | Unsupported operations carry a stable diagnostic. Fatal document errors prevent export. The operator selects compatible operations and confirms omissions. The exported JSON and its hash are deterministic. |

The OpenAPI 3.1 empty Schema Object accepts any bounded JSON instance, including explicit JSON null. Omitted array `items` normalize to `"items":{}` while retaining the array type and supported constraints. A missing whole schema, a nonempty untyped schema and an unconstrained HTTP parameter are unsupported. OpenAPI 3.0 still requires an explicit supported type and array item schema.

A package containing an unconstrained OpenAPI 3.1 schema requires a runtime with this compatibility increment so the projected response cannot disclose unreviewed content. A package containing `format` or `const` requires a runtime built with this compatibility increment. Older runtimes reject these schema keywords during package validation.
