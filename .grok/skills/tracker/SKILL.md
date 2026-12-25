---
name: tracker
description: >
  Count remaining Jackaroo ranks from a dealt hand and the center card.
  Use when editing DeckTrackerImpl, deck tests, setRound, resetAll, or the
  round machine. Read the deck brief before changing a count.
---

# Tracker

The counting rules have one home: `docs/agents/deck-tracker.md`. Read it, `GLOSSARY.md`, and `docs/adr/0004-restart-deck-after-five.md` before editing. Do not copy those rules into another file.

Own only `domain/DeckTrackerImpl.kt` and `DeckTrackerTest.kt`. Leave `model/TrackerContracts.kt` alone.

`copiesPerRank` is the only place the pool size lives. Tests call `./gradlew.bat testDebugUnitTest` from the repo root on Windows. Do not commit.
