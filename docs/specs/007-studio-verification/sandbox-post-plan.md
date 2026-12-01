# Sandbox POST verification

The maintainer approved the OpenAPI 3.1 schema extension and the initial sandbox-only POST path. The default profile and production deployments continue to expose reviewed reads. Studio separates conversion status from verification eligibility.

| Change | Implementation | Acceptance |
| --- | --- | --- |
| OpenAPI schemas | The catalog preserves the semantics of explicit empty schemas and OpenAPI 3.1 arrays with omitted `items`. The executor validates the original response and omits opaque fields from the projected schema and result. | SPEC-002 import and export tests cover the two schema shapes. Projection and runtime tests prove a permitted typed sibling remains usable. |
| Execution | An ephemeral Studio executor binds one operation, one confirmed argument envelope, one reviewed resource and one attempt to a Bearer-authenticated HTTPS POST. MCP and A2A transport the declared JSON body. Existing listeners keep their reviewed read policies. | SPEC-003 tests cover request validation, discovery, authorization, exact payload, timeout and missing credentials. |
| Studio | `sandboxPosts` binds the operation ID, approved HTTPS business destination and concrete path. The UI presents an individual review and a single-protocol test with explicit per-attempt confirmation. The server requires Live Sandbox mode and a scoped Bearer credential and rejects replayed confirmations. The first profile projects the boolean `ok` and withholds arbitrary echoes. | Studio fixture tests cover one HTTP request per confirmed protocol, opaque fields, wrong path, production mode, absent credentials and review, reused confirmation and blocked exports. |

The production export and review download are unavailable while a sandbox-only POST is selected. Removing the POST from the review restores applicable read export. The configuration, body and secrets stay within the existing local session boundary. The ephemeral listener advertises `urn:api2agent:studio:sandbox-post:1` for A2A sandbox verification. The local verification uses a synthetic HTTPS fixture.
