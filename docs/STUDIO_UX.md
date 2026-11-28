# Studio UX specification

A local embedded developer console, inspired by Swagger UI but not a clone. English UI, accessible keyboard navigation, clear empty/loading/error states, responsive desktop layout, no account signup. No frontend secret persistence, no remote telemetry. Production runtime excludes or disables Studio and administrative API by default. Initial single API/workspace; multi-API dashboard deferred.

## Wizard

1. Import JSON/YAML file or approved URL. Parse safely, infer title/version/servers/operation IDs/schemas/security alternatives/examples. Display validation, supported/requires configuration/unsupported counts and diagnostics. Do not fetch arbitrary references.
2. Connection: confirm target environment and selected server URL, TLS and allowed destination; choose upstream scheme and reference(s), token URL/client ID/scopes if relevant. Explicit public/no-auth selection. For mock, skip live credentials and network. For live, confirm sandbox and reviewed operation. Never show raw secrets after entry.
3. Agent: choose name/version, A2A/MCP (at least one), deterministic mode. Future optional semantic/autonomous modes explicitly marked unavailable until implemented. No provider requirement for MVP.
4. Review operations and security: explicit per-operation enable, safe-read review, writing blocked for first smoke test, caller policy and response allowlist. Unsupported cannot be selected. Explain what original API still authorizes. Partial conversion requires confirmation.
5. Verify: generate valid sample arguments from user input, examples/defaults/enums/schema (clearly synthetic); ask for missing real resource IDs. Run actual protocol client against mock or authorized live sandbox. Show source, invocation, sanitized HTTP mapping, result, status, latency and diagnostics. No real API call without confirmation. Mock must be visibly labeled and cannot validate real connectivity/auth.
6. Export: show generated files, deployment checklist, missing secret references and verified/untested operations. Do not mark ready for production just because a smoke test passes. Block export for unresolved required policy, missing references, unsafe/unsupported mapping unless explicitly excluded. Export excludes raw credentials and sensitive examples; warn if temporary secrets need replacement.

## Screens

Overview: counts and scope, source/version, diagnostics. Operations: searchable original method/path, stable ID, conversion state, selected protocols, permissions, input/output schemas, examples. A2A Agent Card: actual schema view/copy, supported binding and extension limitations. MCP Tools: names, descriptions, schemas. Playground: operation and protocol selector, generated structured request form, request/response, sanitized trace with upstream status and timing, blocked state and human-readable errors. Security: references, allowlist, identity policy, response projection. Deployments: package preview and instructions. Doctor/report: compatibility and verification results. Historical monitoring, advanced policy editor, API changes and multi-API views deferred.

## UX acceptance

A developer with no model or external account can run demo and invoke a real fixture through each supported protocol. A live API user can supply only missing configuration and execute an approved read. No secret persisted in browser/storage/export, no hidden live test, no editing of caller identity to bypass policy, no simulated output represented as live. Keyboard accessible wizard and errors with clear recovery guidance. Error categories include invalid spec, unsupported mapping, TLS/network, auth 401/403, missing resource 404, quota 429, response mismatch, timeout, size limits. Use sanitized correlation ID for diagnosis.
