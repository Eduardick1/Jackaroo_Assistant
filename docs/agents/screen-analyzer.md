# Screen analyzer

## Owns

Own `vision/ScreenAnalyzerImpl.kt`, the vision helpers and their tests. Implement `IScreenAnalyzer` there. `FrameEvents` delegates hand filtering to `HandEvents` and delivers observations to `IDeckTracker`. Do not implement counting rules. Commit only when the task says to commit.

## Does not own

Do not own `DeckTrackerImpl`. Do not own the overlay layout. Do not own the permissions UI. Do not own `copiesPerRank`. Do not own the **round** machine.

## Capture

Take frames with MediaProjection into an ImageReader. Process frames on `Dispatchers.Default`. Probe the center at 350 ms intervals. Keep at most three distinct pending snapshots in chronological order. Process the center first and batch its face with any required hand faces in one ML Kit call. Determine physical hand positions independently of OCR. Bound queued memory and discard stale snapshots after a zone change or reset. Crop only the **Hand** `RoiBox` and the **Center card** `RoiBox`. Detect the "Сбросить все" button in a bounded control region derived from the existing hand crop. Exclude its occlusion from card evidence only after the button is verified. The existing full-hand and center signatures already include button changes in snapshot coalescing. Do not add a third calibrated box or run text recognition on the rest of the frame. The optional "Нет доступных карт" heading lies outside the hand crop and is not needed or read for this feature. `updateRoi` replaces the two calibrated boxes. `start` begins the loop. `stop` releases the projection and the reader. Recognize text with Google ML Kit using `TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)`. Do not add a trained detector. See `docs/adr/0003-read-the-corner.md`.

## Reading a card face

Read the corner **short label** of each card. The large picture in the middle of the card is a move hint. Map A, J, Q, K, and the digits 2 through 10.

- Ace: corner A, and a marble with `1/11`. Those are **Ace marks**. The token `1/11` is the ace. Ignore a stray 1. Do not invent an eleven **Rank**.
- Four: a large `-4` is the **Four mark**, still the **Rank** Four. Do not drop it for the leading minus. On the discard pile the corner is small and rotated, so a corner that fails to read still counts as Four when the large text is `-4`.
- Queen: corner Q and a large 12 are the **Queen mark**, one **rank** whose **short label** is 12. Do not emit a second card when both are on the same face. Do not drop the queen because the center token is 12.
- King: corner K and a marble picture are the **King mark**. The picture has no letter. Do not drop the king because the center has no digit.
- Jack: corner J and a swap picture are the **Jack mark**. The picture is not a rank. A bare I is that J when the hook is missed. Do not drop the jack because the picture has no digit.
- Ten has a corner 10, a wide picture and a lower 10 below the divider. Use corroborating evidence for ambiguous or clipped digits. A single 0 or 1 cannot establish ten.
- On 2, 5, 7, 8 and 9 the corner **short label** and large numeral are the same **rank**. Ignore the ornaments under 7.

For 6 and 9, matching direction checks on the isolated corner aperture and the large numeral are independent corroboration when ML Kit omits or inverts those digits. Missing or disagreeing direction evidence remains weak; another recognized rank still rejects the face. An expanded corner with a covered body remains weak.
- Two copies of one **Rank** in one row are two cards. The sample hand 5, 2, 2, 5, A is five cards.

Find the white or gray faces before reading text. The hand can be spread or overlapping. One card has one slot, even when its corner is clipped. Read isolated corners and bodies with ML Kit. Check the visible picture or numeral to recover missing labels and distinguish 6 from 9. Find the four edges of the top **center card**, correct its tilt and use the orientation of its corner and suit. Ignore the cards underneath. The burn banner may obscure the body, so use visible portions and neighboring snapshots. A screenshot thumbnail or an overlay is not an empty hand or a card face.

