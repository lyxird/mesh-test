package com.offlinemesh.reactnative

interface Clock {
  fun nowSeconds(): Long
}

object SystemClock : Clock {
  override fun nowSeconds(): Long = System.currentTimeMillis() / 1000L
}
