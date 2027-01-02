# next-issue

> **Agnostic workflow procedure.** This file is the single source of truth for the *steps* of this workflow and is followed by any agent (Claude Code via the `/`-command shim, or Codex/Cursor/Gemini reading `AGENTS.md`). Repo-wide **rules** — tests required before a PR, commit discipline, branch protection / never `--admin`, no empty commits, iOS/Android parity, no real book titles — live in [`AGENTS.md`](../../../AGENTS.md) and [`docs/agents/`](../) and are referenced here, not copied.

## Overview

Find the lowest-numbered open GitHub issue — optionally restricted to a given label — with no blocking dependencies, implement it completely in a single PR, and merge it. The issue is done only when it is closed by a merged PR. No partial work, no follow-ups.

## Label argument

This workflow takes an **optional label** argument — the GitHub label whose open issues it picks from:

```
/next-issue <label>          # work the next open issue labeled <label>
/next-issue multi-platform   # reproduces the original next-multi-platform behaviour
/next-issue                  # no label filter — pick the next open issue regardless of label
```

When no argument is given, there is **no label filter**: every open issue is a candidate regardless of its labels. When a label is given, only issues carrying that label are candidates. Passing `multi-platform` reproduces the original `next-multi-platform` behaviour. Below, `<label>` means the supplied label; omit the `--label` filter entirely when none was given.

## Step 1 — Find the Next Available Issue

First, list all open issues that are not `in-progress`. Include the `--label "<label>"` filter only when a label argument was supplied; omit it entirely otherwise:

```bash
# With a label argument:
gh issue list --label "<label>" --state open \
  --json number,title,body,labels \
  --limit 100 | jq 'sort_by(.number) | .[] | select(.labels | map(.name) | index("in-progress") | not)'

# With no label argument — any open issue:
gh issue list --state open \
  --json number,title,body,labels \
  --limit 100 | jq 'sort_by(.number) | .[] | select(.labels | map(.name) | index("in-progress") | not)'
```

Then query the GitHub GraphQL API for the `blockedBy` and `blocking` relationships for each candidate. These fields are the authoritative source — they reflect what the GitHub UI shows under "Relationships → Blocked by". Run a single batched query:

```bash
gh api graphql -f query='
{
  repository(owner: "OWNER", name: "REPO") {
    i1: issue(number: N1) {
      number title
      blockedBy(first: 10) { nodes { number title state } }
      blocking(first: 10) { nodes { number title state } }
    }
    i2: issue(number: N2) { ... }
  }
}' | jq '.data.repository | to_entries[] | {
  number: .value.number,
  blockedBy: [.value.blockedBy.nodes[] | select(.state == "OPEN") | .number],
  blocking: [.value.blocking.nodes[] | select(.state == "OPEN") | .number]
}'
```

Also scan each candidate's body and comments for `Blocked by #N`, `Depends on #N`, or `/blocked-by #N` as a secondary check — run `gh issue view N --json state` for each referenced issue number and treat any open one as a blocker.

An issue is **available** when all six hold:
1. State is open.
2. Has the `<label>` label — skip this condition entirely when no label argument was given.
3. Does **not** have the `in-progress` label.
4. Does **not** have the `blocked` label.
5. Does **not** carry a non-actionable triage label — `wontfix`, `needs-info`, or `needs-triage` (see [`docs/agents/triage-labels.md`](../triage-labels.md)). This matters most in the no-label mode, where every open issue is otherwise a candidate: never claim an issue that was explicitly declined or is still awaiting triage.
6. Has no open blockers — neither in `blockedBy` (GraphQL) nor in body/comment references.

**Rank candidates by unblocking power first.** Use the `blocking` field from GraphQL to count how many open issues each candidate blocks. Pick the candidate with the highest count. Break ties by lowest number. Read the full issue body and all comments of the selected issue before doing anything else.

**Claim immediately — no confirmation needed.** Once the highest-ranked unblocked candidate is identified, claim it and start implementation without pausing for user approval.

## Step 2 — Mark Issue In-Progress and Set Branch/Workspace Name

Immediately after selecting issue N, before writing any code:

1. Apply the `in-progress` label to signal to other agents that the issue is claimed:
   ```bash
   gh issue edit N --add-label "in-progress"
   ```

2. The current workspace branch must include the issue number. If the branch was named before the issue was selected (e.g. it is a generic name like `next-issue`), rename it now:
   ```bash
   git branch -m <current-name> <current-name>-N
   ```
   If you are starting fresh on `main`, create the branch with the issue number already in it:
   ```bash
   git checkout -b pkmetski/next-issue-N
   ```
   All subsequent commits and the final PR use this renamed branch.

