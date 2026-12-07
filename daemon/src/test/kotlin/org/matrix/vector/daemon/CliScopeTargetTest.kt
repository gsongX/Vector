package org.matrix.vector.daemon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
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
}
