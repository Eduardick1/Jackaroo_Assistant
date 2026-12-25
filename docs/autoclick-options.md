# Auto-click design and platform references

Status: adopted by the user request on 2026-12-22; see [ADR0006](adr/0006-optional-discard-autoclick.md). The original whole-hand discard build did not include input. This document records the platform research for the chosen optional service. The widget setting starts off, and Android service enablement remains manual.

## Standalone phone option

The optional `AccessibilityService` sends one tap to the verified "Сбросить все" button. Android provides `dispatchGesture` from API 24 and requires `canPerformGestures` in the service metadata. Its return value and callback describe gesture dispatch, not whether WePlay completed a whole-hand discard. A dispatched gesture can cancel a user's gesture already in progress, so the widget has an explicit, separate opt-in. [Android gesture API](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService).

The user enables «Jackaroo — автоклик» manually in Android accessibility settings, then enables «Автоклик “Сбросить все”» in the widget menu. The persistent switch defaults to **off**. Setup links in the main app and widget open Android settings. Android controls the service lifecycle; starting screen capture is not accessibility authorization. [AccessibilityService lifecycle](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService), [Android service guide](https://developer.android.com/guide/topics/ui/accessibility/service).

The service declaration is protected by `BIND_ACCESSIBILITY_SERVICE`, with the accessibility service intent and XML metadata. The XML declares gesture and window-content capability; window content verifies the foreground package and intercepting windows. Subscribed events are limited to WePlay window state changes. No code writes secure settings. [Android service declaration and configuration](https://developer.android.com/guide/topics/ui/accessibility/service).

## Trigger and stop rules

The following are app requirements, not guarantees supplied by Android:

- Require both opt-ins, a running user-started MediaProjection capture, and a fresh foreground check for the verified installed WePlay package `com.wejoy.weplay.ru`. A package event filter alone is insufficient: the foreground app can change after the last event.
- Require two stable complete physical hand observations and two verified button observations from the current capture and current zones. Require a visible board and reject calibration, unreadable evidence, animation, queue gaps, stale frames and an interrupted capture.
- For two to five cards, require the counter's eligible whole-hand discard state for this exact prompt and capture. Reuse its ambiguity checks before any tap. For one card, separately confirm the stable, fully read hand and button without requiring that whole-hand discard state, which intentionally arms only for two to five cards. The single card still counts through the ordinary center card path. Button color, text or stability alone cannot authorize input; preserve the complete hand evidence before it disappears.
- Unknown hand or button evidence leaves the tap to the user. It cannot satisfy input readiness for either a single-card play or a whole-hand discard.
- Derive the tap point from the latest verified button bounds inside the existing hand crop. Recheck the foreground package, capture generation, calibration and observation age immediately before dispatch. Cancel queued input on an app switch, changed zones, reset, stop or service interruption.
- Send at most one tap for one stable appearance of the button. Mark that appearance attempted before dispatch. Wait for reliable button disappearance and the actual result before permitting another appearance to arm; failure, cancellation or a timeout must not cause repeated taps. Expose the stopped state and let the user act manually.
- Keep accounting independent. A tap attempt or callback never reduces remaining. Count only the observed center card or the confirmed whole-hand discard under [ADR0005](adr/0005-confirm-whole-hand-discard.md). A single-card discard keeps the ordinary play path.

The current Latin ML Kit recognizer is suitable for card short labels. ML Kit v2 lists Latin, Chinese, Devanagari, Japanese and Korean scripts; Cyrillic is not a listed recognition script. Therefore Russian prompt text must not become an assumed reliable Latin OCR signal. Reuse the bounded visual button detector and validate its current artwork, geometry and negative examples. [ML Kit supported scripts](https://developers.google.com/ml-kit/vision/text-recognition/v2).

## Verification limits

JVM tests verify one attempt per appearance, complete/unknown evidence, freshness, changed zones, invalidation and disabling. Isolated phone replay uses actual saved hand/button readings and explicitly simulated timing; UI checks render the real menu offscreen and inspect service metadata. These checks do not enable the service or send gestures. Live service binding, current accessibility window availability, gesture delivery through WePlay and a real tap-to-result sequence still require manual service authorization and a live match. See [the final review](reviews/autoclick.md) for run evidence.

An ADB-driven computer experiment could help in the lab, but it would require a connected authorized computer and would not deliver standalone phone behavior. It is not selected by this proposal. Root access, game-process hooks and anti-cheat evasion are outside the design.
