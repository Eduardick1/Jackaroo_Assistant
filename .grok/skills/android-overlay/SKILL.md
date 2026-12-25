---
name: android-overlay
description: >
  Build the WePlay Jackaroo Android overlay: Kotlin, MediaProjection, a
  foreground overlay service, and ML Kit on two screen crops. Use when
  creating or editing the Android app, Gradle files, OverlayService, or
  ScreenAnalyzerImpl.
---

# Android overlay

Read `AGENTS.md` and the area brief you were given. That brief owns the behavior. This skill owns the project shape so agents do not invent a second one.

- One module, `:app`. Package `com.jackaroo.screencatch`.
- Kotlin, minSdk 26, targetSdk 34, Gradle Kotlin DSL, ViewBinding.
- Dependencies allowed by `docs/agents/contracts.md` only. ML Kit text recognition stays the reader inside the app.
- `MainActivity` labels are `Старт` and `Стоп`.
- Overlay window type is `TYPE_APPLICATION_OVERLAY`. The service foreground type is `mediaProjection`.
- Permissions: `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`. The optional user-requested `DiscardClickService` is protected by `BIND_ACCESSIBILITY_SERVICE`; gesture/window capabilities are declared in its metadata as specified in `docs/agents/overlay-ui.md`. No unrelated permissions.
- Capture is the MediaProjection the user starts. Do not hook the game process.
- Windows shell is PowerShell 5.1. Chain with `;`. The Gradle wrapper command is `.\gradlew.bat`.
- Write only the files your brief assigns. No worktree. Do not commit.

Check with `.\gradlew.bat testDebugUnitTest` and `.\gradlew.bat assembleDebug`.