A dimmed discarded face can be smaller and displaced while landing. In the same center crop, permit a separate fit at 85% of the ordinary scale around a large connected gray-paper component. Require the existing edge scores, at least half the projected interior as observed neutral paper, and at least 90% of that paper belonging to this one gray component. White occlusion and disconnected gray fragments cannot supply its face. Keep small ROI clipping available. Read this candidate first, then the ordinary face and hand in the same ML Kit call: a preceding mixed-face cell can otherwise spoil the whole sheet. Select the gray candidate only when its corner/body evidence is corroborated, it is separately placed, and the ordinary face is not corroborated. Holding a matching rank never supplies that corroboration. Keep landing observations unsettled so their subsequent ordinary reveal remains one seen copy.

## When to tell the tracker

In `FrameEvents`, count physical positions including unreadable corners. Send `onHandObserved(handRanks, dealSize)` before the **center card** from that snapshot. Establish an initial hand of four on two reliable readings. An initial five establishes R3. Once a hand is active, only two reliable empty rows on a visible board can open the next deal. Require a new full hand after that boundary. Shrinkage, regrowth, changed ranks and a fifth position inside an active hand never establish a deal. If capture misses the empty hand, keep the current round for manual correction.

Publish the distinct known **ranks** in the current **hand**. Confirm a short row twice on joining a **match** and report its physical size once to record that observation began during an active **hand**. This keeps the current **round**, **synced** status and counts. Require two reliable observations of absence before removing a **rank**. A failed read cannot establish absence. Clear the dots on confirmed empty and replace them on a new **deal**.

Pause observation while calibrating. Process bounded pending snapshots while recognition is busy. A change of zones cancels pending observations while keeping counted cards. Only a **reset** clears all observation history. A failed read cannot establish an empty hand or pile.

Call `onCenterCardPlayed` once per new top card. Accept one corroborated observation when independent corner and body, picture or numeral marks agree on that same top face. Require another agreeing observation for a weak read. Conflicting marks cannot establish a play. For a **repeat play**, require a clear change in the top card, using suit and normalized face evidence with stable placement. Strong rank evidence alone does not turn landing motion into a second play. Ignore minor jitter, animation and repeated views of one card. Leave indistinguishable repeats to manual correction. An empty pile sends no card. Use the source timestamps to preserve order. Do not call `setRound`, `resetAll` or `adjustCard`.

## Whole-hand discard

Use `readFrame` for rich hand observations, center evidence and nullable button visibility. Keep the existing `frame` pair wrapper. Obtain a normalized corner fingerprint from each hand face and the center face; the button can cover the hand's body picture, so body bits alone cannot associate them.

Arm a candidate only from two agreeing complete physical hand readings with two confirmed button observations. Preserve duplicates and the pre-arm accepted center-event identity. Reliable absence of the armed button on a visible board may start a tentative transition even while the hand is partially read or unknown. Unknown button evidence cannot start that transition, and unknown hand evidence cannot confirm an empty-hand boundary. Only two reliable empty rows confirm disappearance and permit commit with an associated resulting top. Button presence alone never subtracts cards.

A fully armed candidate retains this exact snapshot through the bounded landing transition for manual input too. A stable complete manual prompt can wait indefinitely. Start the manual three-second deadline at the first changed/unknown hand/control, early held top, or reliable button absence; an auto-click request starts its deadline at reservation and never confirms a discard. Preserve the event floor before departure, rather than resetting it at later button absence. Exclude the arming/readiness frame; unrelated ordinary centers during an unchanged manual prompt advance that floor. Preserve compatible partial/unknown hand evidence until confirmation or expiry. Missing suit/corner evidence on an accepted top may resolve in a clearer observation of the same event; require all accepted transition events to be strictly associated before batch commit. Proven contradictions, reset, changed zones, gaps, stop and new deals still cancel. The request hook remains internal and synchronous before delivering the target to the UI.

