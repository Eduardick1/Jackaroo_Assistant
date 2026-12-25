package com.jackaroo.screencatch.vision

import org.junit.Assert.*
import org.junit.Test

class SnapshotQueueTest {
    @Test
    fun twoEquivalentSnapshotsRemainAvailableForWeakConfirmation() {
        val queue = SnapshotQueue<Long>()
        repeat(5) { queue.offer(1000L + it * 100, 1) }
        assertEquals(2, queue.size)
        assertEquals(1000L to false, queue.take())
        assertEquals(1100L to false, queue.take())
        assertNull(queue.take())
        assertEquals(0, queue.dropped)
    }

    @Test
    fun overflowBoundsMemoryAndBreaksOnlyPendingEvidence() {
        val queue = SnapshotQueue<Int>()
        for (i in 1..5) queue.offer(i, i.toLong())
        assertEquals(3, queue.size)
        assertEquals(2, queue.dropped)
        assertEquals(3 to true, queue.take())
        assertEquals(4 to false, queue.take())
        assertEquals(5 to false, queue.take())
        assertNull(queue.take())
    }

    @Test
    fun clearingZonesDiscardsAllPendingSnapshotsAndGap() {
        val queue = SnapshotQueue<Int>()
        for (i in 1..5) queue.offer(i, i.toLong())
        queue.clear()
        assertNull(queue.take())
        queue.offer(8, 8)
        assertEquals(8 to false, queue.take())
    }
}
