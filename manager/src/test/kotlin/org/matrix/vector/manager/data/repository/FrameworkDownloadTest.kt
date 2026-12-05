package org.matrix.vector.manager.data.repository

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

/** A framework zip is flashed as root: it is fetched over https and kept there. */
class FrameworkDownloadTest {
    private val client = OkHttpClient()

    @Test
    fun anHttpUrlIsRefused() {
        assertThrows(IllegalArgumentException::class.java) {
            frameworkDownloadCall(client, "http://example.com/Vector-v2.2-3300-Release.zip")
        }
    }

    @Test
    fun anHttpsUrlIsFetched() {
        val call = frameworkDownloadCall(client, "https://example.com/Vector-v2.2-3300-Release.zip")
        assertEquals("https", call.request().url.scheme)
        assertEquals(true, call.request().cacheControl.noStore)
    }

    @Test
    fun aRedirectToHttpIsNotFollowed() {
        assertFalse(httpsOnly(client).followSslRedirects)
    }

    /** The call the download runs is the one that keeps to https, whatever client it is given. */
    @Test
    fun theDownloadCallDoesNotFollowARedirectToHttp() {
        var followsSslRedirects: Boolean? = null
        val recording =
            OkHttpClient.Builder()
                .addInterceptor(
                    Interceptor { chain ->
                        followsSslRedirects = chain.followSslRedirects
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("fixture")
                            .body(ByteArray(0).toResponseBody())
                            .build()
                    },
                )
                .build()

        frameworkDownloadCall(recording, "https://example.com/Vector-v2.2-3300-Release.zip")
            .execute()
            .close()

        assertEquals(false, followsSslRedirects)
    }
}
