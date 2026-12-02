package org.matrix.vector.manager.data.repository

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.matrix.vector.ui.store.InstallStep

/** The copy loop of a module download and its cancellation, as ModuleInstaller runs them. */
class ModuleCopyTest {

    /** Serves [first] bytes in full reads, then blocks one read until [release] opens. */
    private class StallingStream(private val first: Int) : InputStream() {
        val stalled = CountDownLatch(1)
        val release = CountDownLatch(1)
        private var served = 0

        override fun read(): Int = throw UnsupportedOperationException()

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (served < first) {
                val n = minOf(len, first - served)
                served += n
                return n
            }
            if (served > first) return -1
            stalled.countDown()
            release.await(10, TimeUnit.SECONDS)
            served += 100
            return 100
        }
    }

    @Test
    fun aCancelDuringABlockedReadEndsAtIdle() = runBlocking {
        val state = MutableStateFlow<InstallStep>(InstallStep.Idle)
        val input = StallingStream(first = 300 * 1024)
        val job =
            launch(Dispatchers.IO) {
                state.idleWhenCancelled {
                    copyInChunks(input, ByteArrayOutputStream()) { written ->
                        state.value = InstallStep.Downloading("org.example.module", written, 0)
                    }
                }
            }
        assertTrue(input.stalled.await(10, TimeUnit.SECONDS))
        assertTrue(state.value is InstallStep.Downloading)

        job.cancel()
        input.release.countDown()
        job.join()

        assertEquals(InstallStep.Idle, state.value)
    }

    @Test
    fun aCompleteCopyReportsEveryByte() = runBlocking {
        val bytes = ByteArray(600 * 1024) { it.toByte() }
        val out = ByteArrayOutputStream()
        val reports = mutableListOf<Long>()
        copyInChunks(bytes.inputStream(), out) { reports += it }
        assertEquals(bytes.toList(), out.toByteArray().toList())
        assertEquals(bytes.size.toLong(), reports.last())
    }
}
