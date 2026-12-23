# API2Agent CLI

Use `convert` for source code. Use `serve` for a local protocol endpoint.

## Install with npm

Install Node.js 22+ and JDK 25. Run these commands in PowerShell, bash or zsh.

```sh
npm install -g https://github.com/api2agent/api2agent/releases/download/cli-v0.1.2/api2agent.tgz
api2agent serve a2a --example --check
api2agent convert --example
```

The [GitHub release](https://github.com/api2agent/api2agent/releases/tag/cli-v0.1.2) includes the compiled JAR and a sample. The check prints `MOCK_VERIFIED` and the conversion writes `a2a-python.zip`. No clone or build is required. If PowerShell blocks scripts, use `npm.cmd` and `api2agent.cmd`.

[Illustrated A2A guide](https://api2agents.com/cli-a2a/) · [Illustrated MCP guide](https://api2agents.com/cli-mcp/)

## Build from source

Install JDK 25, Node.js 24.15.0 and npm. The first command downloads build dependencies and packages the CLI. Later runs reuse the JAR.

```sh
git clone --branch develop https://github.com/api2agent/api2agent.git
cd api2agent
./api2agent convert examples/health.yaml
```

For a checkout, replace `./api2agent` with `.\api2agent.cmd` on Windows. No PowerShell script is needed. After updating an existing checkout, rebuild with `./mvnw -pl api2agent-cli -am package` or `.\mvnw.cmd -pl api2agent-cli -am package`.

The remaining examples use the installed CLI. In a checkout, use `./api2agent` instead of `api2agent` and `examples/health.yaml` instead of `--example`.

## Generate a project

The example creates `a2a-python.zip` in your current directory. The sample host `api.example.test` is a placeholder. To call a real service, put your server URL in the spec before converting.

```sh
api2agent convert openapi.json --output agents.zip
api2agent convert openapi.json --list
api2agent convert openapi.json --operation getProduct --protocol mcp --language java --output product.zip
```

The first command exports all eligible operations in one ZIP. For example, a Petstore spec with 19 eligible operations gives you 19 standalone projects. Open the top-level `README.md` or `operations.json` to find a project under `operations/`. Each project has its own source, setup instructions and `request.json`. Run one at a time if they share a port.

Use `--list` to see IDs and reasons for exclusions without writing a ZIP. To export just one project, replace `getProduct` with an ID from your list. When only one operation is exported, its files are at the ZIP root. If your output already exists, choose a new name with `--output`.

| Option | Values |
| --- | --- |
| `--protocol` | `a2a` (default), `mcp` |
| `--language` | `python` (default), `java`, `node`, `go`, `dotnet`, `rust` |
| `--operation` | One eligible operation ID. Omit to convert all eligible operations. |
| `--output` | New ZIP path. Defaults to `<protocol>-<language>.zip`. |
| `--json` | JSON on stdout includes `exported`, `eligible`, `excluded` and the `operations` array of exported IDs. Single exports also include `operation`. Diagnostics and runtime logs may appear on stderr. |

Use a regular UTF-8 OpenAPI 3.0 or 3.1 JSON or YAML file up to 64 KiB with local references. Conversion runs locally without contacting the API. Unzip the project, read `README.md`, supply any settings listed in `.env.example` through your environment and try `request.json`. Keep credentials out of the spec and version control.

## Serve a local endpoint

```sh
api2agent serve a2a --example
```

This starts a temporary HTTPS listener on 127.0.0.1. It prints the Agent Card, endpoint URL and connection file path. In another terminal, replace the quoted path below with the printed path.

```sh
api2agent local-call --connection "PATH_TO_CONNECTION_FILE" --operation getHealth
```

The sample returns `{"status":200,"body":{"status":"ok"}}`.

For MCP, run `api2agent serve mcp --example`. The temporary server uses HTTPS. The MCP projects from `convert` use stdio.

- **Mock by default.** The listener uses a synthetic response from the declared schema. Add `--check` to invoke the operation once and exit. This tests the built-in runtime independently of the generated ZIP.
- **One read.** Choose an anonymous GET or HEAD with a single HTTPS server, no body, path variables or required inputs. If several qualify, add `--operation ID`. Use `convert` for parameterized or protected operations and writes.
- **Live by request.** For a trusted API, specify both `--operation ID` and `--peers IP1,IP2` with the destination's approved public IPs. This enables real upstream calls. You cannot combine it with `--check`.
- **Stop.** Press Ctrl+C or wait 15 minutes. The connection file contains temporary access tokens and a certificate. Keep it private.

For production, use a [reviewed deployment package](specs/008-deployment-cli/usage.md).
