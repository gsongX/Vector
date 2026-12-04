package org.matrix.vector.daemon

import java.io.Closeable
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.matrix.vector.daemon.env.sendAttached

/** `log stream`: the opened log descriptor is closed however the answer to the client ends. */
class CliLogCloseTest {
  private class Log : Closeable {
    var closed = 0

    override fun close() {
      closed++
    }
  }

  @Test
  fun aClientThatHungUpBeforeTheAnswerLeavesNoDescriptorOpen() {
    val log = Log()
    var attached = 0
    assertThrows(IOException::class.java) {
      sendAttached(log, { throw IOException("Broken pipe") }) { attached++ }
    }
    assertEquals(0, attached)
    assertEquals(1, log.closed)
  }

  @Test
  fun anAnsweredClientGetsTheDescriptorThenItIsClosed() {
    val log = Log()
    var closedWhenAttached = -1
    sendAttached(log, {}) { closedWhenAttached = it.closed }
    assertEquals(0, closedWhenAttached)
    assertTrue(log.closed == 1)
  }
}
