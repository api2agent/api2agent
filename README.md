# API2Agent

**Turn an OpenAPI spec into an A2A agent or an MCP server.**

Already have a REST API? Paste your spec and pick a language. You get the source code, dependencies, and a sample request in one ZIP.

[**Try the converter →**](https://api2agents.com/) · [CLI quick start](#convert-from-the-terminal) · [Run locally](#run-locally) · [Contribute](CONTRIBUTING.md) · [Apache 2.0](LICENSE)

[![API2Agent showing GET /health on the left and the generated Python agent on the right](docs/images/openapi-to-agent.png)](https://api2agents.com/)

## Convert from the terminal

Install with npm from GitHub Releases. You need Node.js 22+ and JDK 25.

```sh
npm install -g https://github.com/api2agent/api2agent/releases/download/cli-v0.1.2/api2agent.tgz
api2agent convert --example
```

You get **a2a-python.zip** with the source, setup steps and a sample request for `getHealth`. Replace `--example` with your OpenAPI file to convert every eligible operation. For multiple operations, open `operations.json` to find each project in `operations/`. Add `--operation getHealth` to export just one by ID.

```sh
api2agent serve a2a --example --check
api2agent convert openapi.yaml --protocol mcp --language java
```

The first command verifies A2A against a simulated API. The second creates a ZIP with an MCP project for each eligible operation.

[**A2A walkthrough**](https://api2agents.com/cli-a2a/) · [MCP walkthrough](https://api2agents.com/cli-mcp/) · [CLI reference and source build](docs/CLI.md)

## Try it with one endpoint

Open the [converter](https://api2agents.com/) and click **Load example**. Select `GET /health` and switch between the two protocols.

| Choose | What the generated code does |
| --- | --- |
| **A2A** · Agent2Agent | Lists `getHealth` as a skill in the Agent Card and handles requests at `/message:send`. |
| **MCP** · Model Context Protocol | Exposes `getHealth` as a tool your MCP client can call over stdio. |

Generate code for either protocol in **Python**, **Java**, **Node.js**, **Go**, **C#**, or **Rust**.

The example uses a placeholder URL. To try your own API, paste OpenAPI 3.0 or 3.1 JSON, or upload a JSON or YAML file. Click **Download project**, follow the setup steps in the ZIP, then send the sample in `request.json`.

The **free converter** runs in your browser and exports one operation at a time.

Prefer to select endpoints in your browser? [Studio Pro](https://studio.api2agents.com/studio/) bundles your selection for **£5**. It processes the spec on the server, so remove secrets before uploading.

## Run locally

To open the browser UI with the installed CLI, run:

```sh
api2agent studio
```

Use [local Studio](docs/specs/007-studio-verification/usage.md) to review permissions, test calls, and export a deployment for [Docker Compose](docs/specs/008-deployment-cli/usage.md).

## Get involved

Found an endpoint that doesn't convert? A small OpenAPI example with fake data helps us reproduce it. See [Contributing](CONTRIBUTING.md) or [report a security issue privately](SECURITY.md).

[OpenAPI support](docs/OPENAPI_COMPATIBILITY.md) · [Architecture](docs/ARCHITECTURE.md)
