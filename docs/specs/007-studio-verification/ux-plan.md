# Studio guided setup implementation

The maintainer requested the [corrective UX contract](ux-contract.md). The existing Studio shows an operation sidebar, requires technical connection fields in Mock and exposes separate protocol and permission steps. Import accepts local files only. Verification runs a single protocol at a time and downloads a review. The CLI validates that review and creates the deployment package.

## Visual direction

Use one centered column with an 820 px form width, navy ink `#112238`, an off-white `#f4f8f9` canvas, white `#ffffff` form surfaces, teal `#006774` for actions and muted `#52636e` supporting text. Use a local sans-serif UI font and monospace for method paths and identifiers. Keep the top progress rail compact and collapse it to the current step and a progress line on narrow screens. Add local outline icons where they distinguish uploading, connecting, choosing protocols, reviewing access and reading a result. Leave essential labels in text and let advanced details open on demand.

| Step | First action | Main contents |
| --- | --- | --- |
| Import | Import API or Try demo | File drop or approved source URL, followed by a compact import outcome |
| Connection | Continue | Mock or Live, with applicable Live fields and configuration check |
| Agent | Continue | Inferred name, A2A and MCP, deterministic execution |
| Security | Continue | Operation choices, reviewed resource and response fields, caller access |
| Test | Run test | Operation and protocol choices, actual result and gated completion actions |

## Integration

- Keep local administrator authentication and deployment production isolation. Use bounded, preapproved HTTPS source routes and preserve proof of the selected upstream policy.
- Keep temporary credentials in the guard's session. Use the official MCP and A2A adapters and the existing executor for both modes. Server-side changes invalidate affected review and test results before export.
- Reuse the CLI package assembler for the optional browser deployment download. The CLI archive supplies the exporter through a narrow Studio interface. The package format stays unchanged inside the downloaded ZIP.
- Exercise the existing browser fixture with real setup, both protocol results, alternate source and invalidation. Verify the independently configured Live fixture, keyboard navigation and layouts at 390, 768 and 1440 px. Record unverified criteria before maintainer visual acceptance.
