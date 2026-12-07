# API2Agent — repository engineering instructions

## Authority and workflow

This file applies throughout the repository. Read `docs/PROJECT_CONTEXT.md`, `docs/PRODUCT_VISION.md`, `docs/ARCHITECTURE.md`, `docs/TECHNICAL_SPECIFICATION.md`, `docs/SECURITY_ARCHITECTURE.md`, `docs/THREAT_MODEL.md`, `docs/SPEC_DRIVEN_DEVELOPMENT.md`, `docs/MVP_BACKLOG.md` and `docs/DEVELOPMENT_STATUS.md` before beginning. Read the relevant feature specification in `docs/specs/` and applicable ADRs. The approved specification and ADRs govern implementation; resolve contradictions by documenting a proposed change and obtaining maintainer approval before coding. Do not silently drop requirements. This blueprint is a planning baseline, not evidence of implemented functionality.

## Non-negotiable engineering rules

- Use English for source identifiers, UI text, filenames, specifications, documentation, tests, issues, commit messages and pull requests.
- Write self-explanatory code. Do not add source-code comments, Javadoc, commented-out code, TODO/FIXME comments, or explanatory inline comments in authored source and tests. Put rationale in specifications, ADRs, descriptive names and tests. Do not remove upstream legal notices or mandatory generated metadata; if a tool or license requires an exception, report it before introducing the affected material. No gratuitous comments in configuration or scripts either.
- Do not include references to coding assistants, AI model names, generation prompts, tool attribution, or model-specific branding in implementation artifacts, source, UI, logs, documentation intended for distribution, commits or release notes. Do not add assistant co-author trailers by default. This is a product-neutrality rule, not a claim that work was performed without assistance; respect platform-required attribution, licenses and legal obligations. The future optional LLM integration may document supported providers/models in its dedicated product configuration, only where technically necessary and explicitly approved.
- Java 25 LTS, Maven multi-module, Spring Boot for the runtime, React/TypeScript for Studio. Pin mutually compatible dependency and protocol versions after verification. Use official protocol SDKs where practical; do not reimplement protocols unnecessarily.
- Follow SOLID, KISS, YAGNI, DRY, separation of concerns, clean/hexagonal boundaries, composition over inheritance and testability. Prefer small cohesive modules, meaningful names, immutable domain objects, explicit errors and simple designs. Use design patterns when they solve a real problem, not as ceremony.
- Spec-Driven Development (SDD) plus TDD: specification and acceptance tests precede implementation; see `docs/SPEC_DRIVEN_DEVELOPMENT.md`. No unapproved feature work. Tests must be deterministic and isolated by default. No live credentials in tests.
- Secure by default; deny by default; least privilege; fail closed. Never bypass source API authorization. All execution paths, including Studio and future LLM paths, share policy enforcement. No mandatory LLM, database, broker, cloud account or telemetry.
- Never place secrets, tokens, private data, customer API specifications or sensitive logs in Git, images, export packages, prompts or issue descriptions. Use fixtures with synthetic data. Never print resolved credentials. Treat imported specs and responses as untrusted.
- No unsupported features disguised as working features. Reject unsupported semantics explicitly. Do not silently weaken schema validation or security to pass tests.

## Git identity and collaboration

Configure repository-local identity, after verifying the working tree and the actual repository:

```bash
git config --local user.name "Adriano Sousa"
git config --local user.email "adriano.dssousa@gmail.com"
git config --local --get user.name
git config --local --get user.email
```

All project commits created on the maintainer's behalf must use `Adriano Sousa <adriano.dssousa@gmail.com>` as author and committer. Verify both before committing and after creating a commit. Do not change global configuration, impersonate another person, rewrite existing author history, spoof signatures or bypass required platform attribution. Git authentication, account identity and commit signing are separate; report conflicts with environment-enforced identity. If the identity cannot be set correctly, stop before committing and report the blocker.

Use a new branch `feature/<spec-id>-<short-kebab-case-name>` for every implementation work item, including fixes and documentation tasks (e.g. `feature/001-foundation`). Never commit directly to `main`. Start each feature from the current local `develop` in the repository's existing checkout. Complete one feature branch at a time in this checkout and preserve user changes. Make small atomic Conventional Commits (`feat(core): ...`, `test(security): ...`, `docs(spec): ...`, `fix(http): ...`). Review the diff and run relevant gates before each commit. Verify `git log -1 --format=fuller`. After local checks pass, switch back to `develop` in the same checkout and merge the feature locally. Verify the integrated result and delete the merged local feature branch with `git branch -d`. The maintainer reviews from `develop`. Pushing, opening pull requests, merging into any other target, changing visibility, publishing and releasing require explicit authorization for the operation. Do not force-push or rewrite history without explicit authorization. Never commit secrets, build output or local settings. For an empty repository with no base commit, coordinate initial setup with the maintainer.

## Definition of done

- Approved spec and traceable acceptance criteria; implementation bounded to the work item.
- Red/green/refactor evidence where feasible, unit and integration tests and appropriate protocol/security negative tests.
- Build, static checks, dependency review and secret checks pass; any skipped gate is explicitly reported and blocks release if mandatory.
- No unauthorized changes, comments in authored code, hard-coded secrets or undocumented public contract changes.
- Update relevant specs/ADRs, docs and `docs/DEVELOPMENT_STATUS.md` with actual commands, results, risks and next task. Mark a task complete only with evidence.
- Provide a concise review summary and commit metadata for the maintainer's review on `develop`. The maintainer owns acceptance.
