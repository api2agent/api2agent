# API2Agent CLI

Convert OpenAPI operations to A2A agents or MCP servers. Requires Node.js 22+ and JDK 25. The package includes the CLI and a sample API.

```sh
api2agent serve a2a --example --check
api2agent convert --example
```

The first command tests a simulated response locally. The second writes `a2a-python.zip` in your current directory.

```sh
api2agent convert openapi.yaml --output agents.zip
api2agent convert openapi.yaml --list
api2agent convert openapi.yaml --operation getHealth --protocol mcp --language java
```

By default the ZIP includes all eligible operations. For multiple operations, open README.md or operations.json to find each standalone project under operations/. Use --operation with an ID from the list to export just one project at the ZIP root. Keep credentials outside the OpenAPI document.

[CLI guide](https://github.com/api2agent/api2agent/blob/develop/docs/CLI.md) · [Web converter](https://api2agents.com/)
