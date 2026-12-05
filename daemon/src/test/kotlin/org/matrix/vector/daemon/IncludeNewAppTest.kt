package org.matrix.vector.daemon

import org.junit.Assert.assertEquals
import org.junit.Test
import org.matrix.vector.ipc.ScopeEntry

/**
 * "Add new apps automatically" grows a module's scope and leaves its switch where the user put it.
 */
class IncludeNewAppTest {
  /** The module table as setModuleScope writes it: the scope replaced, the module on if asked. */
  private class Table(vararg on: String) {
    val enabled = on.toMutableSet()
    val scopes = mutableMapOf<String, List<Pair<String, Int>>>()

    fun scopeOf(module: String): MutableList<ScopeEntry> =
        scopes[module]
            .orEmpty()
            .map { (pkg, user) ->
              ScopeEntry().apply {
                packageName = pkg
                userId = user
              }
            }
            .toMutableList()

    fun write(module: String, scope: MutableList<ScopeEntry>, enable: Boolean): Boolean {
      if (enable) enabled += module
      scopes[module] = scope.map { it.packageName to it.userId }
      return true
    }
  }

  @Test
  fun aModuleTheUserTurnedOffGetsTheAppAndStaysOff() {
    val table = Table().apply { scopes["off.module"] = listOf("com.example.old" to 0) }
    val failed =
        includeNewApp(listOf("off.module"), "com.example.new", 10, table::scopeOf, table::write)

    assertEquals(emptyList<String>(), failed)
    assertEquals(emptySet<String>(), table.enabled)
    assertEquals(
        listOf("com.example.old" to 0, "com.example.new" to 10),
        table.scopes["off.module"],
    )
  }

  @Test
  fun aModuleThatIsOnGetsTheAppAndStaysOn() {
    val table = Table("on.module")
    includeNewApp(listOf("on.module"), "com.example.new", 0, table::scopeOf, table::write)

    assertEquals(setOf("on.module"), table.enabled)
    assertEquals(listOf("com.example.new" to 0), table.scopes["on.module"])
  }

  @Test
  fun aWriteThatFailsIsNamed() {
    val failed =
        includeNewApp(listOf("a", "b"), "com.example.new", 0, { mutableListOf() }) { module, _, _ ->
          module == "a"
        }
    assertEquals(listOf("b"), failed)
  }
}
