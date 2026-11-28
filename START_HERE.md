# Start here — maintainer setup

This archive is a planning package only. It contains no implemented runtime, build files, binaries or credentials. Extract it into a temporary directory, review the files, then copy them into the root of your existing private repository. Do not blindly overwrite existing README, license or engineering rules. Merge any existing content deliberately. The archive has a flat repository-root layout.

From the cloned repository, check the remote, branch and working tree. Configure the repository-local Git identity and create a feature branch:

```bash
git remote -v
git status --short
git config --local user.name "Adriano Sousa"
git config --local user.email "adriano.dssousa@gmail.com"
git switch -c feature/000-project-blueprint
git status --short
```

If the repo is empty, initialize the base and review workflow with the maintainer first. Review all copied files, then stage only intended documentation and commit:

```bash
git add AGENTS.md README.md START_HERE.md ROADMAP.md SECURITY.md CONTRIBUTING.md docs
git diff --cached --stat
git diff --cached --check
git diff --cached
git commit -m "docs(spec): establish project blueprint"
git log -1 --format=fuller
```

Only stage LICENSE if intentionally adding it; an existing license must not be overwritten without review. If the initial GitHub README or other files differ, resolve them before staging. Pushing and opening a PR are separate maintainer-authorized actions. To associate commits with the GitHub account, the email must be verified there; using an explicit email may make it visible when the repository becomes public.

## First implementation session

Open the cloned repository in your coding environment and provide the text in `docs/IMPLEMENTATION_KICKOFF.md`. `AGENTS.md` is the permanent instruction entry point. The first task is a review of this baseline and approval of SPEC-001, not generating the entire application at once. No repository changes have been performed by the creator of this ZIP.
