# Contributing

Use the [development workflow](docs/SPEC_DRIVEN_DEVELOPMENT.md) and the [repository engineering instructions](AGENTS.md). Review the relevant specification and architecture decisions before proposing a change. For a new feature or a change to a public contract, discuss the scope and acceptance criteria with a maintainer first.

1. Start from `develop` and create a feature branch named `feature/<spec-id>-<short-name>`.
2. Write tests that exercise the specification, then make the smallest implementation change that passes them. Use synthetic fixtures for APIs, credentials and payloads.
3. Run the Maven wrapper with `clean verify` from the repository root. Run the specific protocol or security checks affected by your change and record their commands and results.
4. Describe the specification, behavior change and verification in English. Keep commits small, use Conventional Commits and preserve upstream license notices. Maintainers manage integration and releases.

For a functional bug, include the version or commit, operating system, the smallest synthetic reproduction, and the expected and actual behavior. Remove credentials, production OpenAPI documents and customer data from diagnostics. Follow the [security policy](SECURITY.md) for private vulnerability reports.
