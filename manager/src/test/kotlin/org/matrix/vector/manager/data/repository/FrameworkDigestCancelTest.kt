package org.matrix.vector.manager.data.repository

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A Cancel pressed while the downloaded framework zip is hashed calls the flash off. */
class FrameworkDigestCancelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = ByteArray(300 * 1024) { it.toByte() }

    private fun zip(): File =
        tmp.newFile("Vector-v9.9-1234-Release.zip").apply { writeBytes(bytes) }

    private fun hex(): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** A call that has delivered every byte, as the transfer leaves it before the hash. */
    private fun finishedCall(): Call {
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("zip".toResponseBody())
                        .build()
                }
                .build()
        val call = client.newCall(Request.Builder().url("https://example.com/a.zip").build())
        call.execute().use { it.body.string() }
        return call
    }

    @Test
    fun aCancelOnTheFinishedCallCallsTheFlashOff() {
        val file = zip()
        val call = finishedCall()
        call.cancel()
        assertFalse(downloadedIntact(file, hex()) { call.isCanceled() })
        assertFalse(downloadedIntact(file, null) { call.isCanceled() })
    }

    /**
     * The press that matters lands during the hash, so the call is asked after it. Seen from here:
     * with the call cancelled and a digest that does not match, the hash has already thrown.
     */
    @Test
    fun theCancelIsReadAfterTheHash() {
        val file = zip()
        val call = finishedCall()
        call.cancel()
        assertThrows(IOException::class.java) {
            downloadedIntact(file, "0".repeat(64)) { call.isCanceled() }
        }
    }

    @Test
    fun anIntactZipNobodyCancelledIsFlashed() {
        val file = zip()
        val call = finishedCall()
        assertTrue(downloadedIntact(file, hex()) { call.isCanceled() })
        assertTrue(downloadedIntact(file, null) { call.isCanceled() })
    }

    @Test
    fun anotherDigestIsRefused() {
        val file = zip()
        assertThrows(IOException::class.java) { downloadedIntact(file, "0".repeat(64)) { false } }
    }
}
