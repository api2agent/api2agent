# SPEC-004 — implementation plan

Status: Implementation approved on 29 November 2026.

## Approach
Use an isolated Keycloak realm and deterministic signed-token fixtures. Apply the [security runtime contract](runtime-contract.md) to all adapters. MCP metadata and server wiring remain part of the protocol specification.

## Sequence
1. Add security module acceptance cases for Spring Security JWT verification and principal grants, plus an independent browser administration guard. Pass only an authenticated subject to the shared executor.
2. Add reference-based memory, environment and mounted-file secret providers. Review credential bindings against the operation, upstream identity and destination. Use Spring Security client-credentials exchange with a bounded token cache.
3. Enforce separately approved business and token destinations using TLS and address pinning on the actual connection. Keep the existing isolated transport entry point and add a production configuration that denies unconfigured destinations.
4. Exercise local identity and HTTPS fixtures, verify negative request counts and audit redaction, run repository gates and merge locally into develop.

## Risks and rollback
Do not change public contracts without approval. Use a feature branch, isolated fixture and small commits. No irreversible upstream writes. Roll back by reverting reviewed change or restoring prior validated configuration.

## Approval and evidence
The Boot 4.2.0 dependency management pins Spring Security 7.2.0 and Apache HttpCore 5.4.4. The JWT and OAuth adapters use the official Spring Security libraries. The REST and token paths share the verified-socket transport. See [Spring Security JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html) and [Spring Security OAuth grants](https://docs.spring.io/spring-security/reference/servlet/oauth2/client/authorization-grants.html).
