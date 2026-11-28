# A2A structured invocation contract

Status: proposed application extension, not a standardized A2A skill invocation mechanism. The maintainer must approve a URI under a domain/namespace they control and pin the supported protocol/binding version before implementation. Do not fabricate a registered extension or claim all A2A clients support it.

The Agent Card declares actual supported interfaces, capabilities, input/output modes, skills and security requirements in the selected specification's exact schema. A2A clients discover the card and choose a skill. In deterministic mode, the client must support the documented structured input contract. Publish a machine-readable operation catalog/schema through a documented, authorized interface or extension metadata supported by the pinned spec. Do not put protected schemas in publicly visible discovery if they reveal sensitive internal details.

Example data payload, not the full message envelope:

```json
{"operation":"getProduct","parameters":{"path":{"id":123}}}
```

Return the filtered result in a supported structured response, with the appropriate protocol message or task and error semantics. Validate extension version, operation, input shape and identity. Reject unsupported plain-text requests with actionable guidance rather than guessing. Advertise streaming/push/task support only when implemented and tested. Prefer immediate message response for supported synchronous operations if allowed by selected binding. If SDK requires task state, design and document lifecycle, memory limits and concurrency; never claim persistent recovery without storage. Cancellation cannot guarantee rollback of upstream calls.

Acceptance: official independent A2A client discovers the card, negotiates/uses documented extension, executes an allowed operation, receives a mapped result, and handles invalid arguments/denial. A generic client without extension support receives an honest unsupported-input response. Test relevant official TCK/ITK suites; record skipped cases and version coverage. MCP remains the standards-native typed-tool route. Future natural language mode is a separate approved spec and must not weaken policy.
