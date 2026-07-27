package org.matrix.vector.daemon.env

import android.annotation.SuppressLint
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SELinux
import android.os.SystemProperties
import android.system.Os
import android.util.Log
import java.io.File
import java.io.FileDescriptor
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import org.matrix.vector.daemon.data.FileSystem

private const val TAG = "VectorLogcat"
private const val FD_MODE =
    ParcelFileDescriptor.MODE_WRITE_ONLY or
        ParcelFileDescriptor.MODE_CREATE or
        ParcelFileDescriptor.MODE_TRUNCATE or
        ParcelFileDescriptor.MODE_APPEND

object LogcatMonitor {
  // The descriptors the native reader writes to, by number. Set on the reader's thread and read on
  // binder threads. The reader closes the old one after refreshFd returns, so these numbers are
  // not safe to reopen: a number can already belong to another file by the time it is used.
  @Volatile private var modulesFd = -1
  @Volatile private var verboseFd = -1

  // Our own duplicates of the same two files, which only this class closes, under [ownLock]. The
  // live log is reopened through these, so the number cannot be reused while it is being opened.
  private val ownLock = Any()
  private var modulesOwn: ParcelFileDescriptor? = null
  private var verboseOwn: ParcelFileDescriptor? = null
  @Volatile private var isRunning = false

  private external fun runLogcat()

  // Thread-safe LRU implementation for log files
  private class ThreadSafeLRU(private val maxEntries: Int = 10) {
    private val map = LinkedHashMap<File, Unit>(maxEntries, 1f, false)

    @Synchronized
    fun add(file: File) {
      map[file] = Unit
      if (map.size > maxEntries) {
        val eldest = map.keys.first()
        // Dropped even when the delete fails (a file already removed, for one): kept, it would
        // stay first for good and no later file would ever be pruned.
        map.remove(eldest)
        eldest.delete()
      }
    }
  }

  private val moduleLogs = ThreadSafeLRU()
  private val verboseLogs = ThreadSafeLRU()

  init {
    loadNativeLibrary() // still needed by ObfuscationManager / Dex2OatServer JNI

    // Meizu log_reject_level workaround
    if (SystemProperties.getInt("persist.sys.log_reject_level", 0) > 0) {
      SystemProperties.set("persist.sys.log_reject_level", "0")
    }

    // Vector: log dir rotation and props/dmesg dumping disabled
  }

  @SuppressLint("UnsafeDynamicallyLoadedCode")
  private fun loadNativeLibrary() {
    val classPath = System.getProperty("java.class.path", "")
    val abi =
        if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS[0] else Build.SUPPORTED_32_BIT_ABIS[0]
    System.load("$classPath!/lib/$abi/${System.mapLibraryName("daemon")}")
  }

  // Vector: dumpPropsAndDmesg() removed - no longer called, no props.txt/kmsg.log written

  fun start() {
    // Vector: logcat capture daemon disabled, never spawns runLogcat()
  }

  /** The live log part, opened for reading, or null when there is none. */
  fun openLog(verbose: Boolean): ParcelFileDescriptor? =
      synchronized(ownLock) {
        val own = (if (verbose) verboseOwn else modulesOwn) ?: return null
        ParcelFileDescriptor.open(
            File("/proc/self/fd/${own.fd}"), ParcelFileDescriptor.MODE_READ_ONLY)
      }

  private fun replaceOwn(isVerboseLog: Boolean, own: ParcelFileDescriptor?) {
    synchronized(ownLock) {
      val old = if (isVerboseLog) verboseOwn else modulesOwn
      if (isVerboseLog) verboseOwn = own else modulesOwn = own
      runCatching { old?.close() }
    }
  }

  private fun fdToPath(fd: Int) = if (fd == -1) null else Paths.get("/proc/self/fd", fd.toString())

  /** Resurrects deleted log files from /proc/self/fd if an external process deletes them. */
  private fun checkFd(fd: Int) {
    if (fd == -1) return
    runCatching {
          val jfd = FileDescriptor()
          jfd.javaClass
              .getDeclaredMethod("setInt\$", Int::class.java)
              .apply { isAccessible = true }
              .invoke(jfd, fd)
          val stat = Os.fstat(jfd)

          // st_nlink == 0 means the file was deleted but the FD is still held open
          if (stat.st_nlink == 0L) {
            val file = Files.readSymbolicLink(fdToPath(fd)!!)
            val parent = file.parent
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) {
              if (FileSystem.chattr0(parent)) Files.deleteIfExists(parent)
            }
            val name = file.fileName.toString()
            val originName = name.substring(0, name.lastIndexOf(' '))
            Files.copy(file, parent.resolve(originName))
          }
        }
        .onFailure { Log.w(TAG, "checkFd failed for $fd", it) }
  }

  fun startVerbose() {}

  fun stopVerbose() {}

  fun refresh(isVerboseLog: Boolean) {}

  fun checkLogFile() {}

  @Suppress("unused") // Called via JNI
  private fun refreshFd(isVerboseLog: Boolean): Int {
    return runCatching {
          val logFile =
              if (isVerboseLog) {
                checkFd(verboseFd)
                val f = FileSystem.getNewVerboseLogPath()
                verboseLogs.add(f)
                f
              } else {
                checkFd(modulesFd)
                val f = FileSystem.getNewModulesLogPath()
                moduleLogs.add(f)
                f
              }

          Log.i(TAG, "New log file: $logFile")
          FileSystem.chattr0(logFile.toPath().parent)
          val pfd = ParcelFileDescriptor.open(logFile, FD_MODE)
          replaceOwn(isVerboseLog, runCatching { pfd.dup() }.getOrNull())
          val fd = pfd.detachFd()

          if (isVerboseLog) verboseFd = fd else modulesFd = fd
          fd
        }
        .onFailure {
          replaceOwn(isVerboseLog, null)
          if (isVerboseLog) verboseFd = -1 else modulesFd = -1
          Log.w(TAG, "refreshFd failed", it)
        }
        .getOrDefault(-1)
  }
}
