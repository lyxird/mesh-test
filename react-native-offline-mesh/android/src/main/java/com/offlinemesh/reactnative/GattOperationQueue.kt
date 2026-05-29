package com.offlinemesh.reactnative

import java.util.ArrayDeque

class GattOperationQueue {
  private val queue = ArrayDeque<() -> Unit>()
  private var running = false

  @Synchronized
  fun enqueue(operation: () -> Unit) {
    queue.addLast(operation)
    if (!running) {
      drain()
    }
  }

  fun enqueueStarted(operation: () -> Boolean, onStartFailed: () -> Unit) {
    enqueue {
      if (!operation()) {
        onStartFailed()
        onOperationFinished()
      }
    }
  }

  @Synchronized
  fun onOperationFinished() {
    running = false
    drain()
  }

  @Synchronized
  fun clear() {
    queue.clear()
    running = false
  }

  @Synchronized
  private fun drain() {
    if (running) {
      return
    }
    if (queue.isEmpty()) {
      return
    }
    val operation = queue.removeFirst()
    running = true
    operation.invoke()
  }
}
