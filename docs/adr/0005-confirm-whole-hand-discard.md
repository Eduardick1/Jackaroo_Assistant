# Confirm a whole-hand discard before counting its covered cards

The "Сбросить все" button discards every card left in the player's hand. Usually only the resulting center card is visible. Counting that top alone misses the copies covered by it. The player chose confirmation after the hand disappears, rather than subtraction when the button first appears. If the complete hand or its resulting top cannot be established, keep ordinary center-card counting.

## Decision

Retain two agreeing complete physical hand observations, including repeated ranks, and confirm the button in two observations. Merely holding those cards or displaying the button does not reduce remaining. A single-card discard keeps the existing play path.

The observed transition starts when the armed button is reliably absent. Require two reliable empty rows, using the existing empty-hand confirmation, and a latest confirmed new center card physically associated with one copy of the retained hand. Match equal known rank and suit plus compatible nonzero normalized corner evidence. The button can cover the body picture, so body evidence or rank membership alone is insufficient.

Keep the pre-arm accepted center identity separate. An old center of a held rank is already a seen copy, not evidence that a held copy was discarded. During the transition, several discarded copies may become visible. Credit every distinct accepted center event physically matched to a different held copy, once per copy. Subtract the uncounted remainder atomically through `onHandDiscarded(cards: List<Rank>)`. Do not refund guessed center events. Keep the round, synced status and dots unchanged; normal hand observation clears dots and establishes any later deal.

Once the candidate is fully armed, retain that exact hand through a bounded fading/landing transition for either manual input or auto-click. The button can remain visible briefly while cards move or a corner becomes unreadable. A stable complete hand and button can wait for manual input without a deadline; start the manual three-second window at the first changed/unknown hand or control evidence, early held center, or reliable button absence. A verified auto-click request starts its own three-second window and changes no remaining. Keep the accepted-center event floor before that departure, including new tops observed before reliable button disappearance. An unrelated ordinary play during an unchanged manual prompt advances the floor. The arming/readiness frame itself never supplies held-copy credit. Still require reliable button absence, two empty-hand observations and strict association before committing.

While the fully armed candidate remains eligible, a briefly fading gold button must not be mistaken for a new deal merely because its text detector stops matching. For animation classification alone, the current capture/zones may retain its last verified button rectangle for at most three source seconds. This applies to manual input too. Current detection and hand layout never reuse that rectangle, so it cannot invent a button or an empty hand. Card backs in the center, gold outside the control and a returning/new hand retain their cancellation rules.

An accepted center event can initially lack suit or usable corner evidence. Keep it unresolved instead of discarding the retained hand immediately. A later clearer observation of that same accepted event may supply its physical association. Every accepted event in the transition must resolve to a different held copy before the remainder can commit; an unknown event can never be silently credited or subtracted again. Proven contradictions and all existing cancellation boundaries retain ordinary counting.

The strictly associated latest accepted center can precede the empty-hand confirmations. Retain that candidate-scoped proof through missing center OCR on a visible board; it need not be read again in the exact empty-hand frame. Any explicit physical center observation must renew the proof with a currently confirmed strict association, including an already credited event. A weak/unaccepted or incompatible face clears eligibility until a valid reveal restores it, so a later unknown frame cannot reuse the older proof. A reliably empty pile also clears it. Keep the latest accepted event and all unresolved-event checks; a newer unrelated play cannot reuse an earlier top.

The candidate may wait for an associated top only while the hand remains confirmed empty. Cancel it on a returning hand, a new deal animation, reset, calibration, changed zones, a queue gap or stop. In particular, an old remainder cannot be applied after the next deal starts a new cycle. A committed resulting top joins the normal center observation history, which prevents its lingering or settling views from counting again.

Unknown or contradictory evidence leaves ordinary center-card counting in charge. Do not retain a rank-only credit for a future card. It could suppress another player's real play, and it could consume or suppress cards in the next cycle. Visually indistinguishable repeat plays retain the existing manual-correction rule.

## Consequences

- Every reliably confirmed discarded copy is counted once, including duplicate ranks and copies hidden below the resulting center card.
- A false button detection, unreadable corner or a missed transition cannot subtract an imagined hand.
- `handRanks` stays a distinct-rank snapshot for dots; it is not a source of multiplicities.
- The four-copy limit and the existing deal, round and cycle rules stay unchanged.
- No automatic click is added. Button detection and card counting use user-started MediaProjection. Input automation is a separate decision.
