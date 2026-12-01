# Threat model

Scope: standalone single-API self-hosted runtime, Studio, CLI, imported specifications, generated artifacts, inbound A2A/MCP, upstream REST and identity providers. Future multi-tenant SaaS/delegation/LLM needs separate review. Assets: secrets, tokens, private API data, business operations, configuration integrity, service availability, distribution trust. Actors: approved admin, allowed/unallowed caller, compromised upstream, malicious spec publisher, network adversary, compromised dependency. Trusted computing base includes host/container and configured identity/secret infrastructure; a compromised privileged host is out of scope for isolation guarantees.

| ID | Threat | Control | Verification |
| --- | --- | --- | --- |
| T01 | Spoofed caller / wrong token audience | Verify JWT and protocol auth; no body identity | Invalid signature, expiry, issuer, audience |
| T02 | Confused deputy / privilege escalation | Explicit principal-to-operation policy and service identity scope | No outbound request for disallowed caller |
| T03 | Cross-resource access via shared identity | Restrict deployment use cases; backend ownership rules; delegate later | Two callers, separate resources; unsupported scenario rejected |
| T04 | SSRF / DNS rebinding / metadata access | Destination validation at connection, egress restrictions, no redirect | IPv4/v6, private ranges, rebinding, redirect, token endpoint tests |
| T05 | Malicious OpenAPI refs/YAML | Safe bounded parser, no external refs by default | Remote ref, deep nesting, alias bomb, file escape |
| T06 | Secret exfiltration | Reference-only config, no secret echo, scoped resolver | Logs, exported archive, header forwarding, filesystem path tests |
| T07 | Argument/header/path injection | Strict schema, canonical serialization, reserved header denylist | Unknown args, traversal, CRLF, encoded delimiter tests |
| T08 | Duplicate side effect | Read-only defaults and smoke tests, single-use Studio sandbox POST confirmation, no automatic write retries | Timeout and concurrent attempt fixtures observe one request, ambiguous outcome is reported |
| T09 | Excess data / malicious responses | Field projection, bounded decoded size, no payload logging | Nested sensitive fields and oversized/decompression fixtures |
| T10 | Resource exhaustion | Limits, concurrency/rate control, bounded session/cache | Load tests and overload response |
| T11 | Studio browser abuse | Local binding, auth, origin/CSRF checks, escaped content | Remote config route denied, reflected spec text harmless |
| T12 | Artifact tampering / dependency compromise | Checksums, pinned deps, SBOM, signatures, provenance | Corrupted package, dependency/image scans |
| T13 | Information disclosure via discovery/errors | Filter sensitive metadata, sanitize errors and diagnostics | Unapproved operation invisible where supported; no secret/PII |
| T14 | Future prompt injection | No model in MVP; future untrusted proposals + shared policy | Separate model spec and adversarial tests before enabling |

Residual risks: upstream may misdocument or misclassify side effects, service identities may be overprivileged, administrators may expose sensitive schemas or misconfigure egress/TLS, OpenAPI cannot establish semantic correctness, host privileges can access process memory. Document these and provide operational guidance. A report is not certification. Review threat model with each feature and before public release.
