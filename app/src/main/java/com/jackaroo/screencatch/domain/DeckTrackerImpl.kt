package com.jackaroo.screencatch.domain

import com.jackaroo.screencatch.model.DeckState
import com.jackaroo.screencatch.model.IDeckTracker
import com.jackaroo.screencatch.model.Rank
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class DeckTrackerImpl(
    val copiesPerRank: Int = 4,
) : IDeckTracker {
    private var nextIsNewCycle = false
    private var awaitingFirstDeal = true
    private val _state = MutableStateFlow(freshDeck())
    override val state: StateFlow<DeckState> = _state

    @Synchronized
    override fun onHandObserved(handRanks: Set<Rank>, dealSize: Int?) {
        val current = state.value
        if (dealSize != 4 && dealSize != 5) {
            // A confirmed short start is already the current hand, even before its round is named.
            if (dealSize != null && dealSize in 1..3) awaitingFirstDeal = false
            if (handRanks != current.handRanks) _state.value = current.copy(handRanks = handRanks.toSet())
            return
        }

        // Only a physical five arms the refill. A manual R3 alone does not.
        val deck = if (nextIsNewCycle) freshDeck().copy(isSynced = true) else current
        val round = when {
            dealSize == 5 -> 3
            nextIsNewCycle || awaitingFirstDeal -> deck.round
            deck.round == 1 -> 2
            else -> deck.round
        }
        nextIsNewCycle = dealSize == 5
        awaitingFirstDeal = false
        _state.value = deck.copy(
            round = round,
            isSynced = deck.isSynced || round > 1,
            handRanks = handRanks.toSet(),
        )
    }

    override fun onCenterCardPlayed(card: Rank) = adjustCard(card, -1)

    @Synchronized
    override fun onHandDiscarded(cards: List<Rank>) {
        if (cards.isEmpty()) return
        val current = state.value
        val discarded = cards.groupingBy { it }.eachCount()
        val remaining = current.remaining.mapValues { (rank, count) ->
            (count - (discarded[rank] ?: 0)).coerceIn(0, copiesPerRank)
        }
        _state.value = current.copy(
            remaining = remaining,
            totalLeft = remaining.values.sum(),
        )
    }

    @Synchronized
    override fun adjustCard(rank: Rank, delta: Int) {
        val current = state.value
        val before = current.remaining.getValue(rank)
        val after = (before.toLong() + delta).coerceIn(0L, copiesPerRank.toLong()).toInt()
        _state.value = current.copy(
            remaining = current.remaining + (rank to after),
            totalLeft = current.totalLeft + after - before,
        )
    }

    @Synchronized
    override fun resetAll() {
        nextIsNewCycle = false
        awaitingFirstDeal = true
        _state.value = freshDeck()
    }

    @Synchronized
    override fun setRound(round: Int) {
        if (round !in 1..3) return
        _state.value = state.value.copy(round = round, isSynced = true)
    }

    private fun freshDeck() = DeckState(
        round = 1,
        remaining = Rank.entries.associateWith { copiesPerRank },
        totalLeft = Rank.entries.size * copiesPerRank,
        isSynced = false,
        handRanks = emptySet(),
    )
}
