---
name: on-device-rank
description: >
  Train a tiny on-device rank classifier for Android, used only after ML Kit
  fails a phone test. Use when preparing model-lab, a corner-crop dataset, or
  an int8 TensorFlow Lite rank model. Do not put the model in the app until
  that test fails.
---

# On-device rank

`docs/adr/0003-read-the-corner.md` stays in force. The app reads the corner short label with ML Kit. This skill prepares the fallback and does not wire it into `vision/`.

The fallback is a classifier on one corner crop, not a detector on the whole frame. A hand can hold two cards of the same rank. The analyzer already groups cards by X. Each crop is one rank.

- Input 48×48 RGB. 13 classes, the ranks in enum order. No suit. No extra class for ace marks, the four mark, or the queen mark. Those faces are training pictures of Ace, Four, and Queen.
- Export int8 TensorFlow Lite. Keep the file under 1 MB. Inference is CPU, one thread, so a mid-range phone can run a crop in a few milliseconds beside the 500 ms frame gap.
- Train only on crops the user labeled under `model-lab/crops/<rank>/`. Include empty center, a rotated pile, duplicate ranks, and the special faces. Do not label face-down fans, board marbles, or chat.
- If `model-lab/crops/` has no images, write the script and stop. Do not download weights, do not invent a dataset, and do not run a long training job.
- Do not add a TensorFlow dependency to `:app` from this skill.
