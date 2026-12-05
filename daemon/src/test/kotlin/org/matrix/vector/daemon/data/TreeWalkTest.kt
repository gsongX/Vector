package org.matrix.vector.daemon.data

import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The daemon's tree walks over an in-memory file system whose writer swaps an entry for a link
 * between the walk's look at it and its use of it.
 *
 * [Handles] binds the walks the way ProcFdTree does: an opened entry stays the entry that was
 * opened, whatever happens to its name.
 */
class TreeWalkTest {

  private sealed class Node {
    var owner = 0
    var mode = "700".toInt(8)
    var label = "unlabeled"
    var links = 1L
  }

  private class Dir : Node() {
    val children = LinkedHashMap<String, Node>()
  }

  private class Data(val text: String) : Node()

  private class Link(val target: String) : Node()

  private class Fifo : Node()

  private class Fs {
    val top = Dir()

    fun resolve(path: String, followLast: Boolean): Node? {
      var node: Node = top
      val names = path.split('/').filter { it.isNotEmpty() }
      for ((i, name) in names.withIndex()) {
        node = (node as? Dir)?.children?.get(name) ?: return null
        if (node is Link && (followLast || i < names.size - 1)) {
          node = resolve(node.target, true) ?: return null
        }
      }
      return node
    }

    fun dir(path: String): Dir = resolve(path, true) as Dir

    fun put(path: String, node: Node): Node {
      dir(path.substringBeforeLast('/')).children[path.substringAfterLast('/')] = node
      return node
    }

    /** What the tree's writer can do to a file it can name: give it a second name, [path]. */
    fun hardLink(existing: String, path: String) {
      val node = resolve(existing, false)!!
      node.links++
      put(path, node)
    }

    /**
     * What the tree's writer does: moves [path] aside and leaves a link to [target] in its place.
     */
    fun swap(path: String, target: String = "/outside") {
      val parent = dir(path.substringBeforeLast('/'))
      val name = path.substringAfterLast('/')
      parent.children["$name.old"] = parent.children.getValue(name)
      parent.children[name] = Link(target)
    }
  }

  /** Runs [action] once, just before the walk's [op] on the entry named [name]. */
  private class Swap(val op: String, val name: String, val action: () -> Unit) {
    var done = false

    fun before(op: String, name: String) {
      if (!done && op == this.op && name == this.name) {
        done = true
        action()
      }
    }
  }

  private class Handle(val node: Node, val name: String)

  private class Handles(private val fs: Fs, private val swap: Swap?) : TreeOps<Handle> {
    private fun before(op: String, entry: Handle) = swap?.before(op, entry.name)

    override fun openRoot(path: String) =
        fs.resolve(path, followLast = false)?.let { Handle(it, path.substringAfterLast('/')) }

    override fun openChild(dir: Handle, name: String): Handle? {
      swap?.before("open", name)
      return (dir.node as Dir).children[name]?.let { Handle(it, name) }
    }

    override fun kind(entry: Handle) =
        when (entry.node) {
          is Dir -> TreeOps.Kind.DIRECTORY
          is Data -> TreeOps.Kind.FILE
          is Link -> TreeOps.Kind.LINK
          is Fifo -> TreeOps.Kind.OTHER
        }

    /**
     * A directory's count as the kernel keeps it: its name, its own "." and each subdirectory's
     * "..", so never 1. Another node counts its names.
     */
    override fun links(entry: Handle) =
        entry.node.let { node ->
          if (node is Dir) 2L + node.children.values.count { it is Dir } else node.links
        }

    override fun list(dir: Handle): List<String> {
      before("list", dir)
      return (dir.node as Dir).children.keys.toList()
    }

    override fun chown(entry: Handle, uid: Int) {
      before("chown", entry)
      entry.node.owner = uid
    }

    override fun chmod(entry: Handle, mode: Int) {
      before("chmod", entry)
      entry.node.mode = mode
    }

    override fun relabel(entry: Handle, context: String) {
      before("relabel", entry)
      entry.node.label = context
    }

    override fun read(file: Handle): InputStream {
      before("read", file)
      return (file.node as Data).text.byteInputStream()
    }

    override fun close(entry: Handle) {}
  }

