# Studio guided setup verification

The [corrective contract](ux-contract.md) is implemented for local review. The five-step layout uses local SVG icons, focused forms and collapsed technical details. The capture procedure uses the actual Studio served by the Maven fixture. It records screens at 1440 and 390 CSS pixels and checks layout at 768 CSS pixels.

| Criteria | Evidence and scope |
| --- | --- |
| UX-01 | `studio_browser.mjs` checks the five step names, Import first and disabled future steps. |
| UX-02, UX-03 | The browser imports approved HTTPS JSON and a separate YAML file, rejects a malformed file and shows the actual operations and disabled unsupported items. `StudioCorrectiveContractTest` verifies metadata, counts and unapproved source rejection. |
| UX-04, UX-05 | The browser checks hidden Mock connection fields and exercises explicit Live setup. The HTTPS fixture counts document, token and business requests independently. Production confirmation is implemented in the wizard and checked on its server-side state transition. |
| UX-06, UX-07 | Chromium exercises API key and OAuth Client Credentials forms, cleared temporary fields, sign-out and empty persistent web storage. Basic and Bearer input variants and provisioned reference selection require additional browser coverage. |
| UX-08 | The HTTPS fixture accepts the browser-triggered client credentials check and observes a real token exchange. The UI reports that API permission checks are pending until Test. |
| UX-09, UX-10 | The browser checks the inferred name, enabled MCP and A2A defaults, disabled progression with no protocol, and unavailable non-deterministic modes. |
| UX-11, UX-12 | The browser checks blocked writes and explicit safe-read selection. `DeploymentRuntimeTest` exercises protocol audience isolation and exact reviewed grants. `StudioCorrectiveContractTest` prevents direct export without Live evidence. |
| UX-13, UX-14 | The browser verifies the projected `id` and omission of the product name, forms derived from the selected operation and mandatory resource review. TypeScript and JVM tests cover validation of arguments, projections and zero-call denials. |
| UX-15, UX-16 | Chromium runs actual Mock and Live requests independently over MCP and A2A. `StudioCorrectiveContractTest` also exercises Mock for a protected imported API. `StudioLiveFixture` verifies explicit Live consent and suppresses a reflected credential. |
| UX-17 | The browser records an actual 404, distinguishes it from passing invocations and offers recovery guidance. Additional upstream failure categories remain covered by the executor and adapter integration suites. Full browser parameterization of those categories is pending. |
| UX-18, UX-24 | The browser changes a reviewed resource, checks that passing evidence disappears, revisits steps and reloads a nonsecret import. `StudioCorrectiveContractTest` checks that protocol changes revoke approvals and disable stale review downloads. |
| UX-19 | The browser opens the workspace and inspects actual MCP and A2A discovery. It verifies the Mock export block and a secret-free review download. `DeploymentPackageTest` compares the Studio ZIP with actual CLI export files. A successful protected ZIP download through the full browser and CLI launcher remains to be exercised. |
| UX-20 | Chromium checks keyboard entry, heading focus and layout at 390, 768 and 1440 CSS pixels. axe-core checks WCAG 2 A/AA and 2.1 A/AA selectors on 11 screens. Manual screen-reader and maintainer visual acceptance remain pending. |
| UX-21, UX-22 | `DeploymentRuntimeTest` confirms the production listener hides Studio. `StudioHttpTest` covers the authenticated demo launcher, and `DeploymentPackageTest` exercises the headless demo over both protocols. |
| UX-23 | Source URL denial and local-reference restrictions are exercised by the Studio and conversion tests. The browser's route monitor records no off-origin requests. The shared REST tests retain protected header and destination denials. |

The Studio guide lists the fixture and browser commands. SPEC-009 requires the maintained visual approval and a candidate rebuilt from the corrected code. Use the [operator guide](usage.md) to reproduce the checks.