## Step 2b — Add Per-Item Checkboxes to Epics

When the selected issue is an **epic** — it lists 5+ distinct behaviours, each with its own acceptance criteria — **do not start implementing yet**. First add a task checklist to the issue body — one checkbox per behaviour. Edit the issue body to append a `## Tasks` section:

```bash
# Read current body, append a Tasks section with one checkbox per item, then update
gh issue edit <epic_number> --repo pkmetski/riffle --body "$(cat <<'EOF'
<existing body>

## Tasks
- [ ] <one behaviour> — <the acceptance fields the epic calls for>
- [ ] <next behaviour> — ...
EOF
)"
```

Rules:
- Each checkbox must carry the acceptance fields the epic calls for (for parity epics: *Android evidence*, *iOS entry point*, *Acceptance*).
- Check a box (change `- [ ]` to `- [x]`) when the corresponding PR lands; do not close the epic until all boxes are checked.
- The PR that lands a subset must say `Part of #epic_N` (not `Closes #epic_N`); the `checkParityClosingGate` CI task enforces this for parity epics.
- Once all boxes are checked, a final PR may say `Closes #epic_N`.
- If the issue already has a `## Tasks` checklist (from a previous agent), check item states and only add missing items.

## Step 3 — Implement Completely

> **NON-NEGOTIABLE COMPLETENESS RULE**
>
> The issue **MUST** be implemented in its **entirety** — 100% of the described scope — in a **single PR**. A partial implementation is NOT acceptable under any circumstances. Do not open a PR that defers any part of the issue to a follow-up. Do not split the work across multiple PRs. If the issue lists five changes, all five must be present. If it describes behaviour on multiple platforms, every platform must exhibit that behaviour. There are no exceptions.

Follow the [`work-on`](work-on.md) workflow to drive implementation. The task is **not done** until every change described in the issue body is implemented — none deferred, none omitted.

The repo-wide engineering rules this implementation must satisfy — logic shared in `commonMain` wherever possible, **iOS/Android parity**, no private platform copy of a shared derivation, `testTag` constants for every interactive control, and test coverage — are mandated by [`AGENTS.md`](../../../AGENTS.md); that file is their source of truth and they are not restated here. The parity and code-duplication subset is additionally **audited by the [`finalize`](finalize.md) workflow (Phase 3)** before the PR opens, so do not duplicate that audit here.

## Step 4 — Finalize and Merge

**YOU MUST RUN THE [`finalize`](finalize.md) WORKFLOW. THIS IS NOT OPTIONAL. DO NOT SKIP IT. DO NOT OPEN A PR MANUALLY INSTEAD.**

Follow the [`finalize`](finalize.md) workflow now. Do not stop after the PR is created — it must run to full completion. Stay until every condition below is confirmed:
- All CI checks are green.
- The PR is merged.
- The source issue is closed (confirmed via `gh issue view N --json state`).

If `finalize` fails or stalls, diagnose and fix the root cause, then re-run it. **Never declare the task done before these three conditions are met.**

## Rules

**Never implement partially. Ever.** The full scope of the issue — every described change, every platform it names, all tests — must be present in a single PR before it is opened. If the implementation feels too large, re-read the issue. A PR that ships a subset of the required changes will be sent back. There is no "phase 1 / phase 2" and no follow-up ticket for the parts that were left out.

**Never open a PR without tests.** Every code path the issue touches must be covered by automated tests before the PR is opened. The `finalize` parity audit (Phase 3) additionally requires the iOS and Android test counterparts to exist where the change spans both platforms.

**Never stop after opening the PR.** The task is complete only when the issue is closed by the merged PR. Running the `finalize` workflow is mandatory — it is not optional, not skippable, and not replaceable with a manual `gh pr create`.

**Operate fully autonomously.** Do not pause for approval on implementation choices. Make the call and move on.

**Never suggest "blocked" as a reason to stop.** If something is missing on a platform, build it. If an interface exists but does nothing, implement it. See AGENTS.md: "Build it, never declare blocked."

## Common Mistakes

| Mistake | Fix |
|---------|-----|
| Opening PR with part of the scope deferred | Implement the entire issue before opening the PR |
| Running only `./gradlew test` | Also run `jvmTest riffleChecks` and both compile targets |
| Skipping `finalize`'s parity audit | `finalize` Phase 3 is where parity and test-counterpart gaps are caught — never bypass it |
| Stopping after CI goes green without confirming merge | Stay until `gh issue view N --json state` returns `CLOSED` |
| Skipping `make harness-test` because "it's just unit logic" | Run it; harness catches integration gaps invisible to unit tests |
