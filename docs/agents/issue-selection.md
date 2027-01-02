# Issue selection

Shared reference for **how to find and rank the next available GitHub issue**. The workflows that pick up an issue — [`next-issue`](workflows/next-issue.md) and [`work-on`](workflows/work-on.md)'s "next available issue" path — both use this procedure so the discovery and blocker-detection logic lives in one place.

This doc owns the **mechanics** (listing, blocker detection, availability, ranking) only. Each workflow keeps its own **claim policy** — `next-issue` claims autonomously without confirmation; `work-on` confirms the pick with the user first.

## Inputs

- **label** (optional): restrict candidates to issues carrying this label. When absent, every open issue is a candidate regardless of its labels.

## Step 1 — List candidates

List all open issues that are not `in-progress`. Include the `--label "<label>"` filter only when a label was supplied; omit it entirely otherwise:

```bash
# With a label:
gh issue list --label "<label>" --state open \
  --json number,title,body,labels \
  --limit 100 | jq 'sort_by(.number) | .[] | select(.labels | map(.name) | index("in-progress") | not)'

# With no label — any open issue:
gh issue list --state open \
  --json number,title,body,labels \
  --limit 100 | jq 'sort_by(.number) | .[] | select(.labels | map(.name) | index("in-progress") | not)'
```

## Step 2 — Detect blockers

Query the GitHub GraphQL API for the `blockedBy` and `blocking` relationships for each candidate. These fields are the authoritative source — they reflect what the GitHub UI shows under "Relationships → Blocked by". Run a single batched query:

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

## Step 3 — Apply availability conditions

An issue is **available** when all of these hold:

1. State is open.
2. Has the supplied label — skip this condition entirely when no label was given.
3. Does **not** have the `in-progress` label.
4. Does **not** have the `blocked` label.
5. Does **not** carry a non-actionable triage label — `wontfix`, `needs-info`, or `needs-triage` (see [`triage-labels.md`](triage-labels.md)). This matters most with no label, where every open issue is otherwise a candidate: never claim an issue that was explicitly declined or is still awaiting triage.
6. Has no open blockers — neither in `blockedBy` (GraphQL) nor in body/comment references.

## Step 4 — Rank

**Rank candidates by unblocking power first.** Use the `blocking` field from GraphQL to count how many open issues each candidate blocks. Pick the candidate with the highest count. Break ties by lowest number. Read the full issue body and all comments of the selected issue before doing anything else.

The result is the single highest-ranked available issue. What happens next — claim immediately, or confirm with the user first — is the calling workflow's policy, not this doc's.
