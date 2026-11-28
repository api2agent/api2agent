# SPEC-002 — OpenAPI ingestion and UOM

Status: In Progress
Approval: The maintainer approved the first local conversion and normalized model contract on 2026-11-28. The remaining matrix, diagnostics and export are pending.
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

## Contracts and constraints

The first increment accepts one local JSON or YAML document with one named GET, one required string path parameter and one 200 application/json object response with string properties. Use inline schemas and preserve required property names. External and local references, security declarations, server overrides and additional unsupported semantics cause rejection of the whole input in this increment. The model is conversion metadata pending deployment policy review. Equivalent source representations produce identical canonical UTF-8 JSON and SHA-256.
Follow AGENTS.md, applicable ADRs, technical specification, security architecture and threat model. Preserve shared policy pipeline and explicit unsupported behavior. No out-of-scope work.

## Open decisions and validation
Define UOM and canonical schemas first, validate against compatibility fixtures; document unsupported semantics.

## Evidence
The [local conversion test](../../../api2agent-openapi/src/test/java/io/api2agent/openapi/LocalConversionTest.java) exercises the first increment. The full acceptance matrix remains open.
