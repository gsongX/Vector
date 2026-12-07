package org.matrix.vector.daemon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.matrix.vector.daemon.ipc.CliHandler
import org.matrix.vector.daemon.ipc.scopeTargetOf

/** `scope add|set|rm` must refuse a `pkg/user_id` whose user part is not a number. */
class CliScopeTargetTest {
  @Test
  fun plainPackageIsUserZero() {
    assertEquals("com.example.app" to 0, scopeTargetOf("com.example.app"))
  }

  @Test
  fun numericUserIsKept() {
    assertEquals("com.example.app" to 10, scopeTargetOf("com.example.app/10"))
  }

  @Test
  fun nonNumericUserIsRefused() {
    for (arg in listOf("com.example.app/abc", "com.example.app/", "com.example.app/10/x")) {
      val error = runCatching { scopeTargetOf(arg) }.exceptionOrNull()
      assertTrue("$arg was accepted", error is IllegalArgumentException)
    }
  }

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
            )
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
              CliRequest("scope", action, listOf("com.example.module", "com.example.b/"))
          )
      assertFalse(action, response.success)
      assertTrue(response.error.orEmpty(), response.error.orEmpty().contains("com.example.b/"))
    }
  }
}
