package org.matrix.vector.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [rememberQueryFieldState] hosted in a bare composition (no UI nodes), driven frame by frame. The
 * caller in each case keeps its query in snapshot state, as the screens' ViewModels do.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QueryFieldStateTest {

    private object NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}

        override fun insertBottomUp(index: Int, instance: Unit) {}

        override fun remove(index: Int, count: Int) {}

        override fun move(from: Int, to: Int, count: Int) {}

        override fun onClear() {}
    }

    private class Host(private val scope: TestScope) {
        val clock = BroadcastFrameClock()
        val recomposer = Recomposer(scope.backgroundScope.coroutineContext + clock)
        val composition = Composition(NoNodes, recomposer)

        init {
            scope.backgroundScope.launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        }

        fun settle() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                clock.sendFrame(0L)
                scope.runCurrent()
            }
        }

        fun close() {
            composition.dispose()
            recomposer.cancel()
        }
    }

    @Test
    fun anEditBackToTheStartingTextReachesTheCaller() = runTest {
        val host = Host(this)
        var query by mutableStateOf("")
        val received = mutableListOf<String>()
        lateinit var field: TextFieldState
        host.composition.setContent {
            field =
                rememberQueryFieldState(query) {
                    received += it
                    query = it
                }
        }
        host.settle()

        field.setTextAndPlaceCursorAtEnd("xposed")
        host.settle()
        field.clearText()
        host.settle()

        assertEquals(listOf("xposed", ""), received)
        assertEquals("", query)
        host.close()
    }

    @Test
    fun anEditAfterTheCallerSwitchedTabsReachesTheNewTab() = runTest {
        val host = Host(this)
        val queries = mutableStateMapOf("modules" to "", "verbose" to "")
        var tab by mutableStateOf("modules")
        lateinit var field: TextFieldState
        host.composition.setContent {
            val shown = tab
            field = rememberQueryFieldState(queries.getValue(shown)) { queries[shown] = it }
        }
        host.settle()

        field.setTextAndPlaceCursorAtEnd("hook")
        host.settle()
        tab = "verbose"
        host.settle()
        assertEquals("", field.text.toString())
        field.setTextAndPlaceCursorAtEnd("zygote")
        host.settle()

        assertEquals(mapOf("modules" to "hook", "verbose" to "zygote"), queries.toMap())
        host.close()
    }
}
