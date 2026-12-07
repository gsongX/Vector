package org.matrix.vector.daemon

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.matrix.vector.daemon.ipc.CliHandler

/**
 * `scope add|set|rm` with a non-numeric user part, driven through [CliHandler.execute] as the CLI
 * socket calls it. Kept apart from CliScopeTargetTest so that it uses no name the fix added.
 */
class CliScopeHandlerTest {
  // Through the handler the CLI socket calls: refused before any scope row is touched, so the
  // earlier, valid argument is not removed either.
  @Test
  fun removeWithABadUserFailsBeforeWriting() {
    val response =
        CliHandler.execute(
            CliRequest(
                "scope",
                "rm",
                listOf("com.example.module", "com.example.a", "com.example.b/abc"),
            ),
        )
    assertFalse(response.success)
    assertTrue(response.error.orEmpty(), response.error.orEmpty().contains("com.example.b/abc"))
  }

  // add and set are refused before the static-scope check and the database, for the same reason.
  @Test
  fun addAndSetWithABadUserFail() {
    for (action in listOf("add", "set")) {
      val response =
          CliHandler.execute(
              CliRequest("scope", action, listOf("com.example.module", "com.example.b/")),
          )
      assertFalse(action, response.success)
      assertTrue(response.error.orEmpty(), response.error.orEmpty().contains("com.example.b/"))
    }
  }
}
