package com.offlinemesh.reactnative

import org.junit.Assert.assertEquals
import org.junit.Test

class PeerSyncDrainStateTest {
  @Test
  fun splitsLargeSelectionIntoMultipleReqBatchesBeforeClosing() {
    val state = PeerSyncDrainState(maxBatchSize = 6)

    state.replacePageRequests((1..10).map { index -> "message-$index" }, hasMorePages = false)

    assertEquals((1..6).map { index -> "message-$index" }, state.dequeueNextBatch())
    assertEquals(PeerSyncDrainState.Continuation.WRITE_NEXT_BATCH, state.nextContinuation())
    assertEquals((7..10).map { index -> "message-$index" }, state.dequeueNextBatch())
    assertEquals(PeerSyncDrainState.Continuation.CLOSE, state.nextContinuation())
  }

  @Test
  fun requestsNextInventoryPageAfterFinishingCurrentBatchWhenMorePagesExist() {
    val state = PeerSyncDrainState(maxBatchSize = 6)

    state.replacePageRequests(listOf("message-1", "message-2"), hasMorePages = true)

    assertEquals(listOf("message-1", "message-2"), state.dequeueNextBatch())
    assertEquals(PeerSyncDrainState.Continuation.READ_NEXT_PAGE, state.nextContinuation())
  }

  @Test
  fun readsNextPageWhenCurrentPageHasNoRequestsButMorePagesRemain() {
    val state = PeerSyncDrainState(maxBatchSize = 6)

    state.replacePageRequests(emptyList(), hasMorePages = true)

    assertEquals(emptyList<String>(), state.dequeueNextBatch())
    assertEquals(PeerSyncDrainState.Continuation.READ_NEXT_PAGE, state.nextContinuation())
  }
}