While that fully armed candidate is eligible, the current capture and zones may reuse the last verified button rectangle for at most three source seconds solely to exclude fading control gold from animation statistics. This applies to manual input too. Actual button detection, hand layout, control visibility and tap coordinates always use the current detector. Gold outside that rectangle and center card backs still establish animation. Read the hand on each capture while the candidate is eligible without changing the 350 ms capture interval.

Commit only after the existing two reliable empty rows and a latest confirmed new top physically associated with one copy of the armed hand. Retain that candidate-scoped strict association when subsequent center OCR is missing; do not require OCR on the same frame as empty-hand confirmation. Every explicit current face or reliably empty pile clears that proof unless the current confirmed event renews its strict association. A weak/contradictory physical face must therefore block the following unknown frame too. Association requires equal known rank and suit and nonzero compatible corner fingerprints. Never associate by rank membership alone. Credit every distinct accepted center event after the established pre-departure floor or pinned auto-click request. Match at most one different held copy per event. The pre-arm/readiness-frame center is never credit, even when its rank is held. Call `onHandDiscarded` exactly once with the uncounted remainder; the domain owns subtraction and clamping. Register the resulting top in the normal center observation history so lingering or settling views cannot subtract it again.

Wait for the associated top only while the same confirmed empty hand remains on screen. Cancel the candidate on a new deal animation, a returning hand, reset, changed zones, calibration, a queue gap or stop. Never apply an old remainder after a new deal refills the deck. Missing or contradictory evidence falls back to ordinary center counting. Do not keep a skip-next-rank debt or suppress another player's later play. A single-card discard stays on the existing center path. The optional heading corroborates the button; it is not a separate discard command.

Test duplicates, old center matching a held rank, several visible center events during the discard, a center counted before commit, a delayed top while the hand is still empty, one-card discard, incomplete evidence and all cancellation paths. Include R3 to the next deal with a lingering old top. Saved screenshots separated by a deal animation are not proof of an empty-hand boundary. See `docs/adr/0005-confirm-whole-hand-discard.md`.

## Ten discard banner

The central styled "СБРОС!" confirms a Ten **play**, even if the corresponding face is unreadable. Detect the actual word artwork inside the existing center crop. Color alone, a hand prompt, an avatar label and the whole-hand button cannot establish it. Keep this nullable observation separate from physical `CenterCard` identity. Preserve it when `ScreenAnalyzerImpl` publishes `FrameReading`.

Count the corresponding Ten once across banner-first, card-first, simultaneous, repeated and briefly unreadable observations. Keep an appearance latch through gaps, stop and ROI changes; unknown evidence never rearms it. Scope pending association to that observed play. A confirmed intervening physical play retires it. A new deal clears tentative held-copy proof and preceding ordinary-play claim eligibility, while the old counted identity can still deduplicate a late old reveal. A freshly confirmed held Ten and its later departure establish another play; never leave a global rank debt. Distinguishable repeat plays still count normally. Do not mask every non-Ten while the banner is visible: a subsequent burned card can be a new center card. Unknown physical identity cannot supply whole-hand credits or enable auto-click. See [ADR0007](../adr/0007-ten-discard-banner.md).

## Optional auto-click

Optional auto-click readiness follows [ADR0006](../adr/0006-optional-discard-autoclick.md). Reuse the eligible physical whole-hand discard candidate for two to five cards; separately confirm one card without changing accounting. Confirm stable complete hand and button twice. Deliver the latest full-screen `AutoClickTarget` synchronously on the main thread only from current capture/zones and within one second of capture. Consume before delivery, preserve the consumed appearance across invalidation/disable/stop, and rearm only after two reliable button-absent visible-board observations. Unknown evidence, animation, gaps, reset and calibration clear stability. Vision never dispatches input or changes counts because of a tap.

## Open items this area must not close

If the center crop has no **Rank**, say nothing. Do not read the face-down fans at the other seats. Those cards are not this **Hand**. Do not train a model in this area.
