package org.matrix.vector.ui.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An installed module whose list entry carries no releases (the site corrected it) is given them
 * from its detail record, also when that record is ahead of the entry.
 */
class StoreCompleteTest {
    private val name = "com.example.module"

    /** Installed too; the mirror answered for its record, which is older than its entry. */
    private val trailing = "com.example.trailing"

    private val page =
        """{"pageCount":1,"modules":[{"name":"$name","latestRelease":"50-2.0",""" +
            """"latestReleaseTime":"2026-03-02T00:00:00Z"},""" +
            """{"name":"$trailing","latestRelease":"50-2.0",""" +
            """"latestReleaseTime":"2026-03-02T00:00:00Z"}]}"""

    // Ahead of the entry: the module released again between the page and the record being read.
    private val detail =
        """{"name":"$name","latestRelease":"51-2.1","latestReleaseTime":"2026-03-05T00:00:00Z",""" +
            """"releases":[{"name":"51-2.1","tagName":"51-2.1","releaseAssets":[""" +
            """{"name":"m-51.apk","downloadUrl":"https://example.com/m-51.apk"}]}]}"""

    private val trailingDetail =
        """{"name":"$trailing","latestRelease":"49-1.9","latestReleaseTime":"2026-02-20T00:00:00Z",""" +
            """"releases":[{"name":"49-1.9","tagName":"49-1.9","releaseAssets":[""" +
            """{"name":"t-49.apk","downloadUrl":"https://example.com/t-49.apk"}]}]}"""

    /** No mirror list; one site page; the detail record. Nothing reaches a network. */
    private val client =
        OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val request = chain.request()
                    val url = request.url.toString()
                    val body =
                        when {
                            url.endsWith("/module-list/1.json") -> page
                            url.endsWith("/module/$name.json") -> detail
                            url.endsWith("/module/$trailing.json") -> trailingDetail
                            else -> null
                        }
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(if (body != null) 200 else 404)
                        .message("fixture")
                        .body((body ?: "").toByteArray().toResponseBody())
                        .build()
                }
            )
            .build()

    @Test
    fun anInstalledModuleTakesReleasesFromARecordAheadOfItsEntry() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val installed =
                mapOf(name to RepoVersion(49, "1.9"), trailing to RepoVersion(48, "1.8"))
            val repository = StoreRepository(client, scope, { _, _, _ -> }) { installed }
            val tags = runBlocking {
                repository.refreshInstalled()
                repository.refresh(force = false)
                withTimeout(10_000) {
                    repository.catalog
                        .first { catalog -> catalog.modules.any { !it.releases.isNullOrEmpty() } }
                        .modules
                        .associate { module -> module.name to module.releases?.map { it.tagName } }
                }
            }
            assertEquals(listOf("51-2.1"), tags[name])
            // Both records arrive in the one pass that completes the catalogue: a record that
            // trails its entry is not laid over it.
            assertTrue("${tags[trailing]}", tags[trailing].isNullOrEmpty())
        } finally {
            scope.cancel()
        }
    }
}
