package org.matrix.vector.manager.ui.screens.modules

import org.junit.Assert.assertEquals
import org.junit.Test

/** A restored scope is spelled as stored, so the framework row is user 0 like the screen's own. */
class ScopeFromBackupTest {
    @Test
    fun theFrameworkUnderAnotherUserIsRestoredAsUserZero() {
        assertEquals(
            setOf(ScopeTarget("system", 0)),
            scopeFromBackup("""[{"packageName":"system","userId":10}]"""),
        )
    }

    @Test
    fun bothSpellingsOfTheFrameworkAreOneRow() {
        val text = """[{"packageName":"system","userId":0}, {"packageName":"system","userId":10}]"""
        assertEquals(setOf(ScopeTarget("system", 0)), scopeFromBackup(text))
    }

    @Test
    fun otherTargetsKeepTheirUser() {
        val text =
            """[{"packageName":"com.example.a","userId":10}, {"packageName":"com.example.b","userId":0}]"""
        assertEquals(
            setOf(ScopeTarget("com.example.a", 10), ScopeTarget("com.example.b", 0)),
            scopeFromBackup(text),
        )
    }
}
