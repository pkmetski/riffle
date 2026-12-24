---
name: release
description: Cut a new Riffle release — create and push a vMAJOR.MINOR.PATCH[-SUFFIX] git tag, which triggers the release workflow to build the signed APK and publish a GitHub Release with generated notes. Use when the user wants to release, cut a release, publish a version, or ship a tag like "v2.5.1" or "v2.6.0-rc1".
---

# Release

**The procedure for this workflow lives in [`docs/agents/workflows/release.md`](../../../docs/agents/workflows/release.md) — follow that file exactly.** It is the agent-agnostic single source of truth for the steps; the repo-wide rules it relies on live in `AGENTS.md`. This shim only carries the trigger metadata so Claude Code invocation (`/release`) is unchanged.
