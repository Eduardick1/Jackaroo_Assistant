package com.jackaroo.screencatch.vision

import java.util.ArrayDeque

/** Preserve two independent confirmations while bounding queued pixel arrays. */
internal class SnapshotQueue<T>(private val capacity: Int = 3) {
    private val values = ArrayDeque<Pair<T, Long>>()
    private var gap = false
    var dropped = 0
        private set

    val size: Int @Synchronized get() = values.size

    @Synchronized
    fun offer(value: T, signature: Long) {
        if (values.size >= 2) {
            val lastTwo = values.toList().takeLast(2)
            if (lastTwo.all { it.second == signature }) return
        }
        if (values.size == capacity) {
            values.removeFirst()
            dropped++
            gap = true
        }
        values.addLast(value to signature)
    }

    @Synchronized
    fun take(): Pair<T, Boolean>? {
        val next = values.pollFirst() ?: return null
        val broken = gap
        gap = false
        return next.first to broken
    }

    @Synchronized
    fun clear() {
        values.clear()
        gap = false
    }
}
