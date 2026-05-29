package com.offlinemesh.reactnative

internal class PeerSyncDrainState(
  private val maxBatchSize: Int
) {
  enum class Continuation {
    WRITE_NEXT_BATCH,
    READ_NEXT_PAGE,
    CLOSE
  }

  private val queuedRequestIds = ArrayDeque<String>()
  private var hasMorePages = false

  fun replacePageRequests(requestIds: List<String>, hasMorePages: Boolean) {
    queuedRequestIds.clear()
    queuedRequestIds.addAll(requestIds)
    this.hasMorePages = hasMorePages
  }

  fun dequeueNextBatch(): List<String> {
    val batch = mutableListOf<String>()
    repeat(maxBatchSize) {
      val next = queuedRequestIds.firstOrNull() ?: return@repeat
      batch += next
      queuedRequestIds.removeFirst()
    }
    return batch
  }

  fun nextContinuation(): Continuation =
    when {
      queuedRequestIds.isNotEmpty() -> Continuation.WRITE_NEXT_BATCH
      hasMorePages -> Continuation.READ_NEXT_PAGE
      else -> Continuation.CLOSE
    }

  fun clear() {
    queuedRequestIds.clear()
    hasMorePages = false
  }
}
