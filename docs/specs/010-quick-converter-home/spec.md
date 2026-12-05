# SPEC-010 — Quick converter home

The local CLI opens a two-panel converter with pasted OpenAPI JSON or a dropped JSON/YAML file. A2A with Java shows a standalone Spring application. The other language and protocol combinations show runnable launchers. Go, C#/.NET and Rust are available from the secondary language selector for A2A. The Studio Pro entry opens the existing authenticated Studio for review, testing and deployment. Commercial access is a separate decision.

| ID | Acceptance |
| --- | --- |
| SPEC-010/AC1 | The root opens with a synthetic example. Editing or uploading a spec updates the current result. The protocol is a single choice. Three prominent languages and the secondary A2A language selector deliver the selected source through copy and download. The layout supports keyboard interaction and narrow screens. |
| SPEC-010/AC2 | Conversion uses the shared OpenAPI parser and review machinery over a same-origin loopback request. It makes no source API calls, accepts uploads up to 64 KiB and reports ineligible operations without emitting unchecked grants. |
| SPEC-010/AC3 | Launcher conversion selects up to 24 anonymous GET or HEAD operations with a fixed resource path, one explicit HTTPS base, and no required inputs. A declared anonymous alternative may be used. The result excludes authenticated operations, writes, ambiguous destinations and unreviewable response contracts. Launcher response projection selects only declared non-credential scalar fields. |
| SPEC-010/AC4 | A downloaded launcher contains the reviewed mapping and runs with the packaged API2Agent JAR and approved peer IPs. The local runtime checks the review and pins the supplied peers, exposes one authenticated loopback protocol and provides its private connection file. Generation leaves Live disabled. |
| SPEC-010/AC5 | Studio Pro transfers a pending bootstrap fragment directly to the existing Studio. The normal Studio route, session guard and demo launcher continue to work. |
| SPEC-010/AC6 | The hero displays OpenAPI and Swagger on the input side and A2A and MCP on the output side. Python, Java and Node.js stay prominent. Go, C#/.NET and Rust appear under More languages for A2A, based on the [official A2A SDK list](https://a2a-protocol.org/latest/sdk/). Switching to MCP while an additional language is selected resets the source to Python. |
| SPEC-010/AC7 | A2A with Java is the initial selection. The preview shows the same Java class delivered in a complete Maven ZIP. The Java application uses the official A2A SDK types for Agent Card and A2A 1.0 HTTP+JSON message exchange. Generated skills and explicit REST method calls use the OpenAPI operation IDs, summaries and paths. The project includes its dependencies and a ready-to-send request, and runs on Java 25 with `mvn spring-boot:run`. No launcher or API2Agent runtime is required. |
| SPEC-010/AC8 | Native Java covers anonymous GET/HEAD with either no request inputs or required, unconstrained integer path parameters (including int32/int64). The source is one explicit HTTPS DNS origin with operator-pinned public IPv4 peers, or HTTP on localhost/127.0.0.1. The application listens on IPv4 loopback, validates messages and path values, rejects redirects, checks upstream success statuses, excludes credential-bearing and unsupported operations, and projects declared top-level non-credential scalar response fields. Undeclared response bodies return only the status unless explicitly enabled for a local loopback source. Studio Pro and launcher policy retain their original HTTPS and review requirements. |

## Implementation and verification

1. Extend the loopback shell and add a same-origin conversion route that builds a limited preview using the existing Studio review. Test the route, preview integrity, projection and exclusions.
2. Add the CLI entry for the generated source. It reads a bounded preview from standard input, validates the review, applies explicit peer approval and starts the shared local runtime. Exercise the resulting HTTPS listener with independent A2A and MCP clients.
3. Implement separate frontend entry and script templates. Verify input, output, downloads, the Studio handoff and keyboard/mobile layout on the packaged launcher.

## Run a Java A2A project

Select **A2A → Java**, download the project and unzip it. Use Java 25 and run `mvn spring-boot:run` in the extracted folder. Read `README.md` for the upstream settings and use the included A2A request with the Agent Card at `http://127.0.0.1:8080/.well-known/agent-card.json`. The Java project is for local integration and testing. Use Studio Pro for protected deployments.

## Run a launcher

Download a script and put a copy of the packaged CLI beside it as `api2agent.jar`, or set `API2AGENT_JAR` to the path of that archive. Use Java 25. Python and Node.js launchers also require their respective interpreter.

```text
python agent.py APPROVED_PEER_IPS
java Agent.java APPROVED_PEER_IPS
node agent.mjs APPROVED_PEER_IPS
go run agent.go APPROVED_PEER_IPS
dotnet run --file Agent.cs -- APPROVED_PEER_IPS
rustc agent.rs
./agent APPROVED_PEER_IPS
```

The C# source uses .NET SDK 10 or later. Run the compiled Rust launcher as `.\agent.exe` on Windows.

Replace `APPROVED_PEER_IPS` with the reviewed IP addresses of the HTTPS destination displayed in the converter. Separate multiple addresses with commas. The runtime validates these peers and checks them again when it connects. The local agent prints the endpoint and path to a private connection file with temporary credentials. It closes after 15 minutes or when stopped.

The Swagger tile uses the [Swagger UI favicon](https://github.com/swagger-api/swagger-ui/blob/v5.31.0/dist/favicon-32x32.png). Its upstream license and notice are included in the Studio package.
