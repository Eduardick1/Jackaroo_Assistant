package com.jackaroo.screencatch.ui

import com.jackaroo.screencatch.model.RoiBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HandBoxMigrationTest {
    @Test
    fun expandsOldAndManuallyNarrowedHandsWithoutMovingThemVertically() {
        val old = RoiBox(0.13f, 0.70f, 0.87f, 0.85f)
        val manual = RoiBox(0.21f, 0.68f, 0.78f, 0.83f)
        assertEquals(RoiBox(0.04f, 0.70f, 0.96f, 0.85f), handBoxMigration(1, old))
        assertEquals(RoiBox(0.04f, 0.68f, 0.96f, 0.83f), handBoxMigration(1, manual))
    }

    @Test
    fun keepsEachWiderEdgeAndSkipsLaterManualEdits() {
        val wide = RoiBox(0.01f, 0.69f, 0.99f, 0.86f)
        assertEquals(wide, handBoxMigration(1, wide))
        assertEquals(wide.copy(rightPct = 0.96f), handBoxMigration(1, wide.copy(rightPct = 0.90f)))
        assertNull(handBoxMigration(2, wide.copy(leftPct = 0.2f, rightPct = 0.8f)))
    }
}
