# API2Agent

**Your APIs are already built. Make them agent-ready.**

API2Agent is a planned open-source bridge that turns existing REST APIs described by OpenAPI into secure A2A-compatible services and MCP servers, without modifying the original application or requiring an LLM for deterministic execution.

## Status

The repository includes a Java build, local OpenAPI conversion, MCP and A2A endpoints, and Studio for reviewing and verifying approved operations. Use the [local Studio guide](docs/specs/007-studio-verification/usage.md) to run the demo or provision an HTTPS sandbox. See [development status](docs/DEVELOPMENT_STATUS.md) for verification evidence and outstanding gates.

## Intended workflow

Import an OpenAPI document, review compatibility, configure upstream access, explicitly authorize operations, inspect generated capabilities, test in mock or live mode, and export a portable deployment. The runtime enforces policy and delegates final business authorization to the original API.

## Development

With a Java 25 JDK, Node.js 24.15.0 and npm on the path, run `./mvnw clean verify` from the repository root, or `.\mvnw.cmd clean verify` on Windows. The first build downloads Maven and dependencies. The tests run without accounts or credentials.

Start with [AGENTS.md](AGENTS.md), [Project context](docs/PROJECT_CONTEXT.md), [Spec-driven development](docs/SPEC_DRIVEN_DEVELOPMENT.md), [MVP backlog](docs/MVP_BACKLOG.md) and [Development status](docs/DEVELOPMENT_STATUS.md). Feature specs are under `docs/specs/`; decisions under `docs/adr/`.

The repository is private during initial development. No public release or package publication is authorized by this document.
