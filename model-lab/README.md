# Model lab

Fallback only. The app reads the corner **short label** with ML Kit. This folder is not loaded by `:app`. A trained file stays here until a phone test fails to read those corners. See `docs/adr/0003-read-the-corner.md`.

The model classifies one corner crop. It is not a detector on the whole frame. A **hand** can hold two cards of the same **rank**; each crop is still one class.

## Shape

- Input: 48×48 RGB
- 13 classes, `Rank` enum order: ACE, TWO, THREE, FOUR, FIVE, SIX, SEVEN, EIGHT, NINE, TEN, JACK, QUEEN, KING. Class index is that position.
- No suit. **Ace marks**, the **four mark**, the **queen mark**, and the **king mark** are pictures of ACE, FOUR, QUEEN, and KING. They are not extra classes.
- Output file: `model-lab/rank.tflite`, int8, under 1 MB
- On device, after a phone test has failed: CPU, one thread, beside the bounded center-processing loop

## Screenshots

Full WePlay frames for tests and later crops live in `model-lab/screenshots/`. That folder stays on this machine. The pictures include other players, so they are not committed.

Photo-derived `*.argb.gz` fixtures and their metadata stay local too. The four `GrayCenterTest` cases are skipped when these private resources are absent; other unit tests and the Android app build without them. Phone replay requires the local screenshots and manifests described below. Generated files under `app/build/`, local settings, caches and review reports are excluded from Git.

## Phone replay

With one authorized Android device attached, run `python model-lab/replay.py --extra` from the project root. It builds an isolated debug package, streams local fixtures to that package's private directory, verifies each SHA-256 and runs the same ImageReader crops and ML Kit code as the overlay. No MediaProjection grant is needed for saved frames. Use `--reuse` for repeated runs with the same files.

The expected readings in `app/src/replay` use `T` for ten and `Q` for the queen. An empty hand before the slash is an empty row, `!` is an unreadable or excluded row and `-` is no center card. The extra checks crop off corners, change the zones and rotate the pile. The 52 originals include all 23 phone screenshots from 18 December and the previous 29 images. Verify the new corpus on the phone with the same ML Kit code used by capture.

For the ten regression, use the saved readings from `200746` and `200821` as a controlled sequence. The five-card **hand** starts R3 with a dot above 0 and a total of 52. After the shorter row and center ten are confirmed, the dot disappears and the total is 51. The screenshots are samples and can skip intervening plays.

Also verify an active hand shrinking and regrowing without a round change, the complete cycle through two empty frames per boundary, strong one-frame 10 → J → 5 plays at 250 ms each, weak candidates, an unchanged top with conflicting OCR, and a lingering top after a cycle boundary. These timed event sequences test confirmation logic. Capture probes run every 350 ms, so a card visible entirely between probes can be missed. Saved screenshots do not prove the timing of the original match.

After testing, remove the temporary package and its private copies with `adb uninstall com.jackaroo.screencatch.replay`. Build the regular app again with `.\gradlew.bat assembleDebug`. The two builds share the APK output path. Neither includes screenshot files.

### Whole-hand discard check

Run `python model-lab/replay.py --discard-all --serial RFCR90WJZTJ` separately from `--extra` and `--rotation-sweep`. It keeps the original 52-image inventory at the replay package's data-directory root. All new inputs go under `files/discard-all/`, with SHA-256 checked after transfer. The nine private goldens are labelled in `screenshots/discard-all/manifest.json`; the 42-image source inventory is `app/build/discard-investigation-20261222/manifest.json`. These local inputs must be present and unchanged.

The button detector checks all 42 weekly images (five positive) and the 52 original negatives. The real ML Kit reader reads each of the nine goldens twice, checking labelled physical **hand** positions, **ranks**, suits, corner evidence, **center cards**, and reliable button visibility. Unlabelled center evidence is exported for diagnosis and does not become invented expected truth. Raw OCR may list moving faces in the new-deal animation at `20261222_113909`; the shared animation gate keeps them from establishing a **hand** or a **deal**, and its control evidence stays unknown. It is not a confirmed empty **hand** or a nine on top. The optional heading lies outside the hand crop and is not read.

Explicitly **synthetic** transition scenarios use those saved physical hand observations and constructed center events with matching rank, suit and corner evidence at simulated 350 ms intervals. They verify two reliable empty frames, multiplicity, already counted center events, delayed tops, single-card **plays**, unknown evidence, cancellation, later distinguishable **plays** and an R3 boundary. These tests establish event logic; the saved screenshots do not show a complete multi-card button-press-to-result sequence. No button press, gesture or MediaProjection grant is performed.

