# Product vision

## Mission

Make existing APIs accessible to the agent ecosystem securely, effortlessly and openly. The user should not need to understand our implementation language, rewrite their service, pay for inference, or become an expert in A2A and MCP before their first useful test.

## Users and jobs

Backend developer: import OpenAPI, expose a controlled set of operations, test them and give an agent client a usable endpoint. AI engineer: discover and invoke existing business capabilities, inspect typed schemas and errors. Platform/security engineer: deploy a reproducible runtime with existing identity, secret and network controls. Open-source contributor: reproduce a bug locally, add a protocol/provider adapter, contribute with tests.

## Value proposition

Convert. Inspect. Test. Secure. Deploy. The core product combines conversion, runtime execution, verification and distribution. The user can opt into protocols and only explicitly selected operations. The runtime does not make an arbitrary API intelligent; future optional reasoning adds semantic routing with explicit boundaries.

## Success measures

Proposed developer-experience targets: one-command demo with no keys/LLM, first mock conversion within 30–60 seconds, first supported live read within about 60–120 seconds given valid infrastructure and credentials, no extra upstream source code. Measure on documented fixtures and reference hardware. Track release downloads (including container pulls), active/repeat use where voluntarily reported, successful quickstarts, contributor onboarding, issues resolved and GitHub stars. Counts are imperfect proxies for users. Aspirational 12-month targets discussed: 10,000 stars, 100,000 downloads, 50 contributors; not forecasts or launch gates. No default tracking/phone-home.

## Adoption plan

Private development; early feedback from trusted developers; public release with verified README quickstart, short demo recording, reproducible examples, clear compatibility matrix, security disclosures and issue templates. Publish signed images to GHCR first; consider Docker Hub, Maven Central and native distributions later. Share technical write-ups and demos in relevant open-source communities, Show HN, Java and A2A/MCP communities, LinkedIn and developer channels. Do not claim compatibility with third-party products without testing.

## Scope and non-goals

See ROADMAP and MVP backlog. No SaaS billing, full agent marketplace, orchestration platform or universal enterprise identity system in v0.1. No guaranteed conversion of every OpenAPI document. No autonomous actions or financial writes in the initial demo. Future monetization is a hypothesis, not a prerequisite.
