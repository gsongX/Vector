package org.matrix.vector.daemon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.matrix.vector.daemon.ipc.scopeRemoval

/** `scope rm` must fail, naming the apps, when any of them was not removed. */
class CliScopeRemovalTest {
  private val module = "com.example.module"

  private fun failureOf(block: () -> Unit): Throwable? = runCatching(block).exceptionOrNull()

  @Test
  fun everyRemovedKeepsTheSuccessText() {
    val calls = mutableListOf<Pair<String, Int>>()
    val text =
        scopeRemoval(module, listOf("com.example.a", "com.example.b/10")) { pkg, user ->
          calls.add(pkg to user)
          true
        }
    assertEquals("Successfully removed 2 apps from $module scope.", text)
    assertEquals(listOf("com.example.a" to 0, "com.example.b" to 10), calls)
  }

  @Test
  fun partialFailureNamesTheAppsNotRemoved() {
    val calls = mutableListOf<String>()
    val error = failureOf {
      scopeRemoval(module, listOf("com.example.a", "com.example.b/10", "com.example.c")) { pkg, _ ->
        calls.add(pkg)
        pkg == "com.example.c"
      }
    }
    assertTrue("no failure: $error", error is IllegalStateException)
    assertEquals(
        "Removed 1 of 3 apps from $module scope; not removed: com.example.a, com.example.b/10",
        error!!.message,
    )
    assertEquals(listOf("com.example.a", "com.example.b", "com.example.c"), calls)
  }

  @Test
  fun noneRemovedNamesEveryApp() {
    val error = failureOf {
      scopeRemoval(module, listOf("com.example.a", "com.example.b")) { _, _ -> false }
    }
    assertTrue("no failure: $error", error is IllegalStateException)
    assertEquals(
        "Removed 0 of 2 apps from $module scope; not removed: com.example.a, com.example.b",
        error!!.message,
    )
  }

  @Test
  fun repeatedTargetIsRemovedOnceAndNotReported() {
    val calls = mutableListOf<Pair<String, Int>>()
    val text =
        scopeRemoval(module, listOf("com.example.a", "com.example.a/0", "system", "system/10")) {
            pkg,
            user ->
          calls.add(pkg to user)
          true
        }
    assertEquals("Successfully removed 2 apps from $module scope.", text)
    assertEquals(listOf("com.example.a" to 0, "system" to 0), calls)
  }

  @Test
  fun badArgumentRemovesNothing() {
    var called = false
    val error = failureOf {
      scopeRemoval(module, listOf("com.example.a", "com.example.b/x")) { _, _ ->
        called = true
        true
      }
    }
    assertTrue("no failure: $error", error is IllegalArgumentException)
    assertEquals(false, called)
  }
}
