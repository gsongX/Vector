package org.matrix.vector.daemon

import com.google.gson.GsonBuilder
import com.google.gson.ToNumberPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

/** `modules enable` and `modules disable` exit 1 when a package is listed under "Failed". */
class ModuleBatchExitCodeTest {
  // The client's own parsing, so the data arrives as the map and list types gson makes of it.
  private val gson =
      GsonBuilder()
          .setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
          .setNumberToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
          .create()

  private fun received(data: Any?, success: Boolean = true, error: String? = null): CliResponse =
      gson.fromJson(gson.toJson(CliResponse(success, data, error)), CliResponse::class.java)

  @Test
  fun aFailedPackageExitsOne() {
    val res = received(mapOf("Enabled" to listOf("a.module"), "Failed" to listOf("b.module")))
    assertEquals(1, moduleBatchExitCode(0, res))
  }

  @Test
  fun noFailedPackageExitsZero() {
    val res = received(mapOf("Disabled" to listOf("a.module"), "Failed" to emptyList<String>()))
    assertEquals(0, moduleBatchExitCode(0, res))
  }

  @Test
  fun aFailedResponseKeepsItsCode() {
    val res = received(null, success = false, error = "No packages provided to enable.")
    assertEquals(1, moduleBatchExitCode(1, res))
  }

  @Test
  fun noFailedKeyExitsZero() {
    assertEquals(0, moduleBatchExitCode(0, received(mapOf("Enabled" to listOf("a.module")))))
  }
}
