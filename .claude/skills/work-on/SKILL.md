---
name: work-on
description: Pick up an issue or task, implement it, verify it (visually on an AVD for UI changes, or via tests for non-UI changes), fix any regressions found in verification, then hand off to /finalize when the work is confidently done. Use when the user says "work on #N", "pick up this task", "do this issue", or hands you a ticket/description to implement end-to-end.
---

# Work-on

**The procedure for this workflow lives in [`docs/agents/workflows/work-on.md`](../../../docs/agents/workflows/work-on.md) — follow that file exactly.** It is the agent-agnostic single source of truth for the steps; the repo-wide rules it relies on live in `AGENTS.md`. This shim only carries the trigger metadata so Claude Code invocation (`/work-on`) is unchanged.
