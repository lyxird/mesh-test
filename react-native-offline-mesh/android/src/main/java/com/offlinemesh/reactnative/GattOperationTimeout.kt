package com.offlinemesh.reactnative

import android.os.Handler
import android.os.Looper

class GattOperationTimeout {
  private val handler = Handler(Looper.getMainLooper())
  private var token: Runnable? = null

  fun schedule(delayMs: Long, block: () -> Unit) {
    cancel()
    val task = Runnable(block)
    token = task
    handler.postDelayed(task, delayMs)
  }

  fun cancel() {
    token?.let(handler::removeCallbacks)
    token = null
  }
}
