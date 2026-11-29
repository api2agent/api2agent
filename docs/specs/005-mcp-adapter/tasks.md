# SPEC-005 — tasks

Contract branch: `feature/005-mcp-contract`. Adapter branch: `feature/005-mcp-adapter`.

| Task | Trace | Work | Test/evidence | Status |
| --- | --- | --- | --- | --- |
| T0 | SPEC-005/R1–R3 | Define MCP profile, discovery policy, example exchanges and expected effects | [Contract](protocol-contract.md), [reference messages](reference-2025-11-25.json) | Design verified locally |
| T1 | SPEC-005/R1, SPEC-005/AC1 | Filter tools and publish converted schemas | `McpEndpointTest`, [independent discovery](interoperability.md#recorded-results) | Verified locally |
| T2 | SPEC-005/R2, SPEC-005/AC2 | Serve pinned MCP and execute reviewed REST reads | `McpEndpointTest`, [client and conformance results](interoperability.md#recorded-results) | Verified locally |
| T3 | SPEC-005/R3, SPEC-005/AC3 | Map failures and preserve outbound isolation | `McpEndpointTest`, [client and counter results](interoperability.md#recorded-results) | Verified locally |
| T4 | All | Run gates, review the diff and record evidence | [Development status](../../DEVELOPMENT_STATUS.md) | Local checks and review complete |

No task is complete until evidence is recorded.
