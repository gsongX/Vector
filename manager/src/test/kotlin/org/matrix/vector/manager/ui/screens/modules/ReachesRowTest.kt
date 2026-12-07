package org.matrix.vector.manager.ui.screens.modules

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which scope rows a module's row in the list depicts. The framework is stored under user 0 whoever
 * asked for it, so a copy in another user still shows it.
 */
class ReachesRowTest {
    private val module = "com.example.module"

    @Test
    fun theFrameworkReachesACopyInAnotherUser() {
        assertTrue(reachesRow("system", 0, module, 10))
    }

    @Test
    fun anotherUsersAppDoesNot() {
        assertFalse(reachesRow("com.example.app", 0, module, 10))
    }

    @Test
    fun thisUsersAppDoes() {
        assertTrue(reachesRow("com.example.app", 10, module, 10))
    }

    @Test
    fun theModuleItselfIsNotShown() {
        assertFalse(reachesRow(module, 10, module, 10))
    }
}
