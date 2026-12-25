# SPEC-010 — Quick converter home

The local CLI opens a two-panel converter with pasted OpenAPI JSON or a dropped JSON/YAML file. Each protocol and language combination shows a runnable native example for the selected operation. Go, C#/.NET and Rust are available from the secondary language selector for both protocols. The Studio Pro entry opens the existing authenticated Studio for review, testing and deployment. Commercial access is a separate decision.

## Native examples

| ID | Acceptance |
| --- | --- |
| SPEC-010/AC9 | Python, Java, Node.js, Go, C# and Rust implement both A2A and MCP. Changing the input, operation, protocol or language updates the code. The first eligible operation is selected automatically. The main file shows the converted skill or tool and the REST request. Copy returns that file. Download packages it with dependencies, any helpers, run instructions and sample input. |
| SPEC-010/AC10 | The homepage extends the projection and network policy in AC8 with the compatibility rules in AC11 through AC15. A2A exposes discovery and synchronous HTTP+JSON messaging on loopback. MCP exposes a tool over stdio. Protocol implementations run independently in their target language. Prefer official SDKs where practical. Existing launcher and Java format requests retain their original conversion policy. |
| SPEC-010/AC11 | The homepage generates examples for concrete HTTP and HTTPS DNS sources and HTTP loopback sources. It preserves inclusive integer minimum and maximum path constraints and selects a declared JSON response when another media type is also offered. Every generated client requests JSON. Remote plain HTTP requires explicit runtime opt-in and pinned public IPv4 peers. Conversion completes before runtime settings are supplied. Plain HTTP does not grant access to undeclared response bodies outside IPv4 loopback. |
| SPEC-010/AC12 | Pasting or uploading a document with an eligible operation and a root-relative server path immediately produces native code and a downloadable project. The homepage has no origin field. For a relative server the project reads and validates `AGENT_UPSTREAM_ORIGIN` at startup. The generated request preserves the declared prefix. Absolute server declarations keep their own origins. For a read with an explicit JSON success schema, a default response remains unexposed and the example continues to reject undeclared statuses. |
| SPEC-010/AC13 | The homepage reports the count and outcome of each discovered HTTP operation, including the method, path and exclusion reason. It supports required unformatted string path segments as a bounded unreserved ASCII profile, and projects declared int32 response maps with safe keys. Explicit header API-key alternatives are available for HTTPS and require an operator-supplied upstream key. Protected A2A discovery and invocation require a separate caller bearer token. Protected MCP runs over process stdio. |
| SPEC-010/AC14 | All 19 operations in the Petstore 3.0.4 example generate a runnable, single-operation native example for each supported protocol and language. This includes JSON request objects and arrays, raw binary uploads supplied as base64, optional scalar query parameters, repeated query values, enum values, declared bodyless success statuses and bounded JSON response projections. Unsupported OpenAPI semantics retain a specific diagnostic. |
| SPEC-010/AC15 | Generated examples require an explicit runtime opt-in for writes and login/logout actions. A2A requires caller authentication for these actions. Remote requests carrying credentials or executing sensitive actions use HTTPS and pinned peers. An OAuth example accepts a separately obtained upstream access token for the selected scopes. Source credentials use inert placeholders replaced with local runtime configuration. Credential-bearing parameters are supplied outside protocol messages, responses omit credential fields, and a session response returns only its status. No source operation is called during conversion. |

Implementation proceeds from the shared operation selector and generation tests to language templates, then the two-panel UI, packaged browser checks and local protocol invocations.

