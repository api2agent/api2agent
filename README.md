# API2Agent

**Turn an OpenAPI spec into an A2A agent or an MCP server.**

Already have a REST API? Paste your spec and pick a language. You get the source code, dependencies, and a sample request in one ZIP.

[**Try the converter →**](https://api2agents.com/) · [CLI quick start](#convert-from-the-terminal) · [Run locally](#run-locally) · [Contribute](CONTRIBUTING.md) · [Apache 2.0](LICENSE)

[![API2Agent showing GET /health on the left and the generated Python agent on the right](docs/images/openapi-to-agent.png)](https://api2agents.com/)

## Convert from the terminal

From the repo root, run one command. The first run builds the CLI with JDK 25, Node.js 24.15.0 and npm.

**macOS / Linux**

```sh
./api2agent convert examples/health.yaml
```

**Windows PowerShell**

```powershell
.\api2agent.cmd convert examples/health.yaml
```

You get **a2a-python.zip** with the source, setup steps and a sample request for `getHealth`. Replace `examples/health.yaml` with your OpenAPI file to convert your own endpoint. The CLI never overwrites an existing ZIP.

For a Java MCP project, run `./api2agent convert examples/health.yaml --protocol mcp --language java`.

Want to test the protocol right away? These commands make a local call using a simulated API response and exit.

```sh
./api2agent serve a2a examples/health.yaml --check
./api2agent serve mcp examples/health.yaml --check
```

Look for `MOCK_VERIFIED`. Omit `--check` to keep the server running. On Windows, use `.\api2agent.cmd` in place of `./api2agent` throughout.

[Choose a language, select an operation or connect to a live API →](docs/CLI.md)

## Try it with one endpoint

Open the [converter](https://api2agents.com/) and click **Load example**. Select `GET /health` and switch between the two protocols.

| Choose | What the generated code does |
| --- | --- |
| **A2A** · Agent2Agent | Lists `getHealth` as a skill in the Agent Card and handles requests at `/message:send`. |
| **MCP** · Model Context Protocol | Exposes `getHealth` as a tool your MCP client can call over stdio. |

Generate code for either protocol in **Python**, **Java**, **Node.js**, **Go**, **C#**, or **Rust**.

The example uses a placeholder URL. To try your own API, paste OpenAPI 3.0 or 3.1 JSON, or upload a JSON or YAML file. Click **Download project**, follow the setup steps in the ZIP, then send the sample in `request.json`.

The **free converter** runs in your browser and exports one operation at a time.

Need several endpoints? [Studio Pro](https://studio.api2agents.com/studio/) bundles your selection for **£5**. It processes the spec on the server, so remove secrets before uploading.

## Run locally

To open the browser UI from the same checkout, run:

```sh
./api2agent studio
```

Use [local Studio](docs/specs/007-studio-verification/usage.md) to review permissions, test calls, and export a deployment for [Docker Compose](docs/specs/008-deployment-cli/usage.md).

## Get involved

Found an endpoint that doesn't convert? A small OpenAPI example with fake data helps us reproduce it. See [Contributing](CONTRIBUTING.md) or [report a security issue privately](SECURITY.md).

[OpenAPI support](docs/OPENAPI_COMPATIBILITY.md) · [Architecture](docs/ARCHITECTURE.md)
