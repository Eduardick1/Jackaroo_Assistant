# Deck tracker

## Owns

- Implement `domain/DeckTrackerImpl.kt` as `IDeckTracker` from `model/TrackerContracts.kt`.
- Own `DeckTrackerTest.kt` on the debug unit-test source set.
- Run `./gradlew testDebugUnitTest`.
- Commit only if the task says to commit.

## Does not own

- Do not own UI, vision, OCR, the manifest, or the Gradle skeleton.
- Do not edit `model/TrackerContracts.kt`, `GLOSSARY.md`, or `AGENTS.md`.
- Do not add a joker. Suit does not matter. Do not count **Ace marks**, the **Four mark**, or the **Queen mark** as a **Rank**.

## Copy pool

- `copiesPerRank` is 4. That is one **deck**, four of each **rank**, no jokers. See `docs/adr/0001-one-deck-of-104.md`.
- Keep that count in the one value `copiesPerRank`. Do not write 4 anywhere except the `copiesPerRank` default.
- `totalLeft` is the sum of Remaining across every Rank.
- Starting state: Round 1, Synced false, no Seen copy, every Rank at `copiesPerRank`.

## Counting

- `onHandObserved(handRanks, dealSize)` publishes a snapshot of the distinct **ranks** held. Only a supplied **deal** size of 4 or 5 affects the **round**. The number of distinct **ranks** says nothing about the size of the **hand**.
- `onCenterCardPlayed` subtracts one copy of the confirmed **center card**. The player who played it and any copies held are irrelevant. Vision confirms each new card, including a distinguishable **repeat play**.
- `onHandDiscarded(cards)` atomically subtracts the still-uncounted copies of one confirmed **whole-hand discard**. Preserve repeated ranks, clamp each affected rank and keep `totalLeft` equal to the sum of remaining. An empty list changes nothing. Preserve the round, synced status and dots. Vision owns confirmation, source ordering and exclusion of all physically associated center events already counted; do not infer them from `handRanks` or refund guessed events.
- `adjustCard` applies a manual delta. Clamp all paths to 0..`copiesPerRank`.
- `resetAll` restores the full **deck** at R1, clears **synced**, the held **ranks** and any pending **new cycle**. The analyzer clears observation history separately.

## Round machine

- Vision reports the confirmed initial **hand** and each later **deal** once. A later **deal** requires two reliable empty frames before a new full **hand**. Shrinking, regrowing or repeated rows and changes in OCR readings can update dots without advancing the **round**.
- A confirmed initial **hand** of 1–3 reports its size once to record that observation began during an active **hand**. Keep the **round**, **synced** status and counts. Naming that **round** manually applies to this **hand**, so the next established **deal** can advance normally.
- The first four starts at R1 with **synced** false. The second four establishes R2 and **synced** true. When already **synced**, a four advances R1 to R2. An unexpected four at R2 leaves the **round** unchanged.
- An established **deal** of five sets R3 and **synced** true. Five at the start of observation also establishes R3. Keep current **remaining** until the following **deal**.
- The next **dealt hand** after five restores every **rank** to `copiesPerRank` and keeps **synced** true. Four starts R1. If the next observed **deal** is itself five, restore first and then establish R3 again. See `docs/adr/0004-restart-deck-after-five.md`.
- `setRound(1..3)` names the **round** already on the table and sets **synced**. It preserves current counts and dots. Ignore other values. Recognizing the matching **dealt hand** keeps that **round**. Only an observed five arms a **new cycle**.

## Tests

- Check the full 4 → 4 → 5 → 4 **cycle** through confirmed empty hands, starting mid-match on R2 or R3, shrinking and regrowing hands, manual **round** changes and **reset**.
- A **hand** alone leaves the full pool untouched. A **center card** of a held **rank** decrements once even while the dot remains. A confirmed **repeat play** decrements again. Changes to dots never consume copies.
- Verify a **whole-hand discard** remainder with repeated ranks, multiple ranks, an empty remainder and clamp limits. The operation changes no round, synced status or dots and cannot restore copies. A single-card discard remains an ordinary **play**.
- Verify clamp limits, `totalLeft`, snapshot isolation and restoration of all copies on the **deal** after five.

## Open items this area must not close

- Do not keep a second cycle on the same pool. The **dealt hand** after a Hand of 5 restores the pool.
