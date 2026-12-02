package org.matrix.vector.manager.data.repository

import android.content.Context
import android.content.pm.PackageInstaller
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.matrix.vector.ui.store.InstallStep
import org.matrix.vector.ui.store.forPage
import org.matrix.vector.ui.store.ReleaseAsset
import org.matrix.vector.manager.ipc.commitForResult
import org.matrix.vector.manager.ipc.requestReplaceExisting
import org.matrix.vector.manager.logW

/**
 * Downloads a release asset straight into a `PackageInstaller` session.
 *
 * **Straight into**, with no temporary file, and not as an optimisation. Parasitically the
 * manager's manifest is never installed, so it has no `ContentProvider` and therefore no
 * `FileProvider`; `ACTION_INSTALL_PACKAGE` with a `content://` URI is not available at all.
 * `PackageInstaller.Session.openWrite` is the one path that works identically in both modes, and it
 * needs no storage permission.
 *
 * **The consent story differs sharply between the two modes, and that is why the caller's own
 * dialog matters.** Parasitically the manager runs inside `com.android.shell`, which holds
 * `android.permission.INSTALL_PACKAGES` — so the commit below installs a third-party APK with no
 * system confirmation whatsoever. Standalone, the same code produces the usual
 * `REQUEST_INSTALL_PACKAGES` prompt. In the mode most people run, Vector's own confirmation is the
 * *only* consent gate there is, so it must name what is about to happen before anything is
 * downloaded. See ConfirmInstall, which asks the platform which of the two modes it is in.
 *
 * The session's package name is pinned to the catalogue entry's, and the platform fails an install
 * whose staged APKs are inconsistent with it. A module page therefore cannot install a package
 * other than the one it advertises.
 */
class ModuleInstaller(private val context: Context, private val client: OkHttpClient) {

    private val _state = MutableStateFlow<InstallStep>(InstallStep.Idle)
    val state: StateFlow<InstallStep> = _state.asStateFlow()

    /** Clears a finished result so the button returns to its resting state. */
    fun acknowledge() {
        _state.value = InstallStep.Idle
    }

    /**
     * Clears the step only when it is one of [packages]'s.
     *
     * For a caller that owns some installs but not the step: the update queue, whose dismissal must
     * not wipe a Store install's progress or result for a module outside its run.
     */
    fun acknowledge(packages: Collection<String>) {
        _state.update { step ->
            if (packages.any { step.forPage(it) != InstallStep.Idle }) InstallStep.Idle else step
        }
    }

    /**
     * One install at a time.
     *
     * [state] is a single value shared by both callers, the Store's install button and the update
     * queue (which also runs the package sheet's single update), and both start installs on the
     * application scope. Two installs running together wrote their progress over each other, so a
     * Done could be replaced by the other package's Downloading before anyone saw it. A second
     * install now waits for the first to finish and then runs as before; a wait on a mutex is
     * cancellable, so leaving or acknowledging the update queue still stops it.
     */
    private val installing = Mutex()

    /**
     * Fetches [asset] and installs it as [packageName].
     *
     * Returns true only when the platform reports the package installed. There is no resume: a
     * dropped connection costs the whole transfer, which is an acceptable trade for module APKs
     * (tens to a few hundred kilobytes) in exchange for never touching the filesystem.
     *
     * What became of it is recorded by the caller rather than here — see RepoRepository.readInstalled
     * and SettingsRepository.noteStoreInstall — because the version to record has to be read the way
     * the Store reads it, across every user, and this class talks to the platform rather than to the
     * daemon.
     */
    suspend fun install(packageName: String, asset: ReleaseAsset): Boolean =
        installing.withLock { _state.idleWhenCancelled { installNow(packageName, asset) } }

