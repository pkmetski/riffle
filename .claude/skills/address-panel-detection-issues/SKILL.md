---
name: address-panel-detection-issues
description: Use when asked to work on GitHub issues labeled "panel-view-issue" — reads each issue's source reference (book/source/page), privately fetches the original comic page, reproduces the detection failure on the device's luma pipeline, commits a geometry-faithful SYNTHETIC regression fixture, fixes PanelDetector/BalloonDetector, and closes the issue once verified.
---

# Address Panel Detection Issues

**The procedure for this workflow lives in [`docs/agents/workflows/address-panel-detection-issues.md`](../../../docs/agents/workflows/address-panel-detection-issues.md) — follow that file exactly.** It is the agent-agnostic single source of truth for the steps; the repo-wide rules it relies on live in `AGENTS.md`. This shim only carries the trigger metadata so Claude Code invocation (`/address-panel-detection-issues`) is unchanged.
