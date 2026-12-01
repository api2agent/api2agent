# SPEC-003 — implementation plan

Status: Executor increment verified locally.

## Approach
Use the [execution contract](execution-contract.md) as the common boundary for all callers. Extend the isolated read fixture to capture the raw target and count requests. Instrument secret resolution independently so an authorization failure can be distinguished from a rejection by the upstream API.

## Sequence
1. Add an `api2agent-rest` module and failing executor tests against the isolated product fixture. Use the SPEC-002 artifact as the operation input and a separate reviewed snapshot to bind policy and the artifact digest.
2. Implement strict request serialization, admission and authorization, and scoped credential and audit ports.
3. Use a single direct socket for destination enforcement and Apache HttpCore for HTTP/1.1. Compile normalized schemas with the foundation's NetworkNT validator. Verify versions and dependency compatibility with the reactor.
4. Exercise the decision table and boundary regressions with loopback fixtures. Run the reactor and secret checks, review the diff and integrate locally into `develop`.

## Studio Sandbox POST increment

1. Cover discovery-only mode, server-side confirmation and the zero-request denials with isolated inputs and a local HTTPS fixture. Cover response loss and timeout with fixture request counts.
2. Seal the operation and normalized arguments in the dedicated `RestExecutor.forStudioPost` factory. Keep the existing read constructors and production configuration unchanged. Reuse scoped serialization, direct HTTPS and output projection.
3. Use the same reviewed operation and request-direction body schema in MCP [`tools/list`](https://modelcontextprotocol.io/specification/2025-11-25/server/tools) and the [structured A2A catalog](../../extensions/structured-invocation/v1.md). Carry the body through the existing invocation envelope. No protocol or dependency version changes are required.

## Risks and rollback
Do not change public contracts without approval. Use a feature branch, isolated fixture and small commits. No irreversible upstream writes. Roll back by reverting reviewed change or restoring prior validated configuration.

## Approval and evidence
The module pins Apache HttpCore 5.4.3 and NetworkNT JSON Schema Validator 3.0.9. Loopback HTTP and HTTPS fixtures verify address enforcement, hostname verification and credential ordering. The implementation uses the same reviewed socket for the HTTP exchange. The [task evidence](tasks.md) identifies the executable cases. See [Apache HttpCore HTTP request execution](https://hc.apache.org/httpcomponents-core-5.4.x/current/httpcore5/apidocs/org/apache/hc/core5/http/impl/io/HttpRequestExecutor.html) and [NetworkNT schema validation](https://github.com/networknt/json-schema-validator/blob/3.0.9/README.md).
