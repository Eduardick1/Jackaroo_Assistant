# Jackaroo screen catch

Android overlay that counts **remaining** copies of each **rank** during a WePlay Jackaroo **match**. Words in bold are defined in `GLOSSARY.md`. Use those words. Do not invent a second name for the same thing.

This file is the source of truth for Codex, Claude, Gemini, and OpenCode. Area briefs say what to build. They do not override the glossary.

## How work is split

Do not create Orca worktrees. The build runs as `.grok/workflows/jackaroo-build.rhai` (`/workflow jackaroo-build`). The map of phases and skills is `docs/pipeline.md`. One area is one set of owned files. A second agent reviews that area before it is treated as done. Shared types live only in `model/TrackerContracts.kt`.

| Area | Brief | Owns |
| --- | --- | --- |
| Contracts | `docs/agents/contracts.md` | `model/TrackerContracts.kt`, Gradle skeleton |
| Deck | `docs/agents/deck-tracker.md` | `domain/DeckTrackerImpl.kt` and its unit test |
| Overlay | `docs/agents/overlay-ui.md` | `ui/OverlayService.kt`, `MainActivity` |
| Vision | `docs/agents/screen-analyzer.md` | `vision/ScreenAnalyzerImpl.kt` |

Integration wires those three through one service locator after the three briefs agree. Manifest permissions for the overlay and media projection are part of integration, listed in the area briefs that need them.

## Build

- Kotlin, minSdk 26, targetSdk 34, Gradle Kotlin DSL, ViewBinding.
- `./gradlew testDebugUnitTest` for the deck.
- `./gradlew assembleDebug` for the app.
- Commit only when the task you were given tells you to commit.

## Closed

1. One **deck** has four copies of each **rank**. See `docs/adr/0001-one-deck-of-104.md`. Keep `copiesPerRank` at 4. The queen's **short label** is 12. Corner Q is that same **rank**.
2. A burned card is shown as the **center card**. An empty discard pile sends no card.
3. `setRound` names the **round** of the **hand** already on the table. Recognizing that **dealt hand** does not advance the **round**.
4. R1 and R2 are 4 cards. R3 is 5.
5. An initial **hand** of five establishes R3. After observation starts, a new **round** requires a confirmed empty **hand** followed by a new **dealt hand**. The next **dealt hand** after R3 starts a **new cycle** with four copies of each **rank** at R1. Changes in an active **hand** keep the same **round**. See `docs/adr/0004-restart-deck-after-five.md`.
6. Vision reads the corner **short label** with ML Kit. A trained detector waits until a phone test fails. See `docs/adr/0003-read-the-corner.md`.
7. A **whole-hand discard** counts all copies once only after the button disappears, the **hand** is confirmed empty and its resulting **center card** is physically associated with that **hand**. A button alone never reduces **remaining**. Unknown evidence keeps ordinary **center card** counting. A single-card discard stays on the ordinary **play** path. See `docs/adr/0005-confirm-whole-hand-discard.md`.
8. Optional auto-click uses a manually enabled Android accessibility service and a widget setting that starts off. Tap only a fresh, verified "Сбросить все" button in foreground WePlay during user-started capture, once per appearance. A tap never changes **remaining**. See `docs/adr/0006-optional-discard-autoclick.md`.
9. A verified **Ten discard banner** confirms one Ten **play** even if its face is covered. Associate it with the corresponding ordinary Ten observation so the **seen copy** counts once. Other discard text is not that banner. See `docs/adr/0007-ten-discard-banner.md`.

## Open, do not guess

None.

## Guardrails

- A confirmed new **center card** or a confirmed **whole-hand discard** automatically reduces **remaining**. Count each copy once. Exclude every physically associated copy already counted as a **center card** from the **whole-hand discard** remainder. Never suppress a later **play** merely because its **rank** occurred in that **hand**.
- Use the number of visible cards for **deal** detection. Show one green dot per **rank** in the current **hand**. Holding a card never reduces **remaining** or suppresses a **play**.
- The same **dealt hand** must not advance the **round** twice. A larger reading after shrinkage cannot establish a **deal** without a confirmed empty **hand**.
- Manual plus and minus on a cell go through `adjustCard`. They do not invent a new state path.
- `setRound` changes the **round** and marks the table **synced**. It does not restore cards.
- Capture uses MediaProjection the user starts. Do not hook the game process, hide the overlay, or evade an anti-cheat check.
- `GLOSSARY.md` stays free of class names, Gradle, and frame timing. Those belong here and in the area briefs.
