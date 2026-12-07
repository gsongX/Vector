package org.matrix.vector.daemon

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.matrix.vector.daemon.ipc.CliHandler

/**
 * `db backup` driven through [CliHandler.execute] as the CLI socket calls it. The database cannot
 * open on the host, so the backup fails, which is the case under test: the earlier file at the
 * target must still be there. Kept apart from CliBackupWriteTest so that it uses no name the fix
 * added.
 */
class CliBackupHandlerTest {
  @get:Rule val dir = TemporaryFolder()

  @Test
  fun failedBackupKeepsTheEarlierFile() {
    val target = File(dir.root, "vector.db").apply { writeText("earlier") }
    val outcome = runCatching {
      CliHandler.execute(CliRequest("db", "backup", listOf(target.path)))
    }
    assertTrue("backup succeeded on the host: $outcome", outcome.getOrNull()?.success != true)
    assertEquals("earlier", target.readText())
    assertEquals(listOf("vector.db"), dir.root.list()!!.toList())
  }
}