    private suspend fun installNow(packageName: String, asset: ReleaseAsset): Boolean =
        withContext(Dispatchers.IO) {
            val url = asset.downloadUrl
            // https only: from the shell identity this install needs no confirmation from the user.
            if (url == null || !url.startsWith("https://", ignoreCase = true) || !asset.isApk) {
                _state.value = InstallStep.Failed(packageName, null)
                return@withContext false
            }

            val packageInstaller = context.packageManager.packageInstaller
            var sessionId = -1
            var succeeded = false
            try {
                _state.value = InstallStep.Downloading(packageName, 0, asset.size)

                val params =
                    PackageInstaller.SessionParams(
                            PackageInstaller.SessionParams.MODE_FULL_INSTALL
                        )
                        .apply {
                            setAppPackageName(packageName)
                            if (asset.size > 0) setSize(asset.size)
                            requestReplaceExisting()
                        }
                sessionId = packageInstaller.createSession(params)

                packageInstaller.openSession(sessionId).use { session ->
                    stream(session, packageName, url, asset.size)
                    _state.value = InstallStep.Installing(packageName)
                    val result = commit(session, sessionId, packageName)
                    succeeded = result.first == PackageInstaller.STATUS_SUCCESS
                    if (!succeeded) {
                        logW(
                            "store: install of $packageName failed, status ${result.first}: " +
                                "${result.second}"
                        )
                    }
                    _state.value =
                        if (succeeded) InstallStep.Done(packageName)
                        else InstallStep.Failed(packageName, result.second)
                }
            } catch (e: Exception) {
                // The check in stream() cancels by throwing, and a cancelled transfer is not a
                // failed install: reporting it as one would put an error on a screen the reader
                // has already left, and would race the acknowledge() that cancelled it.
                if (e is CancellationException) throw e
                logW("store: install of $packageName failed", e)
                _state.value = InstallStep.Failed(packageName, e.message)
            } finally {
                // Without this, a cancelled download leaves a staged session behind — and staged
                // sessions accumulate, each holding the bytes written so far.
                if (!succeeded && sessionId != -1) {
                    runCatching { packageInstaller.abandonSession(sessionId) }
                }
            }
            succeeded
        }

    private suspend fun stream(
        session: PackageInstaller.Session,
        packageName: String,
        url: String,
        declaredSize: Long,
    ) {
        // noStore: an APK must not push the store catalogue and feeds out of the shared cache.
        val request = Request.Builder().url(url).cacheControl(CacheControl.Builder().noStore().build())
        // An https URL must stay https: a redirect to http would hand the APK to the network.
        val httpsOnly = client.newBuilder().followSslRedirects(false).build()
        httpsOnly.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            val body = response.body
            val total = body.contentLength().takeIf { it > 0 } ?: declaredSize

            session.openWrite(WRITE_NAME, 0, total).use { out ->
                body.byteStream().use { input ->
                    copyInChunks(input, out) { written ->
                        _state.value = InstallStep.Downloading(packageName, written, total)
                        if (total > 0) session.setStagingProgress(written.toFloat() / total)
                    }
                    out.flush()
                    session.fsync(out)
                }
            }
        }
    }

    /**
     * Commits the session and waits for the platform's verdict.
     *
     * @see commitForResult
     */
    private suspend fun commit(
        session: PackageInstaller.Session,
        sessionId: Int,
        packageName: String,
    ): Pair<Int, String?> =
        context.commitForResult(
            session,
            sessionId,
            promptFailure = "store: install prompt for $packageName could not be started",
        ) {
            _state.value = InstallStep.Confirming(packageName)
        }

    private companion object {
        const val WRITE_NAME = "module.apk"
    }
}

private const val CHUNK_BYTES = 64 * 1024
private const val PROGRESS_STEP_BYTES = 256L * 1024

/**
 * Runs [install], and when it is cancelled leaves the step at Idle.
 *
 * A cancelled install is neither a failure (see installNow) nor still under way. Its last step was
 * whatever it had published, typically a Downloading written for a chunk that a blocked read
 * returned after the cancel, or a Confirming; left in place, that step keeps every install button
 * disabled until the process ends. Called inside the install lock, so the step it clears is this
 * install's.
 */
internal suspend fun <T> MutableStateFlow<InstallStep>.idleWhenCancelled(
    install: suspend () -> T
): T =
    try {
        install()
    } catch (e: CancellationException) {
        value = InstallStep.Idle
        throw e
    }

/**
 * Copies [input] to [out], reporting the bytes written so far through [onProgress].
 *
 * Progress is reported per 256 KB and on a short read, not per chunk: at 64 KB a small module would
 * spend more time on binder calls to setStagingProgress and on recompositions than on the download
 * itself. The read is blocking, so cancellation is only observed between chunks; checking before
 * each read is what lets leaving the screen stop the transfer.
 */
internal suspend fun copyInChunks(
    input: InputStream,
    out: OutputStream,
    onProgress: (written: Long) -> Unit,
) {
    val buffer = ByteArray(CHUNK_BYTES)
    var written = 0L
    var reported = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = input.read(buffer)
        if (read < 0) break
        out.write(buffer, 0, read)
        written += read
        if (written - reported >= PROGRESS_STEP_BYTES || read < buffer.size) {
            reported = written
            onProgress(written)
        }
    }
}
