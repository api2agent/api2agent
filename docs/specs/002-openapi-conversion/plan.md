# SPEC-002 — implementation plan

Status: Approved on 2026-11-28. Local verification is recorded in the task table.

## Approach
Define UOM and canonical schemas first, validate against compatibility fixtures; document unsupported semantics.

## Sequence
1. Inspect prerequisites and pinned official contracts; document version constraints and relevant ADRs.
2. Define narrow interfaces and fixtures; add executable failing acceptance and negative tests for each criterion.
3. Implement minimum supported behavior in cohesive modules; preserve shared policy, bounded resources and reproducibility.
4. Run relevant unit/integration/protocol/security gates, inspect diff, update documents and traceability.
5. Report results and residual gaps. Merge verified changes locally into `develop` for maintainer review.

## Risks and rollback
Do not change public contracts without approval. Use a feature branch, isolated fixture and small commits. No irreversible upstream writes. Roll back by reverting reviewed change or restoring prior validated configuration.

## Approval and evidence
The Java library entry point is `new LocalOpenApiConverter().convert(path)` in `api2agent-openapi`. The returned `ConversionResult` contains the immutable core `OperationModel`, its canonical JSON string and lowercase SHA-256. This increment adds no deployment or execution entry point.

### Version 1 conversion contract

The accepted input revisions are 3.0.3 and 3.1.0. The local document has `info.title`, `info.version`, one GET with an explicit operation ID, and one terminal named path segment. The preceding literal segments accept ASCII letters, digits, underscores and hyphens. The placeholder starts with a letter or underscore and can include digits. The parameter is a required string with simple style and explode false. The response requires a description and inline JSON object schema with named string properties. Its optional required list names unique declared properties. Unsupported fields reject the document before producing any result.

The root model records its version and the source OpenAPI revision, which identifies the default schema dialect for this subset. The operation records the source JSON Pointer, method, path, parameter serialization and status/media/schema contract. Missing server and security metadata grants no destination or execution authority. The core has no parser dependency.

Canonicalization sorts object keys and required property names by Java string ordering, materializes the supported parameter defaults and emits compact UTF-8 JSON without a trailing newline. The SHA-256 covers exactly those bytes. The [golden output](../../../api2agent-openapi/src/test/resources/get-product.model.json) for the two fixtures has digest `830563364691aea26a633574759355f311862032fcfb9c8e2db9adfa4215b2e6` after omission of its file-ending newline.

Use an operator-selected file on a trusted local filesystem. The reader limits input to 64 KiB, nesting to 32 levels and path templates to 512 characters. It rejects parent traversal, linked input files, linked ancestor directories and UNC paths. The deployment must control mounts, mapped drives and concurrent filesystem changes. The reader accepts UTF-8 JSON or YAML, rejects duplicates and extra documents, and forbids YAML anchors, aliases and explicit tags. Jackson reads a bounded data tree. The normalizer accepts only the listed fields and invokes no reference resolver.

### Version 2 catalog and export

`LocalOpenApiConverter.inspect(path)` returns an immutable `CatalogReview` backed by the dependency-free `OperationCatalog` model. `convert(path)` continues to return the original model and golden bytes. The adapter uses the existing Jackson and SnakeYAML dependencies. Review schemas record a dialect and contain canonical JSON in the `json` field. Request, parameter and response schemas retain their separate roles.

Inspection sorts operations by ID, parameters by location and name, and responses by status. An omitted ID derives from the method and path. Explicit, fallback and cross-kind collisions stop inspection. Operation-level parameters override path-level parameters by name and location. Header name comparisons are case-insensitive. Effective server precedence is operation, path, then document. Effective security precedence is operation then document. Security stores ordered alternatives and all required schemes within each alternative, including an empty alternative and an explicit empty override. The review flags unresolved destination or authentication choices as `REQUIRES_CONFIGURATION`. A compatible operation with a single concrete server and explicit empty security override is `SUPPORTED`. Unsupported mappings carry a stable code and a fixed reason. See the [supported subset](../../OPENAPI_COMPATIBILITY.md).

The reader retains the version 1 input limits. References may resolve only to typed reusable components in the same document. The resolver stops on cycles, missing targets, wrong target categories or references outside the supported local syntax. Expansion is capped at 32 levels and 16,384 visited nodes. Example, default and enum values are treated as literal data. Runtime risk classification, policy references and connection-time destination checks belong to SPEC-003/004. Candidate metadata remains subject to those controls.

`LocalOpenApiConverter.export(review, configurationPath)` returns the compact canonical JSON conversion artifact and its SHA-256. The configuration uses local UTF-8 JSON or YAML, with a strict shape. Unknown fields, unknown versions and incorrectly typed values are rejected. `allowPartial` defaults to false and must be true when omitting any catalog operation. Only named compatible operations can be selected. `metadataReviewed: true` records the operator's review of the selected contract for sensitive material. Inspection output remains local and may contain untrusted metadata.

```yaml
version: 1
metadataReviewed: true
allowPartial: true
operations:
  health:
    serverUrl: https://inventory.example
    confirmedNoAuthentication: true
```

Each `serverUrl` must be concrete HTTPS with a host and no credentials, query or fragment. An advertised concrete server must match exactly. When the source only provides the default relative root or provides no concrete server, supply the reviewed base URL explicitly. If the source declares one or more authentication alternatives, select its zero-based `securityAlternative`. Confirm no authentication explicitly when selecting an empty alternative or when the source lists no alternative. The artifact records whether the source declared security and preserves only the selected requirements and scheme metadata. Credentials and runtime policy are configured separately.

The exporter omits free-form descriptions, examples, schema defaults and unselected operations. Enum values, field names and selected URLs remain part of the reviewed contract. The artifact declares `deploymentPolicy: REVIEW_REQUIRED`. It is conversion metadata for a later deployment workflow.

### OpenAPI 3.1 unconstrained JSON

- Extend `CatalogConversionTest` to verify canonical equivalence for omitted and empty `items`, explicit empty JSON request and response schemas, and the negative 3.0, missing-schema, and unsupported-semantics cases. Update `CatalogSchemas` after observing the targeted failures.
- Extend `SerializationAndProjectionTest` to verify optional body serialization, source validation and rejection of unsupported artifact shapes. Verify that raw response parsing and validation precede root suppression, and that known properties survive projection. Update `Shapes`, `Projection`, and the projected tool response contract.
- Verify Studio Mock over MCP and A2A for opaque roots and for a parent with both known and opaque fields. When the source requires distinct unconstrained array items, synthesize distinct JSON values within the fixture budget.
- Re-run the targeted suites, then verify the reactor and staged changes. The extension requires no dependency changes. It follows [OpenAPI 3.1.2 Schema Object](https://spec.openapis.org/oas/v3.1.2.html#schema-object), [JSON Schema 2020-12 items](https://json-schema.org/draft/2020-12/json-schema-core#section-10.3.1.2), and the [OpenAPI 3.0.4 Schema Object](https://spec.openapis.org/oas/v3.0.4.html#schema-object).

The conversion rules use [OpenAPI 3.0.4](https://spec.openapis.org/oas/v3.0.4.html), [OpenAPI 3.1.2](https://spec.openapis.org/oas/v3.1.2.html) and [RFC 9110](https://www.rfc-editor.org/rfc/rfc9110.html).
