package org.matrix.vector.manager.data.repository

import android.content.ContextWrapper
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import org.matrix.vector.ui.store.InstallStep
import org.matrix.vector.ui.store.ReleaseAsset

/** The update queue clears the installer's step only when the step is one of its run's. */
class ModuleAcknowledgeTest {

    /** An installer whose step is a Store install's failure for [packageName]. */
    private fun failedFor(packageName: String): ModuleInstaller {
        val installer = ModuleInstaller(ContextWrapper(null), OkHttpClient())
        // Refused before any platform call: only https downloads are installed.
        val asset = ReleaseAsset(name = "module.apk", downloadUrl = "http://example.com/module.apk")
        runBlocking { installer.install(packageName, asset) }
        assertEquals(InstallStep.Failed(packageName, null), installer.state.value)
        return installer
    }

    @Test
    fun anotherModulesResultIsLeftForItsPage() {
        val installer = failedFor("org.example.store")
        installer.acknowledge(listOf("org.example.queued"))
        assertEquals(InstallStep.Failed("org.example.store", null), installer.state.value)
    }

    @Test
    fun theRunsOwnResultIsCleared() {
        val installer = failedFor("org.example.queued")
        installer.acknowledge(listOf("org.example.other", "org.example.queued"))
        assertEquals(InstallStep.Idle, installer.state.value)
    }
}
