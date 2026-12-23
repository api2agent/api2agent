[![API2Agent — Generate A2A agents or MCP servers from OpenAPI](docs/images/api2agent.svg)](https://api2agents.com/)

<p align="center">
  <a href="https://api2agents.com/"><strong>Try the converter</strong></a> &nbsp;·&nbsp;
  <a href="https://api2agents.com/cli-a2a/">A2A&nbsp;guide</a> &nbsp;·&nbsp;
  <a href="https://api2agents.com/cli-mcp/">MCP&nbsp;guide</a> &nbsp;·&nbsp;
  <a href="docs/CLI.md">CLI&nbsp;reference</a>
</p>

<p align="center">
  <a href="https://buy.stripe.com/9B6aEQgGv6Bn763avGdIA00"><img src="docs/images/support.svg" width="264" height="50" alt="Support API2Agent"></a>
</p>

## Your API, one project per operation

Give the CLI an OpenAPI file. Get a ZIP with **source code, dependencies and a sample request** for each eligible operation. Conversion runs locally and never calls your API.

**Python** · **Java** · **Node.js** · **Go** · **C#** · **Rust**

### Try it in your terminal

With [Node.js 22+](https://nodejs.org/en/download) and [JDK 25](https://adoptium.net/temurin/releases/?version=25), install the CLI and run the built-in check.

```sh
npm install -g https://github.com/api2agent/api2agent/releases/download/cli-v0.1.2/api2agent.tgz
api2agent serve a2a --example --check
```

> ✓ `MOCK_VERIFIED A2A getHealth passed locally.`

### Take Petstore for a spin

Save [Petstore 3](https://petstore3.swagger.io/api/v3/openapi.json) as `openapi.json` or use your own file.

```sh
api2agent convert openapi.json
```

![Petstore produces 19 Python projects. Inside the getOrderById project, request.json asks for order 1.](docs/images/petstore.svg)

Unzip **a2a-python.zip**. Pick a folder under `operations/`, open its README and fill in the settings before running it.

| Want to… | Run |
| --- | --- |
| See every operation and any exclusions | `api2agent convert openapi.json --list` |
| Export just one A2A skill | `api2agent convert openapi.json --operation getOrderById --output order.zip` |
| Generate MCP servers in Java | `api2agent convert openapi.json --protocol mcp --language java` |

<details>
<summary><strong>Prefer a browser?</strong></summary>

[Open the converter](https://api2agents.com/), load the example and pick a language. Download one endpoint at a time or use [Studio Pro](https://studio.api2agents.com/studio/) to bundle a selection for £5. Remove secrets before uploading.

[![A REST endpoint and the generated agent code side by side](docs/images/openapi-to-agent.png)](https://api2agents.com/)

Run `api2agent studio` for [local testing](docs/specs/007-studio-verification/usage.md) and [Docker deployment](docs/specs/008-deployment-cli/usage.md).

</details>

[OpenAPI support](docs/OPENAPI_COMPATIBILITY.md) · [Architecture](docs/ARCHITECTURE.md) · [Apache 2.0](LICENSE) · [Contribute](CONTRIBUTING.md) · [Report a security issue](SECURITY.md)