  private val uid = 10_123
  private val context = "u:object_r:xposed_data:s0"

  /** /data/prefs/pkg as a module leaves it, and /outside, which the module must not reach. */
  private fun tree(): Fs {
    val fs = Fs()
    fs.put("/data", Dir())
    fs.put("/data/prefs", Dir())
    fs.put("/data/prefs/pkg", Dir())
    fs.put("/data/prefs/pkg/sub", Dir())
    fs.put("/data/prefs/pkg/sub/f", Data("prefs"))
    fs.put("/data/prefs/pkg/a", Data("more prefs"))
    fs.put("/data/prefs/pkg/pipe", Fifo())
    fs.put("/data/prefs/pkg/l", Link("/outside"))
    fs.put("/outside", Dir())
    fs.put("/outside/secret", Data("secret")).label = "system"
    return fs
  }

  private fun Fs.assertOutsideUntouched() {
    for (node in listOf(dir("/outside"), resolve("/outside/secret", false)!!)) {
      assertEquals(0, node.owner)
      assertEquals("700".toInt(8), node.mode)
    }
    assertEquals("unlabeled", dir("/outside").label)
    assertEquals("system", resolve("/outside/secret", false)!!.label)
  }

  private fun Fs.ownPrefs(swap: Swap? = null) {
    val ops = Handles(this, swap)
    ops.ownPrefsTree(ops.openRoot("/data/prefs/pkg")!!, uid)
  }

  private fun Fs.relabel(swap: Swap? = null) {
    val ops = Handles(this, swap)
    ops.relabelTree(ops.openRoot("/data/prefs/pkg")!!, context) { _, e -> throw e }
  }

  private fun Fs.share(swap: Swap? = null) {
    val ops = Handles(this, swap)
    ops.shareTree(ops.openRoot("/data/prefs/pkg")!!, context, uid) { _, e -> throw e }
  }

  private fun Fs.export(swap: Swap? = null): Map<String, String> {
    val ops = Handles(this, swap)
    val out = LinkedHashMap<String, String>()
    ops.exportTree(ops.openRoot("/data/prefs/pkg")!!) { relative, read ->
      out[relative] = read().readBytes().decodeToString()
    }
    return out
  }

  @Test
  fun aModulesPrefsGetTheirOwnerAndModes() {
    val fs = tree()
    fs.ownPrefs()

    val expected =
        mapOf(
            "/data/prefs/pkg" to "755",
            "/data/prefs/pkg/sub" to "711",
            "/data/prefs/pkg/sub/f" to "744",
            "/data/prefs/pkg/a" to "744",
            "/data/prefs/pkg/pipe" to "744",
        )
    for ((path, mode) in expected) {
      val node = fs.resolve(path, false)!!
      assertEquals(path, uid, node.owner)
      assertEquals(path, mode.toInt(8), node.mode)
    }
    assertEquals(0, fs.resolve("/data/prefs/pkg/l", false)!!.owner)
    fs.assertOutsideUntouched()
  }

  @Test
  fun everyEntryButALinkIsLabelledAndShared() {
    val fs = tree()
    fs.share()

    for (path in listOf("", "/sub", "/sub/f", "/a", "/pipe")) {
      val node = fs.resolve("/data/prefs/pkg$path", false)!!
      assertEquals(path, context, node.label)
      assertEquals(path, uid, node.owner)
    }
    assertEquals("unlabeled", fs.resolve("/data/prefs/pkg/l", false)!!.label)
    fs.assertOutsideUntouched()
  }

  @Test
  fun aDirectorySwappedBeforeItsChmodKeepsTheWalkInTheTree() {
    val fs = tree()
    fs.ownPrefs(Swap("chmod", "sub") { fs.swap("/data/prefs/pkg/sub") })

    fs.assertOutsideUntouched()
    assertEquals("711".toInt(8), fs.resolve("/data/prefs/pkg/sub.old", false)!!.mode)
    assertEquals(uid, fs.resolve("/data/prefs/pkg/sub.old/f", false)!!.owner)
  }

  @Test
  fun aDirectorySwappedBeforeItIsListedKeepsTheWalkInTheTree() {
    val fs = tree()
    fs.ownPrefs(Swap("list", "sub") { fs.swap("/data/prefs/pkg/sub") })

    fs.assertOutsideUntouched()
    assertEquals(uid, fs.resolve("/data/prefs/pkg/sub.old/f", false)!!.owner)
  }

