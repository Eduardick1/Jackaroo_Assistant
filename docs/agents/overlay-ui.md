# Overlay

## Owns

`ui/OverlayService.kt`, `MainActivity`, and the optional `DiscardClickService`. `OverlayService` is a foreground `Service` and adds its window with `WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY`. Layout resources and accessibility service metadata are part of this area. Commit only when the task says to commit.

## Does not own

`domain/DeckTrackerImpl.kt`, `vision/ScreenAnalyzerImpl.kt`, OCR, the **round** machine, and `copiesPerRank`. Call `IDeckTracker` and `IScreenAnalyzer` only. Do not construct those implementations. Shared types stay in `model/TrackerContracts.kt`.

## Entry

`MainActivity` requests the overlay permission and a MediaProjection grant. It shows Старт and Стоп plus access to the Android accessibility settings for optional auto-click setup.

Старт starts that MediaProjection and starts `OverlayService`. Стоп stops the analyzer and stops the service.

Creating a new widget and destroying it each perform a **reset**: clear analyzer observations with `clearObservations` and call `tracker.resetAll`. Clear after stopping capture on destruction, and before rendering the panel on creation. A new start has four copies of each **rank**, R1, no hand dots and **synced** cleared. Collapsing, opening settings, calibration and another start command in the same live service preserve **remaining** and the **round**. Keep saved zones, opacity and auto-click preference.

Declare on `OverlayService` only what this component needs. `SYSTEM_ALERT_WINDOW` is the user permission. The service needs `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, and `foregroundServiceType` `mediaProjection`. Do not add unrelated permissions.

Capture only through the MediaProjection the user starts. Do not hook the game process or evade an anti-cheat check. If the platform requires a notification to keep the service in the foreground, show one with no **remaining** and no controls, and do not add a permission for it.

## Panel

One panel. Expanded height is at most 60 dp. The background is translucent dark.

Drag the panel by the left edge. That edge shows a grip icon. A drag must not consume a short tap or a long tap on the **round** badge.

The panel collapses to an icon and expands back to the panel.

## Round badge

Place the **round** badge on the left of the panel.

Show R1, R2, or R3 from `DeckState.round`.

When `DeckState.isSynced` is false, show a question mark with that **round** (`R1?`, `R2?`, or `R3?`). Hide the question mark when **synced**.

A short tap cycles 1 to 2 to 3 to 1 by calling `tracker.setRound` with the next **round**. That is how the player fixes a start in the middle of a **match**. Do not restore cards on that tap.

A long tap is a **reset**: call `tracker.resetAll` and vibrate once. Do not add a permission for the vibration. Do not also call `setRound` on that tap.

The overlay does not start a **new cycle**. A short tap is only `setRound`. A long tap is only a **reset**.

A gear on the panel opens a menu. The gear is not a **rank** cell. The menu has four icons: zones, auto (the same corner mark plus a white A), opacity, and a power mark for stop. Stop asks «Остановить?» and leaves the widget up until the player taps Да. Opacity changes the alpha of the whole panel, from 0.25 to 1, and that value is kept in the same preferences as the boxes. Auto places both boxes on the portrait anchors and shows them so a bad snap can be dragged. A tap outside the menu closes it and does not reach the table. A tap within 24 dp of an icon still presses that icon. A tap on the panel only closes the menu.

## Rank cells

One row of 13 cells, one per **rank**, in enum order. Each cell shows a panel label and its **remaining**. Ten shows 0. The queen shows D. The label line is bold and larger. The count line is regular. **Ace marks** and the **Four mark** are not extra labels on the cell.

Draw one small green dot centered above the panel label when the **rank** belongs to `DeckState.handRanks`. Several copies share that dot. Remove it when the last copy leaves the **hand**. Keep the label and count in place.

A tap calls `adjustCard(rank, -1)`. A long tap calls `adjustCard(rank, +1)`. Do not change **remaining** by any other path.

**Remaining** 0 draws the cell at alpha 0.3. **Remaining** below 3 colors only the count text. The cell background stays clear.

The row reads `IDeckTracker.state`. Do not keep a second copy of **remaining** in the view.

## Optional auto-click

The widget menu includes a persistent «Автоклик “Сбросить все”» switch, initially off, and service status/setup access. Turning it off takes effect immediately. Android accessibility authorization is enabled manually by the user; never write secure settings to enable it.

`DiscardClickService` is protected with `BIND_ACCESSIBILITY_SERVICE` and declares gesture and window-content capabilities in its XML metadata. Inspect the current foreground window only to verify `com.wejoy.weplay.ru` immediately before a tap. Reject screen lock, screen off, system dialogs, another foreground package, stale coordinates or a changed display. Never hide the overlay or tap through its menu, calibration boxes or panel.

Only a current, fresh `AutoClickTarget` from active user-started capture may request a tap. Vision confirms the physical hand and button, and consumes each appearance before input. Queue no retries. Reject unavailable or interrupted service. A gesture result never changes **remaining**; existing observed **play** and **whole-hand discard** confirmation remains authoritative. See [ADR0006](../adr/0006-optional-discard-autoclick.md).

## Calibration

Draw two draggable rectangles on screen: the **hand** region and the **center card** region. Keep calibration inside `OverlayService`.

The first launch after the anchor change snaps both boxes to the portrait WePlay fractions measured from the table screenshots: the hand row above the chat, and the discard pile in the middle of the board. Dragging a box saves that correction and is not overwritten on the next start. The auto icon snaps back to those anchors.

Persist both as `RoiBox` fractions in `SharedPreferences`. Store fractions, not pixels. Do not store **remaining** or the **round** there. The widget alpha may be stored beside them.

The hand anchor is 0.04, 0.70 to 0.96, 0.85. Version 2 widens the saved hand once, keeping the height, center and opacity. Later drags stick. Call `IScreenAnalyzer.updateRoi(handBox, centerBox)` when the boxes change and before capture. Pause observation with `setCalibrating` while the boxes are visible. A long tap also clears analyzer history with `clearObservations`.

## Open items this area must not close

Do not pick `copiesPerRank`. Do not change the **round** machine. Do not parse card text. The cell shows whatever **remaining** the tracker emits.
