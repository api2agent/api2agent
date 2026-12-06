# API2Agent

**Your APIs are already built. Make them agent-ready.**

API2Agent exposes approved REST operations described by OpenAPI through A2A and MCP. It runs deterministic calls against the existing upstream API and preserves the upstream's business authorization.

## Status

The repository includes local OpenAPI conversion, MCP and A2A endpoints, Studio and a CLI that exports reviewed Docker Compose deployments. See [development status](docs/DEVELOPMENT_STATUS.md) for verification evidence and outstanding gates.

## Quickstart

Build with JDK 25, Node.js 24.15.0 and npm. Run `.\mvnw.cmd -B -ntp clean verify` on Windows or `./mvnw -B -ntp clean verify` on Linux and macOS.

```sh
java -jar api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar demo
```

The `demo` command opens Studio with a synthetic REST fixture. Append `--check --json` for headless verification. Use `studio` to open the quick converter and paste or upload an OpenAPI document. Choose A2A or MCP and a language to see a runnable example for one operation. Copy the main file or download the project with its dependencies, run instructions and sample request. A2A supports Java, Python, Node.js, Go, C# and Rust. MCP supports Java, Python and Node.js. Select **Studio Pro** to review permissions, run Mock or Live tests, and configure deployment. Follow the [quick converter](docs/specs/010-quick-converter-home/spec.md), [Studio](docs/specs/007-studio-verification/usage.md) or [CLI and Docker](docs/specs/008-deployment-cli/usage.md) guide. See the [OpenAPI compatibility matrix](docs/OPENAPI_COMPATIBILITY.md) for supported inputs.

## Intended workflow

Import an OpenAPI document, review compatibility, configure upstream access, explicitly authorize operations, inspect generated capabilities, test in mock or live mode, and export a portable deployment. The runtime enforces policy and delegates final business authorization to the original API.

## Development

With a Java 25 JDK, Node.js 24.15.0 and npm on the path, run `./mvnw clean verify` from the repository root, or `.\mvnw.cmd clean verify` on Windows. The first build downloads Maven and dependencies. The tests run without accounts or credentials.

Start with [AGENTS.md](AGENTS.md), [Project context](docs/PROJECT_CONTEXT.md), [Spec-driven development](docs/SPEC_DRIVEN_DEVELOPMENT.md), [MVP backlog](docs/MVP_BACKLOG.md) and [Development status](docs/DEVELOPMENT_STATUS.md). Feature specs are under `docs/specs/`; decisions under `docs/adr/`.

Use the [contribution guide](CONTRIBUTING.md) for changes, the [security policy](SECURITY.md) for private reporting and the [local candidate guide](docs/specs/009-release-hardening/local-candidate.md) to build and verify an OCI candidate.

The repository is private during initial development. No public release or package publication is authorized by this document.
