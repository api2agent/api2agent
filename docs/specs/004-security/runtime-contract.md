# Security runtime contract

## Production assembly

Use `SecurityRuntime.create` to construct the secured invocation and schema discovery entry points. An adapter supplies only the Authorization header values, the operation ID and the normalized arguments. The verified JWT subject is the caller identity. The runtime uses Spring Security's RS256 decoder with a provisioned RSA public key, one issuer and one audience. It verifies expiry, applicable time claims and access-token type. Rotate the trusted key through configuration and restart. No network discovery is needed for this configuration.

Bind the reviewed artifact digest to the operation's enabled status, read classification, visible and entitled subjects, service identity, credential references and output fields. `ReviewedResourceScope` checks the verified subject, operation and service identity against the final encoded route and reviewed non-path arguments. Review concrete paths and argument combinations against the upstream's routing and authorization semantics. The upstream retains responsibility for resource ownership and business authorization.

## Outbound network

Supply approved HTTPS business bases and OAuth token endpoints in separate lists. Associate each with its approved numeric addresses. Connection setup rejects unapproved authority and path boundaries before resolving a name. All resolved addresses must belong to the appropriate approved set. The default policy rejects loopback, link-local and metadata addresses and permits a private destination only through an explicit address grant. The transport connects to the selected numeric address, checks the socket peer and validates TLS for the configured host. It sends one HTTP request on that socket. Control proxying, DNS and egress at the deployment boundary and review configuration again when addresses change.

Each token route is an exact HTTPS endpoint. It accepts a bounded form POST with headers assembled by the credential provider and rejects redirects. The response must be UTF-8 JSON, use identity encoding and fit 64 KiB. The isolated loopback fixture is separate from production assembly.

## Credential resolution

Configure `ScopedCredentials` bindings by operation, service identity, business destination and selected security scheme. A binding also fixes its secret reference and exact OAuth scopes. API keys use the reviewed header, query or cookie placement. Review query and cookie placement explicitly since upstream infrastructure can log those fields. Basic expects a `username:password` secret and uses TLS. Bearer and OAuth access tokens remain separate from the inbound JWT. Explicit anonymous bindings resolve no secret.

Runtime secret references use `env:<NAME>` or `file:<path>`. Configure approved mounted roots. A relative file reference requires exactly one root. Mounted files are bounded regular files beneath the canonical root. Filesystem providers with secure directory streams open the canonical path relative to directory handles. Keep roots and ancestors writable only by trusted operators, particularly on platforms without secure directory streams. The local administration flow can use a separate `MemorySecrets` session with expiry and explicit revocation. Close that session when the user logs out. Memory references are local to that session.

OAuth uses Spring Security client-credentials converters with the independently reviewed issuer, token endpoint and client registration. The pinned TLS endpoint is the outbound token authority. The configured issuer forms part of the cache binding. Imported URLs grant no network access. Opaque token claims are evaluated by the upstream. The provider requires a Bearer token, a positive lifetime and the approved scopes. OAuth permits the issuer to omit the response scope when it matches the request. The bounded cache is per provider instance, keyed by the full reviewed binding and client profile, and refreshes before expiry. A memory reference bypasses the token cache so session revocation takes effect on subsequent calls. A provider or network error terminates the invocation before a business request can be sent.

## Browser administration and audit

The production administration guard denies all requests. Local administration checks the actual listener and peer addresses, the approved host and origin, an authenticated administrator session and a synchronizer CSRF token for writes. Future Studio routes must supply connection facts from the server and enforce the guard before accepting imports or secrets. The browser stores neither resolved credentials nor the inbound token in persistent storage.

Runtime audit events contain a timestamp, correlation ID, a per-instance pseudonym for a verified caller, the visible operation, status, outcome and duration. The sink accepts only canonical identifiers and never receives payloads, headers, references or credential values. The bounded queue can drop events under saturation. Hosted log retention and Studio rendering are part of runtime and Studio integration.
