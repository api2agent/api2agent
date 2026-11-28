# API2Agent

**Your APIs are already built. Make them agent-ready.**

API2Agent is a planned open-source bridge that turns existing REST APIs described by OpenAPI into secure A2A-compatible services and MCP servers, without modifying the original application or requiring an LLM for deterministic execution.

## Status

Private planning and specification phase. This repository blueprint describes intended behavior, not an available product. Commands, endpoints, images, examples and performance goals in the documentation are proposed interfaces. Do not advertise them as working until verified. The project is intended to be released under Apache-2.0 after the maintainer approves the public launch.

## Intended workflow

Import an OpenAPI document, review compatibility, configure upstream access, explicitly authorize operations, inspect generated capabilities, test in mock or live mode, and export a portable deployment. The runtime enforces policy and delegates final business authorization to the original API.

## Development

Start with [AGENTS.md](AGENTS.md), [Project context](docs/PROJECT_CONTEXT.md), [Spec-driven development](docs/SPEC_DRIVEN_DEVELOPMENT.md), [MVP backlog](docs/MVP_BACKLOG.md) and [Development status](docs/DEVELOPMENT_STATUS.md). Feature specs are under `docs/specs/`; decisions under `docs/adr/`.

The repository is private during initial development. No public release or package publication is authorized by this document.
