---
name: finalize
description: Finalize the current branch — rebase on main, address review feedback, then open a PR. Use when the user says "finalize", "wrap this up", or asks to get a branch ready to merge.
---

# Finalize

**The procedure for this workflow lives in [`docs/agents/workflows/finalize.md`](../../../docs/agents/workflows/finalize.md) — follow that file exactly.** It is the agent-agnostic single source of truth for the steps; the repo-wide rules it relies on live in `AGENTS.md`. This shim only carries the trigger metadata so Claude Code invocation (`/finalize`) is unchanged.