An additional 24 synthetic renderings put the actual corners of all twelve positive hand cards at 0 and 17 degrees over the saved empty wood. Each composite uses an independently labelled same-rank body from the original screenshots, with its donor ID recorded; neutral shaded paper is brightened while corner ink is preserved. The fixed matrix requires 17 positive multi-card associations, three ordinary-counting fallbacks, and four single-card **plays**. The fallbacks are the `142056` six of diamonds at both angles (known rank, unknown center suit) and the `203208` seven of diamonds at 0 degrees (13 of 18 shared corner bits, below the unchanged 75% guard). They must count the ordinary center once, keep the covered copies uncounted, and allow a later distinguishable **play** of that rank. Single-card cases require the correct rank and ordinary count, without requiring physical association. Each of the three multi-card hands must also produce a whole-hand confirmation from rendered pixels, so a reader that never associates cards cannot pass. The CSV and normalized diagnostic crops separate a composite-image failure from a real saved-frame failure.

The host saves the instrumentation log, input manifest, every rich reading in CSV, check results, and golden hand/center crops under a unique `app/build/discard-*` directory, including on failure. `--reuse` still checks every input hash. Rebuild the ordinary APK without `-Preplay` before installing it.

### Full rotation check

Run `python model-lab/replay.py --rotation-sweep` to check one original for each of A, J, Q/12, K, 10, 5 and 4 (including its large -4 mark) at every integer angle from 0 through 359. This is 2520 readings through the production center reader on the attached phone. Each angle is made directly from the original screenshot with the same pivot, size and center box as the existing rotations. The hand is not read from a rotated screen.

The seven fixtures are `20261217_195149`, `20261218_092131`, `20261218_092212`, `20261218_091044`, `20261218_091334`, `20261218_091159` and `20261217_081422`, in that rank order. Each rank also feeds a fresh event filter at synthetic 350 ms source timestamps to verify that rotating one center card leaves exactly one seen copy. These timestamps test event logic without adding sleeps to the saved-frame run.

Progress streams every 30 angles. Every reading, pose, suit, evidence strength, fingerprint, remaining count and latency is written to CSV. Wrong readings and extra seen copies save the failing center crop and normalized-face diagnostics. Artifacts are copied to a unique `app/build/rotation-*` directory even when the run fails. The summary distinguishes reading failures from event-count failures. Existing `--extra` regression remains separate.

For a focused rerun, use `--rotation-sweep --rotation-rank J --rotation-start 40 --rotation-end 50 --reuse`. The rank selector accepts `A,J,Q,K,T,5,4`, with `T` meaning 10; the default is all seven ranks and all 360 angles. A focused rerun does not replace the final complete sweep. Use `--serial` when several devices are attached. A full run takes several minutes; actual time depends on device load.

## Unavailable-card prompt check

Run `python model-lab/replay.py --unavailable` for the five phone-verified originals in `screenshots/unavailable-discard/`. It reads each through actual ImageReader crops and ML Kit at the current phone, default and legacy center boxes. The two prompt screenshots still show a held Queen or Three; the prompt itself never counts either card. The replay separates recognized center rank, independent corroboration, the first usable frame and repeated stills at synthetic timestamps. The Nine of Hearts in `195606` must count once on its first usable frame: matching corner-aperture and large-numeral directions supply separate evidence even when OCR omits both digits.

The smaller displaced gray Queen in `195317` must also count from its first usable frame at all three boxes. Its body and corner are read as their own face, alongside the ordinary pile fit and held cards in one OCR call. Tests keep the held Queen dot, repeat the real gray face through missing OCR and then use an explicitly synthetic white settling pose with the observed fingerprints to check count-once behavior. Three synthetic negatives cover an old gray face under a white occluder, disconnected gray paper and a thin gray control. Each must reject the extra gray candidate and preserve the explicit ordinary-only reading. Batch-order diagnostics and normalized faces are exported for this transition. The small Ten artwork is recorded separately and is not used as evidence of a second simultaneous play.

Run `--unavailable-sweep` separately for Six (`090611`) and Nine (`195606`) at all 360 integer angles, 720 real ML Kit readings. It checks rank correctness and that rotating one physical card does not count more copies. A weak angle is reported as weak; only corroborated angles must count from a single frame. Both modes export CSV and diagnostics under `app/build/unavailable-*`. Use `--reuse` only after these private inputs have already been staged.

`--unavailable-landing` retains the replay-only investigation of the mixed Ten/flying Queen frame `195317`, using gray-face components and alternate scale seeds. Its hypotheses may fail. The experiment never changes production geometry or supplies expected truth to the ordinary checks. A continuous live discard transition is not present in these five stills.

## Labels

Put each crop in `model-lab/crops/<RANK>/`, using the enum names above. Cut them from `model-lab/screenshots/`.

Include corners from an empty **center card**, a rotated pile, duplicate **ranks**, and the special faces. Do not label face-down fans, board marbles, or chat.

## Run

`py -3 model-lab/train.py`

If `model-lab/crops/` has no images, the script exits and does not train. It does not download weights or invent a dataset. TensorFlow is imported only when every **rank** folder has at least one image. Do not add TensorFlow to `:app`, and do not copy `rank.tflite` into the app until that phone test fails.
