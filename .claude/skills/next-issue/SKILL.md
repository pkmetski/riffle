---
name: next-issue
description: Use when picking up the next available GitHub issue to implement end-to-end — lowest open issue with no blockers, implemented fully in a single PR and merged. Pass a label as the optional argument to restrict to that label (e.g. `/next-issue multi-platform`); with no argument, picks the next open issue regardless of label.
---

# next-issue

**The procedure for this workflow lives in [`docs/agents/workflows/next-issue.md`](../../../docs/agents/workflows/next-issue.md) — follow that file exactly.** It is the agent-agnostic single source of truth for the steps; the repo-wide rules it relies on live in `AGENTS.md`. This shim only carries the trigger metadata so Claude Code invocation (`/next-issue <label>`) is unchanged.
