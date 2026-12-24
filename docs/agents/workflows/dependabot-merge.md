# Dependabot Sweep

> **Agnostic workflow procedure.** This file is the single source of truth for the *steps* of this workflow and is followed by any agent (Claude Code via the `/`-command shim, or Codex/Cursor/Gemini reading `AGENTS.md`). Repo-wide **rules** — tests required before a PR, commit discipline, branch protection / never `--admin`, no empty commits, iOS/Android parity, no real book titles — live in [`AGENTS.md`](../../../AGENTS.md) and [`docs/agents/`](../) and are referenced here, not copied.

Process every open Dependabot PR in order: green ones merge immediately, red ones get fixed first.

## 1. Fetch the PR list

```bash
gh pr list --author "app/dependabot" --state open --json number,title,statusCheckRollup,mergeStateStatus \
  --jq 'sort_by(.number) | .[] | [.number, .mergeStateStatus, (.statusCheckRollup // [] | map(.conclusion) | unique | join(",")), .title] | @tsv'
```

Classify each PR:
- **Green** — `mergeStateStatus` is `CLEAN` and every check conclusion is `SUCCESS` (none `FAILURE`/`PENDING`/`IN_PROGRESS`).
- **Red** — any check is `FAILURE`, or the PR has a build/lint error.
- **Pending** — checks still running; come back after green/red PRs are handled.

## 2. Merge green PRs (in number order)

For each green PR:

1. Confirm checks: `gh pr checks <n>` — all must pass. Don't merge on a stale view.
2. Squash-merge: `gh pr merge <n> --squash --delete-branch`.
3. Note the merge in the running log.

> **Never bypass branch protection — do not pass `--admin` (or any force/override flag) to `gh pr merge`, ever** (see [`docs/agents/branch-protection.md`](../branch-protection.md)). If branch protection requires a review that Dependabot can't satisfy, the PR is **not** yours to force past: get the checks green, then leave it for the user to approve/merge and note it in the running log as awaiting required review. A required check that starved/cancelled or failed must be made to *actually pass* (see §3a) — it is never waited out and never forced.

## 3. Fix red PRs (in number order)

For each red PR:

### 3a. Understand what broke

```bash
gh pr checkout <n>
gh pr checks <n>          # identify which jobs failed
gh run view --job <id> --log-failed   # read the failure output
```

**Classify the failure before doing anything else:**

- **Real regression** — directly traceable to the dependency bump (compile error from a renamed API, test asserting removed behaviour, new lint violation from the updated library). Fix the cause.
- **Flaky or pre-existing failure** — unrelated to the bump (race condition, timing-sensitive assertion, non-deterministic ordering, emulator glitch, or a test already failing on main). Indicators: the same test passed on an earlier run, the failure stack points to code unrelated to the bumped dependency, or the failure appears in recent main runs.
- **Infrastructure / runner-starvation failure** — a required iOS (macOS) job ends with `The job was not acquired by Runner of type hosted even after multiple attempts` (0 steps executed, `conclusion: cancelled`, ~15–20 min, empty `runner_name`). Confirm with `gh api repos/pkmetski/riffle/actions/jobs/<id> --jq '{c:.conclusion,runner:.runner_name,steps:([.steps[]]|length)}'`.

**None of these are exempt. Fix every one — there is no "flag it and wait", and no "retrigger until it passes".**

- "It was already failing on main" is not a reason to leave a flaky/pre-existing failure. Diagnose root cause, commit a fix on this branch, push.
- **Runner starvation is NOT external bad luck you wait out — it has a fixable root cause and you fix it.** The `macos-15` hosted pool fails to allocate a runner because the iOS pipeline is already holding too many macOS runners for too long. The dominant cause is throughput: iOS jobs hold macOS runners for hours — chiefly the 2h+ `:shared:iosSimulatorArm64Test` inside the `unit-test` job (its test binary links every transitive dep), which monopolises a runner and inflates concurrent macOS-runner usage so the next jobs can't acquire one. **Fix it by making the iOS jobs free their runners sooner** (speed up / cache / split the long-pole K/N test and any other job that holds a runner far longer than it needs to). **Never "fix" starvation by cutting concurrency or serialising jobs (`needs:`/`concurrency:` edits)** — that makes the already-slow jobs slower, does not cure "not acquired", and has been explicitly rejected on this repo. **Retriggering the branch over and over hoping to "win the runner lottery" is a disguised rerun and is not acceptable** — it is the thing this skill forbids, dressed up as a rebase.

Common failure modes for dependency bumps:
- **Compilation error** — API removed or renamed; update call sites.
- **Test failure** — test relied on old library behaviour; update the test or the production code.
- **Lint error** — new version introduced a lint violation; fix the offending line.
- **Merge conflict** — another Dependabot PR (already merged) touched the same file; rebase.
- **Flaky test** — race condition or timing dependency unrelated to the bump; fix the root cause (missing `awaitIdle`/`eventually`, shared mutable state, etc.).

### 3b. Fix locally

- Use `systematic-debugging` / `diagnose` skill for non-obvious failures.
- Fix the **cause**, not the symptom. Never disable or skip a failing check.
- Run relevant local checks before pushing:
  - `./gradlew test jvmTest` (JVM suites)
  - `./gradlew lint`
  - Harness tests only if the bump touches UI/layout code (`make harness-test`).
- Commit the fix (new commit on top of the Dependabot branch).

### 3c. Push and wait for CI

```bash
git push
gh pr checks <n> --watch
```

**Never rerun a failing check without a preceding fix commit.** The only way to get a new CI run is to push a real fix commit. Do not call `gh run rerun` or any equivalent, and do not push an empty commit (`git commit --allow-empty`) as a substitute for a fix — if you catch yourself about to rerun or push an empty commit without having fixed the root cause, stop and go back to 3a.

**A content-free rebase/amend/force-push whose only purpose is to re-roll the dice is also a rerun.** Rebasing a dependency PR onto an advanced main is fine when it genuinely needs it (conflicts, or to pick up a fix you landed); amending or force-pushing an unchanged tree just to retrigger CI — e.g. hoping a starved macOS job acquires a runner this time — is the disguised rerun forbidden above. If a required check is red, land the *fix* for why it is red (for starvation, the throughput fix in §3a), don't reshuffle the branch until the external pool cooperates.

If CI goes green → squash-merge (step 2). If CI fails again → back to 3a, re-classify, fix, commit, and push.

## 4. Handle pending PRs

After all green and red PRs are resolved, revisit any that were still pending:

```bash
gh pr list --author "app/dependabot" --state open --json number,title,statusCheckRollup
```

Repeat step 2 or 3 as appropriate.

## 5. Final report

End with a table:

| PR | Title | Outcome |
|----|-------|---------|
| #n | bump … | squash-merged |
| #n | bump … | fixed + squash-merged |
| #n | bump … | still pending (reason) |

Note any PRs that could not be merged (required review, admin gate, irresolvable conflict) and why.
