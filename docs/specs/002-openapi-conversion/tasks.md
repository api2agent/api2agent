# SPEC-002 — tasks

Branches: `feature/002-local-openapi-conversion`, `feature/002-openapi-conversion` and `feature/002-unconstrained-json-schema`.

| Task | Trace | Work | Test/evidence | Status |
| --- | --- | --- | --- | --- |
| T1 | SPEC-002/R1, SPEC-002/AC1 | Add failing test, implement criterion, refactor | LocalConversionTest and CatalogConversionTest verify equivalent inputs and zero external requests | Verified locally |
| T2 | SPEC-002/R2, SPEC-002/AC2 | Add failing test, implement criterion, refactor | Golden model regression, typed references, ID collisions, parameter mappings and security alternatives | Verified locally |
| T3 | SPEC-002/R3, SPEC-002/AC3 | Add failing test, implement criterion, refactor | Mixed multipart and JSON catalog, partial consent and unsupported selection rejection | Verified locally |
| T4 | SPEC-002/R4, SPEC-002/AC4 | Add failing test, implement criterion, refactor | Canonical bytes and SHA-256, strict configuration and selection validation | Verified locally |
| T5 | All | Run gates, inspect diff, update docs/status and request review | Development status | Hosted CI and maintainer acceptance pending |
| T6 | SPEC-002/AC6 | Normalize explicit empty OpenAPI 3.1 schemas and unconstrained array items, validate raw JSON, and project known response shapes | CatalogConversionTest, SerializationAndProjectionTest and StudioUnconstrainedSchemaTest cover canonical export, runtime limits, rejection cases and Mock output over MCP and A2A | Verified locally |

No task is complete until evidence is recorded.
