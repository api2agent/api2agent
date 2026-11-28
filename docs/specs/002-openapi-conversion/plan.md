# SPEC-002 — implementation plan

Status: First local conversion increment approved on 2026-11-28. Broader conversion remains proposed.

## Approach
Define UOM and canonical schemas first, validate against compatibility fixtures; document unsupported semantics.

## Sequence
1. Inspect prerequisites and pinned official contracts; document version constraints and relevant ADRs.
2. Define narrow interfaces and fixtures; add executable failing acceptance and negative tests for each criterion.
3. Implement minimum supported behavior in cohesive modules; preserve shared policy, bounded resources and reproducibility.
4. Run relevant unit/integration/protocol/security gates, inspect diff, update documents and traceability.
5. Report results and residual gaps; maintainer review before merge.

## Risks and rollback
Do not change public contracts without approval. Use a feature branch, isolated fixture and small commits. No irreversible upstream writes. Roll back by reverting reviewed change or restoring prior validated configuration.

## Approval and evidence
The Java library entry point is `new LocalOpenApiConverter().convert(path)` in `api2agent-openapi`. The returned `ConversionResult` contains the immutable core `OperationModel`, its canonical JSON string and lowercase SHA-256. This increment adds no deployment or execution entry point.

### Version 1 conversion contract

The accepted input revisions are 3.0.3 and 3.1.0. The local document has `info.title`, `info.version`, one GET with an explicit operation ID, and one terminal named path segment. The preceding literal segments accept ASCII letters, digits, underscores and hyphens. The placeholder starts with a letter or underscore and can include digits. The parameter is a required string with simple style and explode false. The response requires a description and inline JSON object schema with named string properties. Its optional required list names unique declared properties. Unsupported fields reject the document before producing any result.

The root model records its version and the source OpenAPI revision, which identifies the default schema dialect for this subset. The operation records the source JSON Pointer, method, path, parameter serialization and status/media/schema contract. Missing server and security metadata grants no destination or execution authority. The core has no parser dependency.

Canonicalization sorts object keys and required property names by Java string ordering, materializes the supported parameter defaults and emits compact UTF-8 JSON without a trailing newline. The SHA-256 covers exactly those bytes. The [golden output](../../../api2agent-openapi/src/test/resources/get-product.model.json) for the two fixtures has digest `830563364691aea26a633574759355f311862032fcfb9c8e2db9adfa4215b2e6` after omission of its file-ending newline.

Use an operator-selected file on a trusted local filesystem. The reader limits input to 64 KiB, nesting to 32 levels and path templates to 512 characters. It rejects parent traversal, linked input files, linked ancestor directories and UNC paths. The deployment must control mounts, mapped drives and concurrent filesystem changes. The reader accepts UTF-8 JSON or YAML, rejects duplicates and extra documents, and forbids YAML anchors, aliases and explicit tags. Jackson reads a bounded data tree. The normalizer accepts only the listed fields and invokes no reference resolver.

### Handoff

Extend the reviewed model and golden fixtures when adding other shapes. The remaining tasks cover broader dialects and parameter serialization, ID fallback and collisions, local references, security alternatives, operation classification, diagnostics, configuration validation and partial export. Preserve byte stability for existing fixtures or review a versioned contract change.