| ID | Acceptance |
| --- | --- |
| SPEC-010/AC1 | The root opens with a synthetic example. Editing or uploading a spec updates the current result. The protocol is a single choice. Three prominent languages and the secondary A2A language selector deliver the selected source through copy and download. The layout supports keyboard interaction and narrow screens. |
| SPEC-010/AC2 | Conversion uses the shared OpenAPI parser and review machinery over a same-origin loopback request. It makes no source API calls and accepts uploads up to 64 KiB. It shows the reason for each ineligible read and opens the reasons when no operation can be generated. An ineligible operation receives no executable mapping. |
| SPEC-010/AC3 | Launcher conversion selects up to 24 anonymous GET or HEAD operations with a fixed resource path, one explicit HTTPS base, and no required inputs. A declared anonymous alternative may be used. The result excludes authenticated operations, writes, ambiguous destinations and unreviewable response contracts. Launcher response projection selects only declared non-credential scalar fields. |
| SPEC-010/AC4 | A downloaded launcher contains the reviewed mapping and runs with the packaged API2Agent JAR and approved peer IPs. The local runtime checks the review and pins the supplied peers, exposes one authenticated loopback protocol and provides its private connection file. Generation leaves Live disabled. |
| SPEC-010/AC5 | Studio Pro transfers a pending bootstrap fragment directly to the existing Studio. The normal Studio route, session guard and demo launcher continue to work. |
| SPEC-010/AC6 | The hero displays OpenAPI and Swagger on the input side and A2A and MCP on the output side. Python, Java and Node.js stay prominent. Go, C#/.NET and Rust appear under More languages for both protocols. Switching protocols preserves the selected language. |
| SPEC-010/AC7 | A2A with Java is the initial selection. The preview shows the same Java class delivered in a complete Maven ZIP. The Java application uses the official A2A SDK types for Agent Card and A2A 1.0 HTTP+JSON message exchange. Generated skills and explicit REST method calls use the OpenAPI operation IDs, summaries and paths. The project includes its dependencies and a ready-to-send request, and runs on Java 25 with `mvn spring-boot:run`. No launcher or API2Agent runtime is required. |
| SPEC-010/AC8 | Native Java covers anonymous GET/HEAD with either no request inputs or required, unconstrained integer path parameters (including int32/int64). The source is one explicit HTTPS DNS origin with operator-pinned public IPv4 peers, or HTTP on localhost/127.0.0.1. The application listens on IPv4 loopback, validates messages and path values, rejects redirects, checks upstream success statuses, excludes credential-bearing and unsupported operations, and projects declared top-level non-credential scalar response fields. Undeclared response bodies return only the status unless explicitly enabled for a local loopback source. Studio Pro and launcher policy retain their original HTTPS and review requirements. |

## Implementation and verification

1. Extend the loopback shell and add a same-origin conversion route that builds a limited preview using the existing Studio review. Test the route, preview integrity, projection and exclusions.
2. Add the CLI entry for the generated source. It reads a bounded preview from standard input, validates the review, applies explicit peer approval and starts the shared local runtime. Exercise the resulting HTTPS listener with independent A2A and MCP clients.
3. Implement separate frontend entry and script templates. Verify input, output, downloads, the Studio handoff and keyboard/mobile layout on the packaged launcher.
4. Verify a Petstore-shaped read over HTTP and HTTPS. Check mixed response media, path bounds, download instructions and rejection of authenticated operations. Test the generated runtimes with a loopback fixture and confirm that remote HTTP requires both opt-in and approved peers.
5. Verify pasted and uploaded root-relative specifications with empty and configured origins. Confirm that the ZIP preserves the path prefix, that a deferred origin fails closed when absent or invalid, and that a compiled-in origin takes precedence over runtime settings.

## Homepage access and preferences

The homepage uses a compact 56 px navigation bar and shows the secondary language selector in both protocol modes. The navigation always includes a Star link to the API2Agent GitHub repository.

The cookie controls record a first-party preference and allow it to be changed from the footer. The existing Studio session cookie is used for authenticated Studio access. These local Studio choices are independent of conversion and never authorize public website analytics.

Same-origin conversion requests share a bounded server-local request budget and return HTTP 429 with `Retry-After` when depleted. Parsing retains the 64 KiB source limit, rejects external references, and bounds expanded schemas and generated sample requests.

The homepage header shows **Support API2Agent** beside **Studio Pro**. It defaults to the Stripe sandbox contribution link. Set `API2AGENT_DONATION_URL` before starting Studio to use another HTTPS checkout link. The homepage contribution is optional. Studio Pro project exports use a separate fixed-price checkout for the selected bundle.

