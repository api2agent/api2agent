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
