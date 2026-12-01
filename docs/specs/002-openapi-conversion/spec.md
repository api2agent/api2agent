# SPEC-002 — OpenAPI ingestion and UOM

Status: Verified locally
Approval: The maintainer approved the first local conversion and then directed completion of the compatibility, diagnostics and export scope on 2026-11-28. The maintainer approved AC6 on 2026-11-30.
Dependencies: SPEC-001

## Scope and value
Parse safely and normalize supported operations; no automatic live network execution.

## Requirements

| ID | Requirement |
| --- | --- |
| SPEC-002/R1 | Load approved local JSON/YAML OpenAPI 3.0/3.1; bounded parser and local refs; controlled URL import only if validated. |
| SPEC-002/R2 | Build versioned UOM with deterministic IDs, schemas, HTTP serialization metadata, security alternatives and response contracts. |
| SPEC-002/R3 | Classify operations and produce diagnostics; unsupported cannot execute; partial export requires explicit acceptance. |
| SPEC-002/R4 | Generate deterministic canonical artifacts and hashes; validate configuration shape. |

## Acceptance criteria

| ID | Requirement | Given / When / Then |
| --- | --- | --- |
| SPEC-002/AC1 | SPEC-002/R1 | Given valid JSON and YAML equivalents, when imported, then equivalent normalized models result; malicious external refs do not fetch. |
| SPEC-002/AC2 | SPEC-002/R2 | Given missing/duplicate IDs, local refs, security overrides and style/explode parameters, when normalized, then supported semantics are preserved or explicitly rejected. |
| SPEC-002/AC3 | SPEC-002/R3 | Given multipart and supported JSON operations, when reviewed, then unsupported operations are excluded and partial export needs confirmation. |
| SPEC-002/AC4 | SPEC-002/R4 | Given identical inputs and version, when converted twice, then canonical output and hashes match. |
| SPEC-002/AC5 | SPEC-002/R2, R3, R4 | Given explicit supported schema types, preserve `uri`, `date`, and `date-time` string formats and OpenAPI 3.1 `const` through export. Reject unsupported formats and schemas without an explicit type, subject to AC6. Assert supported constraints in input and response validation. |
| SPEC-002/AC6 | SPEC-002/R2, R3, R4 | Given an OpenAPI 3.1 JSON body or response with an explicit empty Schema Object, accept any bounded JSON value. Given a typed array without `items`, accept any bounded JSON item while preserving the array type and supported constraints. Normalize both omitted and explicit empty `items` to `"items":{}`. Reject absent whole schemas, nonempty untyped schemas, unsupported keywords, and unconstrained HTTP parameter types. Retain the OpenAPI 3.0 requirements for explicit types and array items. |

## Contracts and constraints

The first increment accepts one local JSON or YAML document with one named GET, one required string path parameter and one 200 application/json object response with string properties. Use inline schemas and preserve required property names. External and local references, security declarations, server overrides and additional unsupported semantics cause rejection of the whole input in this increment. The model is conversion metadata pending deployment policy review. Equivalent source representations produce identical canonical UTF-8 JSON and SHA-256.

The catalog API adds a version 2 model and preserves the original conversion entry point. Inspect operations before selecting an export subset. Fatal document errors prevent catalog generation. Unsupported operations have stable diagnostics and cannot be selected. Export requires a validated version 1 conversion configuration, explicit target and security choices, reviewed metadata, and confirmation when any operation is omitted. The artifact contains conversion metadata for future runtime configuration. It grants no execution authority.
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

For AC6, validate the original JSON response before applying output projection. An empty Schema Object supplies no known response shape. An array with unconstrained items, including an array chain ending in unconstrained items, supplies no projectable items. Omit those subtrees from both the projected response and advertised output schema, including required property lists, even when selected directly or through an ancestor. For an opaque root, the projected operation result contains only its status. Declared siblings still follow the ordinary output allowlist. Studio Mock must synthesize bounded valid values for these source shapes and use the same response validation and projection.

## Open decisions and validation
Define UOM and canonical schemas first, validate against compatibility fixtures; document unsupported semantics.

## Evidence
The [local conversion tests](../../../api2agent-openapi/src/test/java/io/api2agent/openapi/LocalConversionTest.java) and [catalog conversion tests](../../../api2agent-openapi/src/test/java/io/api2agent/openapi/CatalogConversionTest.java) cover the supported subset. [REST validation and projection tests](../../../api2agent-rest/src/test/java/io/api2agent/rest/SerializationAndProjectionTest.java) and [Studio Mock protocol tests](../../../api2agent-studio/src/test/java/io/api2agent/studio/StudioUnconstrainedSchemaTest.java) cover AC6. Hosted CI and maintainer acceptance are pending.