## A2A consulting

| ID | Acceptance |
| --- | --- |
| SPEC-010/AC16 | A company can request a quote from the homepage header without importing an API or opening Studio Pro. The dialog explains turnkey A2A delivery and working with a Forward Deployed Engineer. A company name and a brief description of the desired agent task are sufficient. The dialog works on narrow screens and returns keyboard focus on dismissal. |
| SPEC-010/AC17 | A visitor can review the request in their email client or copy it for webmail. Show the public recipient and explain that sending is a separate step. Keep the recipient and subject fixed, encode the bounded message body, and exclude converter data. The site does not store or submit inquiries. Closing the dialog clears its contents and preserves the workspace. |

Verify both delivery options with synthetic input, including reserved URL characters. Check keyboard navigation, clipboard fallback and draft isolation in the packaged browser fixture without sending email.

## Static website

| ID | Acceptance |
| --- | --- |
| SPEC-010/AC18 | The free public build for api2agents.com converts pasted or uploaded OpenAPI 3 JSON and YAML entirely in the browser. Reuse the native project templates for all six languages and both protocols. The downloaded ZIP includes the previewed file, a request, dependencies and local setup instructions. Preserve the local build and its administrative boundary. |
| SPEC-010/AC19 | Do not publish the Studio administration UI, server configuration, test checkout or credentials. Do not call any source, external reference or conversion service from this page. Limit input size, reference expansion and nesting. Reject unsupported operations with diagnostics. Keep credentials outside generated source. The public page provides the consulting contact and has no payment controls until a live payment service is available. |
| SPEC-010/AC20 | The production website offers one optional Support API2Agent link to the verified Stripe live checkout. The visitor chooses the amount in GBP. Open it in a new tab without a referrer or converter data. The public bundle rejects test links and secrets. |
| SPEC-010/AC21 | Show the Studio Pro link to https://studio.api2agents.com/studio/ in place of the browser notice, the local agent animation respecting reduced motion, a prominent consulting action and a footer contact link. Keep local session startup unchanged. |
| SPEC-010/AC22 | The public HTML describes the converter and links to static A2A and MCP walkthroughs without requiring JavaScript. Each page has a unique title and canonical URL, is listed in the sitemap and permits search crawling. The free converter has matching structured metadata. |
| SPEC-010/AC23 | From a checkout, one command converts a local UTF-8 OpenAPI JSON or YAML file up to 64 KiB to a ZIP of native projects. Default to A2A and Python, support the six website languages, list operations, identify exported operations and never overwrite files. Conversion must not call the API or launch generated code. |
| SPEC-010/AC24 | Serve one anonymous read locally over A2A or MCP using the existing restricted runtime. Default to synthetic responses, support a one-shot protocol check, and require explicit operation and approved peers for live access. Keep package serving and quick plans compatible. |
| SPEC-010/AC25 | npm installs a self-contained CLI package with the executable JAR, license, launcher and health example. No install scripts or source checkout are needed. Forward arguments directly and preserve the current directory, process status and standard streams. Test the packed archive outside the repository with both protocols. |
| SPEC-010/AC26 | Versioned CLI tags publish the tested npm archive and SHA-256 checksum to GitHub Releases after verification. The Docker acceptance fixture declares a subnet for its pinned test peer on CI. |
| SPEC-010/AC27 | Publish two accessible CLI walkthroughs, A2A first and MCP second. Show a tested install, local check, conversion and expected output without JavaScript. Enhance with copy controls, language selection and a sample or local file switch. Include the pages in navigation and the sitemap. |
| SPEC-010/AC28 | The installed A2A and MCP example checks exit zero with one success line after listener shutdown and no framework diagnostics on stderr under standard JVM settings. Preserve real failure diagnostics and JSON exit semantics. |
| SPEC-010/AC29 | CLI convert exports every eligible operation by default. Multiple operations share one ZIP with README.md, operations.json and one standalone project per operation. A single eligible operation or --operation ID keeps the flat project layout. Report exported, eligible and excluded counts, expose IDs in JSON, keep --list read-only and preserve runtime and web policies. |
| SPEC-010/AC30 | Illustrated A2A and MCP CLI guides show Petstore 3 with 19 eligible operations, single selection and listing. Keep installation, mock check and examples readable without scripts. Language and scope controls update the copyable command and illustrative output together. Use accessible, responsive layouts and local assets. The English repository README illustrates the conversion and preserves runnable commands and links. |
| SPEC-010/AC31 | Keep consulting alongside header actions. Link the CLI shortcut in the protocol bar to the current A2A or MCP guide. Both CLI guides and the repository README link to the public support checkout. Every public HTML page declares the API2Agent favicon. Keep checkout and quote requests explicit. |
| SPEC-010/AC32 | Only the public site may offer optional GA4 on its five canonical pages when configured with a public measurement ID. Require explicit, revocable consent before any tag request. Keep the converter isolated from third-party scripts. Limit measurement to page views, successful user conversions, protocol and language selections, successful copies, project download requests and Studio, contact and support clicks. Exclude document data, names, URLs supplied by visitors, query strings, referrers, generated code and form contents. Default to no measurement when disabled or blocked. When the site supplies a Google container, configure a single consent-aware loader at the start of each public page head and use only that container for the GA4 destination. |

