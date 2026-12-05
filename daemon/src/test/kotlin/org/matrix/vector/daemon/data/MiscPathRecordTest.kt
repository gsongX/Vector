package org.matrix.vector.daemon.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The misc_path record uninstall.sh reads is written only when it does not already say the path.
 */
class MiscPathRecordTest {
  @get:Rule val dir = TemporaryFolder()

  private val path = "/data/misc/0123abcd-4567-89ab-cdef-0123456789ab"

  private fun record(content: String?): File =
      File(dir.root, "misc_path").apply { if (content != null) writeText(content) }

  @Test
  fun aRecordThatAlreadySaysThePathIsNotRewritten() {
    val file = record("$path\n").apply { setLastModified(1_000_000L) }
    recordMiscPath(file, path)

    assertEquals(1_000_000L, file.lastModified())
    assertEquals("$path\n", file.readText())
  }

  @Test
  fun aCutRecordIsWrittenAgain() {
    val file = record("/data/mi")
    recordMiscPath(file, path)

    assertEquals("$path\n", file.readText())
  }

  @Test
  fun aMissingRecordIsWritten() {
    val file = record(null)
    recordMiscPath(file, path)

    assertEquals("$path\n", file.readText())
  }
}
