package com.offlinemesh.reactnative

import org.junit.Assert.assertEquals
import org.junit.Test

class GattOperationQueueTest {
  @Test
  fun `runs operations in order as each operation finishes`() {
    val queue = GattOperationQueue()
    val events = mutableListOf<String>()

    queue.enqueue { events.add("first") }
    queue.enqueue { events.add("second") }
    queue.enqueue { events.add("third") }

    assertEquals(listOf("first"), events)

    queue.onOperationFinished()
    assertEquals(listOf("first", "second"), events)

    queue.onOperationFinished()
    assertEquals(listOf("first", "second", "third"), events)
  }

  @Test
  fun `clear drops pending operations and resets queue`() {
    val queue = GattOperationQueue()
    val events = mutableListOf<String>()

    queue.enqueue { events.add("first") }
    queue.enqueue { events.add("second") }

    queue.clear()
    queue.enqueue { events.add("third") }

    assertEquals(listOf("first", "third"), events)
  }

  @Test
  fun `failed operation start releases queue and reports failure`() {
    val queue = GattOperationQueue()
    val events = mutableListOf<String>()

    queue.enqueueStarted(
      operation = {
        events.add("first")
        false
      },
      onStartFailed = {
        events.add("first-failed")
      }
    )
    queue.enqueueStarted(
      operation = {
        events.add("second")
        true
      },
      onStartFailed = {
        events.add("second-failed")
      }
    )

    assertEquals(listOf("first", "first-failed", "second"), events)
  }
}
