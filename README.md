# API2Agent

**Turn an OpenAPI spec into an A2A agent or an MCP server.**

Already have a REST API? Paste your spec and pick a language. You get the source code, dependencies, and a sample request in one ZIP.

[**Try the converter →**](https://api2agents.com/) · [Run locally](#run-locally) · [Contribute](CONTRIBUTING.md) · [Apache 2.0](LICENSE)

[![API2Agent showing GET /health on the left and the generated Python agent on the right](docs/images/openapi-to-agent.png)](https://api2agents.com/)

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

Install JDK 25, Node.js 24.15.0, and npm. Run these commands from the repo root to open the converter.

```sh
./mvnw clean verify
java -jar api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar studio
```

On Windows, use `.\mvnw.cmd clean verify` for the first command.

You can also test both protocols with a built-in sample API. You'll see `DEMO_VERIFIED` if both calls pass.

```sh
java -jar api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar demo --check --json
```

Use [local Studio](docs/specs/007-studio-verification/usage.md) to review permissions, test calls, and export a deployment for [Docker Compose](docs/specs/008-deployment-cli/usage.md).

## Get involved

Found an endpoint that doesn't convert? A small OpenAPI example with fake data helps us reproduce it. See [Contributing](CONTRIBUTING.md) or [report a security issue privately](SECURITY.md).

[OpenAPI support](docs/OPENAPI_COMPATIBILITY.md) · [Architecture](docs/ARCHITECTURE.md)
