package org.matrix.vector.manager.ipc

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AtMostEveryTest {

    @Test
    fun aFloodIsFoldedAndItsFirstAndLastValuesAreKept() {
        val flood = flow {
            emit(0)
            delay(50)
            for (i in 1..1_000) emit(i)
        }

        val seen = runBlocking { flood.atMostEvery(200).toList() }

        assertEquals(0, seen.first())
        assertEquals(1_000, seen.last())
        assertTrue("${seen.size} of 1001 handled", seen.size <= 10)
    }

    /** Values 10 ms apart for a second, in virtual time: one is handled per 200 ms, not each. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun handledValuesAreAtLeastTheIntervalApart() = runTest {
        val steady = flow {
            for (i in 0..100) {
                emit(i)
                delay(10)
            }
        }

        val handledAt = mutableListOf<Long>()
        steady.atMostEvery(200).collect { handledAt += currentTime }

        val gaps = handledAt.zipWithNext { a, b -> b - a }
        assertTrue("handled at $handledAt", handledAt.size >= 2)
        assertTrue("handled at $handledAt", gaps.all { it >= 200 })
    }
}
