---
name: dependabot-merge
description: Process all open Dependabot PRs — squash-merge every green one, fix every red one then merge. Use when the user says "dependabot-merge", "merge dependabot PRs", "process dependabot", or asks to handle/fix open Dependabot pull requests.
---

# Dependabot Sweep

**The procedure for this workflow lives in [`docs/agents/workflows/dependabot-merge.md`](../../../docs/agents/workflows/dependabot-merge.md) — follow that file exactly.** It is the agent-agnostic single source of truth for the steps; the repo-wide rules it relies on live in `AGENTS.md`. This shim only carries the trigger metadata so Claude Code invocation (`/dependabot-merge`) is unchanged.
