# Jackaroo count

The language for a personal overlay that tracks cards played and ranks held in a WePlay Jackaroo match.

## Language

**Match**:
The game from the first **deal** until a team wins. A **match** contains one or more **cycles**.
_Avoid_: party, game, round

**Deck**:
The cards of one WePlay shuffle. Four copies of each **rank**. No joker. All suits share the same count.
_Avoid_: shoe, pack, cycle

**Cycle**:
Three **rounds** in order: R1, R2, then R3. The **deal** after R3 starts the next **cycle**.
_Avoid_: deck, match, set

**Round**:
One **deal** in a **cycle**, named R1, R2, or R3. R1 and R2 give 4 cards. R3 gives 5.
_Avoid_: hand, trick, cycle

**Deal**:
The moment every player is given a new **hand** for the current **round**.
_Avoid_: draw, hit

**Dealt hand**:
The 4 or 5 cards given at a **deal**, before any of them is played.
_Avoid_: the row after a play, the other seats

**Hand**:
The cards still in front of the player. It starts as the **dealt hand** and shortens as cards are played. A shorter row made of those same cards is not a new **deal**.
_Avoid_: the other seats' cards, rack

**Rank**:
Ace, 2, 3, 4, 5, 6, 7, 8, 9, 10, Jack, Queen, or King. The only property this overlay counts.
_Avoid_: suit, color, card

**Short label**:
The printed mark of a **Rank**: A, 2, 3, 4, 5, 6, 7, 8, 9, 10, J, 12, K.
_Avoid_: pip, index

**Ace marks**:
The ace face shows its **short label** and also the move distances 1 and 11. Those distances are not ranks.
_Avoid_: extra aces, one, eleven

**Four mark**:
The four face shows a large -4. That card is still the **rank** Four.
_Avoid_: minus four, negative rank

**Queen mark**:
The queen face shows Q in the corner and 12 in the center. That is one **rank**, and its **short label** is 12.
_Avoid_: a second rank beside the queen

**King mark**:
The king face shows K in the corner and a marble picture in the center. The picture is not a rank.
_Avoid_: thirteen

**Jack mark**:
The jack face shows J in the corner and a swap picture in the center. The picture is not a rank. Its **short label** is J.
_Avoid_: eleven, a second rank

**Center card**:
The top face-up card of the discard pile in the middle of the table. Cards under that face are not a second **center card**. A card of the same **rank** laid on top is a new **center card**.
_Avoid_: discard zone, burn, the pile underneath

**Play**:
One card leaving any player's **hand** and becoming the **center card**.
_Avoid_: move, action, capture

**Ten discard banner**:
The central styled "СБРОС!" message confirming a Ten **play**, even when it covers the Ten's face. The message and the corresponding visible Ten establish one **seen copy** together. The hand prompt and labels beside players are not this message.
_Avoid_: another card beside the Ten, whole-hand discard

**Repeat play**:
A **play** whose **rank** matches the **center card** it covers. It is its own **seen copy**. A different suit or placement can distinguish the new card. The player can mark a **repeat play** manually when the cards look identical.
_Avoid_: duplicate, the same card, second burn

**Whole-hand discard**:
Discarding all cards still in the player's **hand** together with the "Сбросить все" button. A confirmed empty **hand** and an associated resulting **center card** establish it. Each discarded copy becomes a **seen copy** once, including copies covered by the **center card**. The button alone does not establish it. A single discarded card follows the ordinary **play** rule.
_Avoid_: batch, dump, hand subtraction

**Seen copy**:
One copy of a **rank** counted when it becomes the **center card** or belongs to a confirmed **whole-hand discard**. Cards still in a **hand** remain uncounted.
_Avoid_: dead card, used card, stock card

**Remaining**:
How many copies of a **Rank** in the current **deck** are not yet a **seen copy**.
_Avoid_: stock, cards left to deal, score

**Synced**:
The overlay's **round** is known to be the table's **round**.
_Avoid_: calibrated, locked

**Reset**:
The player's full clear. A fresh **deck** at R1, no **seen copy**, and **synced** cleared.
_Avoid_: new cycle, redeal

**New cycle**:
The **dealt hand** that follows a **dealt hand** of 5. The **round** returns to R1, the table stays **synced**, and **remaining** returns to four copies of each **rank**. Plays during R3 belong to the preceding **deck**.
_Avoid_: shuffle, reset, a second cycle on the same deck
