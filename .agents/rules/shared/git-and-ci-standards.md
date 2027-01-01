---
description: "Git, branch, commit, PR, and CI standards for ed-idp."
globs:
  - "**/*"
---

# Git & CI Standards

## 1. Conventional Commits 🔴 MUST

Commit messages follow `type(scope): summary` in the imperative mood.

- Types: `feat`, `fix`, `refactor`, `test`, `docs`, `chore`, `ci`, `build`, `perf`.
- Scope is the module or slice (`core`, `ui`, `account-portal`, `e2e`, `docs`, `ci`, or a slice
  name like `tokens`, `oauth`, `tenancy`).
- Keep the subject ≤ 72 characters; put details in the body.

```text
// ✅ GOOD
feat(tokens): add PerTenantSigningKeyService rotation lifecycle
fix(tenancy): reject header tenant when remote address is untrusted

// ❌ BAD
update code
```

## 2. Branch Naming 🔴 MUST

Short-lived branches off `main`, matching the CI trigger prefixes:

| Prefix | Use |
|---|---|
| `feat/<issue#>-<slug>` | Feature or roadmap slice tickets |
| `fix/<issue#>-<slug>` | Bug fixes |
| `chore/<slug>` | Maintenance and baseline work |
| `docs/<slug>` | Documentation-only changes |
| `ci/<slug>` | CI and build tooling |
| `test/<slug>` | Test-only changes |

Branch names use lowercase kebab-case and never contain spaces.

## 3. Pull Requests 🔴 MUST

- One PR per tracer-bullet ticket; keep it small enough to review in one pass.
- PR body contains: what changed, why, evidence it works (test command output, screenshots for
  UI/E2E), and whether the change is a one-way or two-way door.
- Link the issue (`Closes #123`) and any blocking issue.
- All required CI checks must pass before merge; the `main` ruleset requires a PR, linear
  history, and resolved review threads. The `Build & Test (JDK 25 - temurin)` required status
  check is policy but currently pending repository-admin configuration (see
  `docs/standards/conformance-audit.md`).
- Never commit directly to `main`; never force-push shared branches.

## 4. CI Pipeline 🔴 MUST

`.github/workflows/ci.yml` runs on pushes to `main`, `test/**`, `feat/**`, `release/**` and on
pull requests to `main`.

The pipeline must:

1. Build and verify with `./mvnw clean verify -B` (Java 25, Temurin).
2. Upload test reports and failure screenshots on failure.
3. Produce the JaCoCo coverage summary and post it idempotently on PRs.
4. Enforce the coverage ratchet configured in the root `pom.xml`.
5. Fail the build on Modulith verification failures.
6. Check relative Markdown links with `.github/scripts/check-doc-links.py`.

Do not weaken or skip checks to get a PR green; fix the cause or split the scope.

## 5. Repository Hygiene 🔴 MUST

- Do not commit `target/`, IDE files, `.env`, generated structure maps
  (`project-structure.json`), or credentials.
- Do not commit secrets; defaults in `application.properties` are development-only and must be
  overridable by environment variables.
- Keep `AGENTS.md`, `CLAUDE.md`, `ONBOARDING.md`, and `docs/` true to the code. When a change
  invalidates documentation, update it in the same PR.
