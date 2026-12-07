package org.matrix.vector.daemon

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.matrix.vector.daemon.ipc.writeBackupAtomically

/** `db backup` must leave an earlier file at the target untouched when the new backup fails. */
class CliBackupWriteTest {
  @get:Rule val dir = TemporaryFolder()

  private fun failureOf(block: () -> Unit): Throwable? = runCatching(block).exceptionOrNull()

  @Test
  fun successReplacesTheEarlierBackup() {
    val target = File(dir.root, "vector.db").apply { writeText("earlier") }
    writeBackupAtomically(target) { staged ->
      assertFalse("staged file exists before the write", staged.exists())
      assertEquals(dir.root.absoluteFile, staged.absoluteFile.parentFile)
      staged.writeText("new")
    }
    assertEquals("new", target.readText())
    assertEquals(listOf("vector.db"), dir.root.list()!!.toList())
  }

  @Test
  fun failureKeepsTheEarlierBackup() {
    val target = File(dir.root, "vector.db").apply { writeText("earlier") }
    val error = failureOf {
      writeBackupAtomically(target) { staged ->
        staged.writeText("torn")
        throw IOException("disk full")
      }
    }
    assertTrue("no failure: $error", error is IOException)
    assertEquals("earlier", target.readText())
    assertEquals(listOf("vector.db"), dir.root.list()!!.toList())
  }

  @Test
  fun failureWithoutAnEarlierBackupLeavesNothing() {
    val target = File(dir.root, "vector.db")
    val error = failureOf {
      writeBackupAtomically(target) { staged ->
        staged.writeText("torn")
        throw IOException("disk full")
      }
    }
    assertTrue("no failure: $error", error is IOException)
    assertEquals(emptyList<String>(), dir.root.list()!!.toList())
  }
}
