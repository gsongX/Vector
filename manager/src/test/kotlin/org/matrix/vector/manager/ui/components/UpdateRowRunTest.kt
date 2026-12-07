package org.matrix.vector.manager.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test
import org.matrix.vector.manager.data.repository.ModuleUpdateQueue
import org.matrix.vector.ui.store.ReleaseAsset

/**
 * The per-module Update row during a run: the queue drops a start() made while one is going, so the
 * row must not offer an update for any module then, not only for the one being installed.
 */
class UpdateRowRunTest {
    private fun item(packageName: String) =
        ModuleUpdateQueue.Item(
            packageName = packageName,
            title = packageName,
            asset = ReleaseAsset(name = "app.apk", downloadUrl = "https://example.com/app.apk"),
            release = null,
        )

    private fun running(current: String?) =
        ModuleUpdateQueue.State(
            queued = listOf(item("com.example.a"), item("com.example.b")),
            current = current?.let(::item),
            running = true,
        )

    @Test
    fun withNoRunTheRowIsIdle() {
        assertEquals(UpdateRowRun.Idle, updateRowRun(ModuleUpdateQueue.State(), "com.example.a"))
    }

    @Test
    fun theModuleBeingInstalledIsThisModule() {
        assertEquals(
            UpdateRowRun.ThisModule,
            updateRowRun(running("com.example.a"), "com.example.a"),
        )
    }

    @Test
    fun anotherModulesRunHoldsTheRow() {
        assertEquals(
            UpdateRowRun.OtherModule,
            updateRowRun(running("com.example.a"), "com.example.c"),
        )
    }

    @Test
    fun betweenItemsOfARunTheRowIsStillHeld() {
        assertEquals(UpdateRowRun.OtherModule, updateRowRun(running(null), "com.example.c"))
    }
}
