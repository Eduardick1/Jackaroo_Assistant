package com.jackaroo.screencatch.ui

import com.jackaroo.screencatch.model.AutoClickTarget
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoClickTargetTest {
    private val target = AutoClickTarget(540f, 1870f, 10_000L, 1080, 2400)

    @Test
    fun acceptsOnlyFreshCurrentScreenCoordinates() {
        assertTrue(validAutoClickTarget(target, 10_000L, 1080, 2400))
        assertTrue(validAutoClickTarget(target, 11_000L, 1080, 2400))
        assertFalse(validAutoClickTarget(target, 11_001L, 1080, 2400))
        assertFalse(validAutoClickTarget(target, 9_999L, 1080, 2400))
        assertFalse(validAutoClickTarget(target.copy(capturedAtMs = 0L), 0L, 1080, 2400))
        assertFalse(validAutoClickTarget(target, 10_000L, 2400, 1080))
        assertFalse(validAutoClickTarget(target, 10_000L, 1080, 2399))
        assertFalse(validAutoClickTarget(target, 10_000L, 0, 0))
    }

    @Test
    fun rejectsNonFiniteAndOutOfBoundsTargets() {
        for (x in listOf(-1f, 1080f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertFalse(validAutoClickTarget(target.copy(x = x), 10_000L, 1080, 2400))
        }
        for (y in listOf(-1f, 2400f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertFalse(validAutoClickTarget(target.copy(y = y), 10_000L, 1080, 2400))
        }
        assertTrue(validAutoClickTarget(target.copy(x = 0f, y = 0f), 10_000L, 1080, 2400))
        assertTrue(validAutoClickTarget(target.copy(x = 1079.9f, y = 2399.9f), 10_000L, 1080, 2400))
    }
}
