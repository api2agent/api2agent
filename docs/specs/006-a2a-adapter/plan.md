# SPEC-006 implementation plan

## Protocol decisions

Use A2A specification v1.0.0 and the Java SDK 1.5.1.Final already pinned in the foundation. The wire uses the major/minor string `1.0`, the case-sensitive `JSONRPC` binding and PascalCase RPC methods. The maintainer approved the URI in the [v1 contract](../../extensions/structured-invocation/v1.md). A public Agent Card describes the generic read skill. The per-caller catalog resides at an authenticated same-origin HTTP resource. Synchronous reads return a direct Message with a fresh context. This profile requires no task storage. [Official protocol](https://a2a-protocol.org/v1.0.0/specification/) · [Pinned data model](https://github.com/a2aproject/A2A/blob/v1.0.0/specification/a2a.proto) · [Java SDK release](https://github.com/a2aproject/a2a-java/releases/tag/v1.5.1.Final)

## Adapter implementation and acceptance

1. Register the card, catalog and JSON-RPC endpoint in the runtime. Use the SDK for message types, binding and serialization. Test advertised capabilities, exact casing, activation and version errors at the HTTP boundary. Bound size, nesting, concurrency and duration before dispatch. Reject unapproved browser origins and ambiguous authorization headers.
2. Authenticate with `SecuredInvocation`. Filter each catalog entry using the current caller's `discoverable` decision, including the applicable resource grant. Reuse the reviewed operation descriptors and extract shared schema projection from the MCP adapter as needed. Preserve each protocol's public contract and keep SDK classes outside shared modules.
3. Resolve direct calls against the current authorized view even if the client never fetched a catalog. Remove the operation selector, validate the remaining argument object and call `SecuredInvocation.execute` with the original authorization headers. Preserve normalized status, precision, projection and error semantics. The executor is the only component that sends business requests. Rollback consists of disabling the A2A registration.
4. Run the independent official client against the running fixture. Check the canonical Agent Card, bearer security, hidden-schema isolation for two identities, 200 projection, explicit null, 204, legacy versions, unsupported text, task/capability errors and upstream 403. Record the exact client and applicable official TCK/ITK versions, scenarios, exclusions and counters. Run the reactor and integration checks on local `develop`. [Official conformance toolkit](https://github.com/a2aproject/a2a-tck)

The pinned SDK's generic error writer wraps custom codes in an ErrorInfo array. Serialize the three extension-defined errors explicitly to preserve their wire representation. The SDK client parser accepts the object in the reference upstream failure. Keep SDK payload-level debug logging disabled and exercise precision-sensitive inputs through the complete binding.

| Reference scenario | Credential lookups | Business requests |
| --- | ---: | ---: |
| Public card, filtered or empty catalog, invalid credential, malformed message, missing activation, unsupported version or text | 0 | 0 |
| Direct call to an unknown or hidden operation, invalid visible arguments, or a valid but ungranted resource | 0 | 0 |
| Approved read returning projected 200, empty 204 or upstream 403 | 1 | 1 |

Counts are expectations for a fresh synthetic API-key fixture per exchange. Instrument credential lookup and the isolated business server independently. Also verify bearer isolation and a single send on post-dispatch failures. The [contract checks](../../../api2agent-tests/src/test/java/io/api2agent/foundation/A2aContractTest.java) validate static messages. Live AC1–AC3 belong to the adapter increment.
