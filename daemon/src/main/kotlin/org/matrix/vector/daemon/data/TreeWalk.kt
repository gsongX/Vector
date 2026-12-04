package org.matrix.vector.daemon.data

import android.os.ParcelFileDescriptor
import android.os.SELinux
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

/**
 * A directory tree as the daemon walks it: entry by entry, each opened once and used by handle.
 *
 * The trees the daemon relabels, chowns, chmods or reads as root have other writers: a module app
 * owns its prefs directory, the shell owns its cache, apps own their crash directories. A path
 * checked and then used names whatever is at that path at the time of use, so a writer that swaps
 * an entry for a link between the two hands root's operation to the link's target. Here an entry is
 * opened relative to its parent's handle without following a link at its last component, its type
 * is read from what was opened, and every operation is applied to that handle.
 */
internal interface TreeOps<H> {
  enum class Kind {
    DIRECTORY,
    FILE,
    LINK,
    OTHER,
  }

  /** Opens [path], following links in every component but the last; null when it is absent. */
  fun openRoot(path: String): H?

  /** Opens [name] inside [dir] without following a link; null when it is absent. */
  fun openChild(dir: H, name: String): H?

  fun kind(entry: H): Kind

  /** How many names [entry] has (its link count). */
  fun links(entry: H): Long

  fun list(dir: H): List<String>

  fun chown(entry: H, uid: Int)

  fun chmod(entry: H, mode: Int)

  fun relabel(entry: H, context: String)

  fun read(file: H): InputStream

  fun close(entry: H)
}

/**
 * Opens [anchor], then each of [below] inside the one before it.
 *
 * For a root whose own ancestors have another writer: the anchor is the deepest directory only root
 * or the system can change, and nothing under it is followed if it is a link.
 */
internal fun <H> TreeOps<H>.openBelow(anchor: String, vararg below: String): H? {
  var entry = openRoot(anchor) ?: return null
  for (name in below) {
    val child =
        try {
          if (kind(entry) == TreeOps.Kind.DIRECTORY) openChild(entry, name) else null
        } finally {
          close(entry)
        }
    entry = child ?: return null
  }
  return entry
}

/**
 * Visits [root] and everything under it, parents before children, links not at all, and no entry
 * that is not a directory but has another name (a hard link).
 *
 * The hard link is the link [TreeOps.openChild] cannot refuse: the tree's writer can give a file it
 * does not own, but can name, a second name inside the tree (where the kernel leaves
 * fs.protected_hardlinks off, its default), and a chown, chmod, relabel or read of that name is one
 * of the other file. A directory cannot be hard-linked.
 *
 * [visit] gets each entry with its type and its path relative to the root ("" for the root). A
 * directory that cannot be listed and an entry that cannot be opened go to [onError], and the walk
 * carries on with the next one unless [onError] throws. [root] is closed when the walk ends.
 */
internal fun <H> TreeOps<H>.walk(
    root: H,
    onError: (relative: String, Throwable) -> Unit,
    visit: (entry: H, kind: TreeOps.Kind, relative: String) -> Unit,
) {
  fun descend(entry: H, relative: String) {
    val kind = kind(entry)
    if (kind == TreeOps.Kind.LINK) return
    if (kind != TreeOps.Kind.DIRECTORY && links(entry) > 1) return
    visit(entry, kind, relative)
    if (kind != TreeOps.Kind.DIRECTORY) return
    val names =
        try {
          list(entry)
        } catch (e: Exception) {
          onError(relative, e)
          return
        }
    for (name in names) {
      val path = if (relative.isEmpty()) name else "$relative/$name"
      val child =
          try {
            openChild(entry, name)
          } catch (e: Exception) {
            onError(path, e)
            null
          } ?: continue
      try {
        descend(child, path)
      } finally {
        close(child)
      }
    }
  }
  try {
    descend(root, "")
  } finally {
    close(root)
  }
}

/**
 * Labels [root] and everything under it with [context].
 *
 * A label that does not take is passed over, and the walk goes on into the entry.
 */
internal fun <H> TreeOps<H>.relabelTree(
    root: H,
    context: String,
    onError: (relative: String, Throwable) -> Unit,
) = walk(root, onError) { entry, _, _ -> runCatching { relabel(entry, context) } }

/** Labels [root] and everything under it with [context] and hands it to [uid]. */
internal fun <H> TreeOps<H>.shareTree(
    root: H,
    context: String,
    uid: Int,
    onError: (relative: String, Throwable) -> Unit,
) =
    walk(root, onError) { entry, _, relative ->
      runCatching { relabel(entry, context) }
      runCatching { chown(entry, uid) }.onFailure { onError(relative, it) }
    }

