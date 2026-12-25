# Optional discard auto-click

Status: accepted by user request on 2026-12-22.

The overlay may tap the verified "Сбросить все" button using Android `AccessibilityService.dispatchGesture`. The user manually enables the service, and separately enables the widget's persistent auto-click setting (initially off). A setup link opens Android settings. Do not modify secure settings or use root, process hooks, overlay hiding or anti-cheat evasion.

Vision must see a stable complete physical **hand** and verified button twice in the current capture and zones. Two to five cards require the existing eligible **whole-hand discard** candidate and ambiguity checks. One card requires equivalent stable evidence and stays on ordinary **play** accounting. Unknown readings, animation, gaps, reset, calibration, changed zones and interrupted capture invalidate readiness.

Deliver the latest verified button center synchronously on the main thread, with a source age at most one second. Immediately before dispatch, check the current screen size, unlocked interactive screen, active capture, widget setting and accessibility service readiness, current foreground WePlay package `com.wejoy.weplay.ru`, and absence of an intercepting overlay/menu/calibration box. A package event filter alone does not establish current foreground.

Consume the appearance before attempting input. Never retry a failed, cancelled or timed-out tap while that button remains visible. Unknown evidence and stopping/restarting observation do not clear the consumed latch. Two reliable button-absent observations on the visible board establish a new appearance boundary.

Gesture dispatch and callbacks never establish a **seen copy** or change **remaining**. Count only actual observed **plays** or a confirmed **whole-hand discard** under [ADR0005](0005-confirm-whole-hand-discard.md). Saved frames and simulated transitions verify detection and trigger behavior; only a live phone sequence can establish in-match tap-to-result behavior.

Platform references: [gesture API](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService), [service declaration and manual enablement](https://developer.android.com/guide/topics/ui/accessibility/service).
