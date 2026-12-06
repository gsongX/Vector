package org.matrix.vector.manager.ui.screens.modules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** During a run the update line is the report, not a way into a sheet whose Start is ignored. */
class UpdateLineTapTest {
    @Test
    fun aRunningLineDoesNothing() {
        assertNull(updateLineTap(running = true, total = 3))
    }

    @Test
    fun aFinishedRunIsAcknowledged() {
        assertEquals(UpdateLineTap.Acknowledge, updateLineTap(running = false, total = 3))
    }

    @Test
    fun withNoRunTheSheetOpens() {
        assertEquals(UpdateLineTap.Open, updateLineTap(running = false, total = 0))
    }
}
