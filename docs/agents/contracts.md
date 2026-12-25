# Contracts

## Owns
- Own `model/TrackerContracts.kt` and the Gradle skeleton.
- Put every shared type only in `model/TrackerContracts.kt`.

## Does not own
- Do not own `DeckTrackerImpl`, `OverlayService`, `ScreenAnalyzerImpl`, manifest service entries, or tests of deck rules.

## Skeleton
- Create a new Android project in Kotlin.
- Set minSdk to 26 and targetSdk to 34.
- Use Gradle Kotlin DSL and ViewBinding.
- Limit dependencies to kotlinx-coroutines-android, com.google.mlkit:text-recognition:16.0.1, and JUnit 4.
- Verify with `./gradlew assembleDebug`.
- Commit only if the task says to commit.

## Types
- Define these types in `model/TrackerContracts.kt`.
- Use the names in `GLOSSARY.md`. Do not rename them. **Reset** clears **Synced**. A **New cycle** keeps **Synced**. **Ace marks**, the **Four mark**, and the **Queen mark** are not extra **Rank** values.
- Define enum **Rank** with ACE, TWO, THREE, FOUR, FIVE, SIX, SEVEN, EIGHT, NINE, TEN, JACK, QUEEN, and KING.
- Give each **Rank** its **Short label**: A, 2, 3, 4, 5, 6, 7, 8, 9, 10, J, 12, K. Corner Q is the **rank** whose label is 12.
- Define DeckState with round (Int), remaining (Map of **Rank** to Int), totalLeft (Int), isSynced (Boolean), and `handRanks: Set<Rank>` for the current **hand**.
- Make remaining the **Remaining** count for each **Rank**.
- Make isSynced true when the **Round** is **Synced**.
- Define RoiBox with leftPct, topPct, rightPct, and bottomPct as Float, each a fraction of the screen.
- Define IDeckTracker with state as StateFlow of DeckState, `onHandObserved(handRanks: Set<Rank>, dealSize: Int? = null)`, onCenterCardPlayed(card: **Rank**), `onHandDiscarded(cards: List<Rank>)`, adjustCard(rank, delta: Int), resetAll(), and setRound(round: Int).
- Pass the size once for the confirmed initial **hand**, including a short hand of 1–3, or for a newly established **deal** after two reliable empty frames. An initial short size records an active **hand** without changing the **round**, **synced** status or counts. The current **hand** can contain several copies of one **rank**.
- Keep internal shared `Suit`, `CenterCard`, `RankReading`, `HandCardObservation` and `FrameReading` here. A center observation carries its source timestamp, pose, suit, normalized face bits, normalized corner bits and whether independent marks corroborate its rank. New corner bits default to zero, meaning unavailable; existing pose comparison stays unchanged.
- `HandCardObservation(rank: Rank?, suit: Suit?, cornerBits: Long = 0L)` represents one physical slot, including unreadable evidence and repeated ranks. `FrameReading` contains `hand: List<HandCardObservation>?`, `center: CenterCard?` and `discardAllVisible: Boolean?`. Unknown button evidence is null, not absence.
- Vision's new `readFrame` returns `FrameReading`. Keep the existing `frame` pair wrapper for current callers. Dots still use distinct ranks and deals still use physical slot counts.
- `FrameReading.tenDiscardVisible: Boolean? = false` reports verified **Ten discard banner** artwork: true present, false reliably absent, null ambiguous. The default keeps existing synthetic callers unchanged; production always supplies the actual detection. This is separate from physical center evidence and never invents a suit, pose or corner fingerprint.
- Define IScreenAnalyzer with start(projection: MediaProjection, width: Int, height: Int), stop(), updateRoi(handBox: RoiBox, centerBox: RoiBox), setCalibrating(active: Boolean) and clearObservations().
- `AutoClickTarget(x: Float, y: Float, capturedAtMs: Long, screenWidth: Int, screenHeight: Int)` carries the latest verified button center in full-screen pixels. `IScreenAnalyzer.setAutoClickListener(listener: ((AutoClickTarget) -> Unit)?)` delivers it synchronously on the main thread from the current capture/zones, at most once per confirmed appearance. It is never an accounting event. UI/service independently recheck input authorization and foreground before dispatch.
- Make setRound set the **Round** to 1, 2, or 3, mark the table **Synced**, and leave **Remaining** unchanged.
- Make resetAll a **Reset**.
- Make onCenterCardPlayed report one confirmed new **center card**. Vision filters repeated frames before this call.
- Make `onHandDiscarded` atomically subtract only the still-uncounted copies of one confirmed **whole-hand discard**, retaining repeated ranks and clamping each rank. Vision excludes every distinct physically associated center event already counted during the transition and sends the remainder once. An empty remainder changes nothing. Keep the round, synced status and dots unchanged.
- Make adjustCard the manual plus or minus for one **Rank**.

## Open items this area must not close
- Do not put `copiesPerRank` in the contract. The deck owns that value, and it is 4.
- R1 and R2 are 4 cards. R3 is 5. This file does not store those sizes.
- A burned card is a **Center card**. This file does not detect one.