Build a separate static entry, validate the generated files and security headers, and run the browser suite with network requests blocked after startup. Check the public domain and support route after deployment.

## Run an example

Paste or upload OpenAPI, select a protocol and language, then choose a read operation below the code. Download the project and unzip it. The README lists the required toolchain, upstream settings and run command. Start the upstream service first if the document uses a loopback URL.

If the document declares only a server path such as `/api/v3`, the ZIP can be downloaded immediately. Set `AGENT_UPSTREAM_ORIGIN` when running the extracted project. For Petstore 3, use `https://petstore3.swagger.io` and keep `/api/v3` in the OpenAPI document.

For a remote HTTP source, set `AGENT_ALLOW_REMOTE_HTTP=true` to permit an unencrypted connection. Both remote schemes require `AGENT_UPSTREAM_PEERS` with the approved public IPv4 addresses for the selected source. Use plain HTTP examples with public data only.

For an authenticated upstream, configure an HTTPS origin and approved peers. Replace `REPLACE_ME` in the local settings shown in the project README. Use `AGENT_UPSTREAM_API_KEY` for a declared header API key or `AGENT_UPSTREAM_ACCESS_TOKEN` for an access token obtained from the upstream identity provider. A2A requires a separate `AGENT_ACCESS_TOKEN` for protected discovery and invocation.

For a write or session operation, point the example at a test API and set `AGENT_ALLOW_SENSITIVE_OPERATIONS=true`. Edit the supplied request before invoking the example. For a binary upload, use a base64-encoded body.

For A2A, fetch the Agent Card at `http://127.0.0.1:8080/.well-known/agent-card.json` and send the sample request to `/message:send`. For MCP, configure a client with the run command in the extracted directory and send the sample tool call after initializing the stdio session.

The quick converter provides integration examples for local use. Use Studio Pro to review broader mappings, test and configure protected deployments. Existing callers can use the launcher API and the CLI `quick --peers APPROVED_PEER_IPS` command with the reviewed plan on standard input.

The Swagger tile uses the [Swagger UI favicon](https://github.com/swagger-api/swagger-ui/blob/v5.31.0/dist/favicon-32x32.png). Its upstream license and notice are included in the Studio package.

### Full operation coverage verification

1. Reproduce the exclusions with a deterministic fixture for AC14 and verify the official Petstore document separately.
2. Extend the quick-example catalog for the request, response and authentication shapes in AC14 and AC15. Keep the Studio Pro and launcher policies.
3. Render the declared request and input schema for each language. Extend the native transport and projection helpers with runtime opt-in and separate upstream settings.
4. Verify all 19 operations in each supported target. Use synthetic services to prove dispatch and response projection. Verify authentication, the HTTPS requirement and failures before dispatch.
