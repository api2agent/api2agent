# API2Agent CLI

Convert one OpenAPI operation to an A2A agent or MCP server. Requires Node.js 22+ and JDK 25. The package includes the CLI and a sample API.

```sh
api2agent serve a2a --example --check
api2agent convert --example
```

The first command tests a simulated response locally. The second writes `a2a-python.zip` in your current directory.

```sh
api2agent convert openapi.yaml --list
api2agent convert openapi.yaml --operation getHealth --protocol mcp --language java
```

Choose an ID from your list. Unzip the result and follow its README. Keep credentials outside the OpenAPI document.

[CLI guide](https://github.com/api2agent/api2agent/blob/develop/docs/CLI.md) · [Web converter](https://api2agents.com/)