  @Test
  fun aDirectorySwappedBeforeItsLabelKeepsTheRelabelInTheTree() {
    val fs = tree()
    fs.relabel(Swap("relabel", "sub") { fs.swap("/data/prefs/pkg/sub") })

    fs.assertOutsideUntouched()
    assertEquals(context, fs.resolve("/data/prefs/pkg/sub.old/f", false)!!.label)
  }

  @Test
  fun aDirectorySwappedBeforeItsChownKeepsTheShareInTheTree() {
    val fs = tree()
    fs.share(Swap("chown", "sub") { fs.swap("/data/prefs/pkg/sub") })

    fs.assertOutsideUntouched()
    assertEquals(uid, fs.resolve("/data/prefs/pkg/sub.old/f", false)!!.owner)
  }

  @Test
  fun aFileSwappedBeforeItIsReadExportsWhatWasChecked() {
    val fs = tree()
    val exported =
        fs.export(Swap("read", "f") { fs.swap("/data/prefs/pkg/sub/f", "/outside/secret") })

    assertEquals(mapOf("sub/f" to "prefs", "a" to "more prefs"), exported)
  }

  @Test
  fun aTreeOpensFromItsAnchorDown() {
    val fs = tree()
    val ops = Handles(fs, null)
    val exported = LinkedHashMap<String, String>()
    ops.exportTree(ops.openBelow("/data", "prefs", "pkg")!!) { relative, read ->
      exported[relative] = read().readBytes().decodeToString()
    }

    assertEquals(mapOf("sub/f" to "prefs", "a" to "more prefs"), exported)
  }

  /** /data/prefs/pkg/sub/hard: a second name the module gave /outside/secret. */
  private fun hardLinked(): Fs =
      tree().apply { hardLink("/outside/secret", "/data/prefs/pkg/sub/hard") }

  @Test
  fun aHardLinkedFileIsNotHandedToTheModule() {
    val fs = hardLinked()
    fs.ownPrefs()

    fs.assertOutsideUntouched()
    assertEquals(uid, fs.resolve("/data/prefs/pkg/sub/f", false)!!.owner)
  }

  @Test
  fun aHardLinkedFileIsNotRelabelled() {
    val fs = hardLinked()
    fs.relabel()

    fs.assertOutsideUntouched()
    assertEquals(context, fs.resolve("/data/prefs/pkg/sub/f", false)!!.label)
  }

  @Test
  fun aHardLinkedFileIsNotShared() {
    val fs = hardLinked()
    fs.share()

    fs.assertOutsideUntouched()
    assertEquals(uid, fs.resolve("/data/prefs/pkg/sub/f", false)!!.owner)
  }

  @Test
  fun aHardLinkedFileIsNotExported() {
    assertEquals(mapOf("sub/f" to "prefs", "a" to "more prefs"), hardLinked().export())
  }

  @Test
  fun aHardLinkedFifoIsNotHandedToTheModule() {
    val fs = tree()
    val fifo = fs.put("/outside/fifo", Fifo())
    fs.hardLink("/outside/fifo", "/data/prefs/pkg/sub/fifo")
    fs.ownPrefs()

    assertEquals(0, fifo.owner)
    assertEquals("700".toInt(8), fifo.mode)
    assertEquals(uid, fs.resolve("/data/prefs/pkg/pipe", false)!!.owner)
  }

  @Test
  fun aRootThatIsAFileExportsNothing() {
    val fs = tree()
    val ops = Handles(fs, null)
    val exported = LinkedHashMap<String, String>()
    ops.exportTree(ops.openRoot("/data/prefs/pkg/a")!!) { relative, read ->
      exported[relative] = read().readBytes().decodeToString()
    }

    assertEquals(emptyMap<String, String>(), exported)
  }

  @Test
  fun aLinkAboveTheTreeIsNotFollowed() {
    val fs = tree()
    fs.swap("/data/prefs")
    fs.put("/outside/pkg", Dir())
    val ops = Handles(fs, null)

    assertEquals(null, ops.openBelow("/data", "prefs", "pkg"))
  }
}
