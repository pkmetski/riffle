# 0067. In-app update download (and its progress UI) is Android-only

## Status

Accepted

## Context

Riffle distributes through GitHub Releases. On Android the app can download the
released APK and hand it to the system package installer, so an in-app
"update available → download → install" flow exists end-to-end
(`AppUpdateRepositoryImpl`, `StartupUpdateViewModel`, the nav-drawer update row,
and the Settings "App version" row).

iOS cannot sideload an APK or self-install a build; distribution is via the App
Store. `IosAppUpdateRepositoryImpl` is therefore a deliberate no-op, and there is
no iOS surface that downloads or installs an update.

This ADR records why the "update download progress" work
(`docs/superpowers/specs/2026-12-30-update-download-progress-design.md`) ships on
Android only, so the iOS/Android parity gate has a documented justification
rather than an iOS stub.

## Decision

- The in-app update download path and all of its progress UI (the nav-drawer
  update row badge and the bottom-sheet ring) are **Android-only** by OS
  constraint. No equivalent iOS surface is created.
- The shared Settings "App version" row lives in `commonMain`
  (`feature:settings-ui`). Its `Downloading` branch renders the same
  `DownloadProgressIndicator` on both platforms' code paths and is exercised on
  iOS via `:feature:settings-ui:iosSimulatorArm64Test`
  (`AppVersionSectionTest`). iOS simply never reaches the `Downloading` state at
  runtime because `IosAppUpdateRepositoryImpl` never downloads.
- The drawer-badge decision (`updateDownloadBadgePercent`) lives in
  `feature:shell-ui` `commonMain` and is tested in `commonTest`
  (`UpdateDownloadBadgeTest`), so the shared derivation runs on the iOS code path
  even though the Android `UpdateDrawerRow` that consumes it is `app/`-only.

## Consequences

- The parity requirement is satisfied by this ADR plus shared-code coverage, not
  by an iOS progress widget over a no-op download.
- If iOS ever gains a non-App-Store distribution channel, revisit this ADR and
  implement `IosAppUpdateRepositoryImpl` plus an iOS progress surface.