/**
 * Hands a module's prefs directory [root] to [uid]: the root world-readable (755) so the module can
 * watch it, directories below it searchable only (711), everything else 744. Any failure ends the
 * walk by throwing.
 */
internal fun <H> TreeOps<H>.ownPrefsTree(root: H, uid: Int) =
    walk(root, { _, e -> throw e }) { entry, kind, relative ->
      chown(entry, uid)
      val mode =
          when {
            relative.isEmpty() -> "755".toInt(8)
            kind == TreeOps.Kind.DIRECTORY -> "711".toInt(8)
            else -> "744".toInt(8)
          }
      chmod(entry, mode)
    }

/**
 * Every regular file under the directory [root], read by handle and named by its path relative to
 * [root]. A root that is not a directory exports nothing.
 */
internal fun <H> TreeOps<H>.exportTree(
    root: H,
    add: (relative: String, read: () -> InputStream) -> Unit,
) {
  if (kind(root) != TreeOps.Kind.DIRECTORY) {
    close(root)
    return
  }
  walk(root, { _, _ -> }) { entry, kind, relative ->
    if (kind == TreeOps.Kind.FILE) add(relative) { read(entry) }
  }
}

/** The daemon's [TreeOps]: `O_PATH` descriptors, used through their `/proc/self/fd` links. */
internal object ProcFdTree : TreeOps<ParcelFileDescriptor> {
  /**
   * `O_PATH`, which android.system.OsConstants does not publish. The value is the kernel's generic
   * one, and none of the four Android ABIs overrides it (the NDK's asm/fcntl.h for arm and arm64
   * redefines O_DIRECTORY, O_NOFOLLOW, O_DIRECT and O_LARGEFILE, not O_PATH).
   *
   * Opened this way an entry is only named, never opened for I/O: a FIFO an app left in its tree
   * does not block root, a socket can still be relabelled, and a link opens as itself rather than
   * failing, so it is told apart by its type. fchown and fchmod refuse such a descriptor, which is
   * why every operation below goes through `/proc/self/fd/N`: the kernel resolves that link to the
   * open file itself, not to a path.
   */
  private const val O_PATH = 0x200000

  private val ParcelFileDescriptor.proc: String
    get() = "/proc/self/fd/$fd"

  private fun open(path: String): ParcelFileDescriptor? {
    val fd =
        try {
          Os.open(path, O_PATH or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC, 0)
        } catch (e: ErrnoException) {
          if (e.errno == OsConstants.ENOENT) return null
          throw e
        }
    try {
      return ParcelFileDescriptor.dup(fd)
    } finally {
      Os.close(fd)
    }
  }

  override fun openRoot(path: String) = open(path)

  override fun openChild(dir: ParcelFileDescriptor, name: String) = open("${dir.proc}/$name")

  override fun kind(entry: ParcelFileDescriptor): TreeOps.Kind {
    val mode = Os.fstat(entry.fileDescriptor).st_mode
    return when {
      OsConstants.S_ISLNK(mode) -> TreeOps.Kind.LINK
      OsConstants.S_ISDIR(mode) -> TreeOps.Kind.DIRECTORY
      OsConstants.S_ISREG(mode) -> TreeOps.Kind.FILE
      else -> TreeOps.Kind.OTHER
    }
  }

  override fun links(entry: ParcelFileDescriptor): Long = Os.fstat(entry.fileDescriptor).st_nlink

  override fun list(dir: ParcelFileDescriptor): List<String> =
      File(dir.proc).list()?.toList() ?: throw IOException("cannot list ${dir.proc}")

  override fun chown(entry: ParcelFileDescriptor, uid: Int) = Os.chown(entry.proc, uid, uid)

  override fun chmod(entry: ParcelFileDescriptor, mode: Int) = Os.chmod(entry.proc, mode)

  /**
   * SELinux.setFileContext is setfilecon, which follows a link: given the `/proc/self/fd` link it
   * labels the opened entry. A label that does not take returns false, as it always did.
   */
  override fun relabel(entry: ParcelFileDescriptor, context: String) {
    SELinux.setFileContext(entry.proc, context)
  }

  override fun read(file: ParcelFileDescriptor): InputStream = FileInputStream(file.proc)

  override fun close(entry: ParcelFileDescriptor) {
    runCatching { entry.close() }
  }
}
