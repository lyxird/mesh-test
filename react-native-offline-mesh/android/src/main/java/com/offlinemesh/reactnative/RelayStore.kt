package com.offlinemesh.reactnative

class RelayStore(
  private val store: MeshStore,
  private val clock: Clock
) {
  fun storeOriginMessage(messageType: Int, flags: Int, messageId: String, originNodeId: ByteArray, payload: ByteArray): RelayPayload {
    val now = clock.nowSeconds()
    val localExpireAt = MeshMessagePolicy.computeLocalExpireAt(
      createdAt = now,
      firstSeenAt = now,
      now = now,
      messageType = messageType
    )
    val relayPayload = RelayPayload(
      messageId = messageId,
      messageType = messageType,
      flags = flags,
      createdAt = now,
      firstSeenAt = now,
      localExpireAt = localExpireAt,
      hopCount = 0,
      originNodeId = originNodeId,
      payload = payload,
      isOrigin = true,
      terminalFanoutClosed = false,
      backoffUntil = null
    )
    store.upsertRelay(relayPayload)
    store.markSeen(messageId, messageType, now, now, localExpireAt, true, false, null)
    return relayPayload
  }

  fun maybeStoreRelayCopy(frame: MeshFrame.Data, firstSeenAt: Long): RelayPayload? {
    val policy = MeshMessagePolicy.get(frame.messageType)
    if (frame.hopCount >= policy.maxHop) {
      return null
    }
    val localExpireAt = MeshMessagePolicy.computeLocalExpireAt(
      createdAt = frame.createdAt,
      firstSeenAt = firstSeenAt,
      now = firstSeenAt,
      messageType = frame.messageType
    )
    val relayPayload = RelayPayload(
      messageId = frame.messageId,
      messageType = frame.messageType,
      flags = frame.flags,
      createdAt = frame.createdAt,
      firstSeenAt = firstSeenAt,
      localExpireAt = localExpireAt,
      hopCount = frame.hopCount + 1,
      originNodeId = frame.originNodeId,
      payload = frame.payload,
      isOrigin = false,
      terminalFanoutClosed = false,
      backoffUntil = null
    )
    store.upsertRelay(relayPayload)
    store.markSeen(frame.messageId, frame.messageType, frame.createdAt, firstSeenAt, localExpireAt, true, false, null)
    return relayPayload
  }

  fun inventory(now: Long): List<String> {
    val candidates = activeCandidates(now)
    val selected = fairInventoryCandidates(candidates, MAX_INV_MESSAGE_IDS)
    return selected.map { it.messageId }
  }

  fun inventoryPage(peerAddress: String, now: Long): MeshFrame.InventoryPage {
    val candidates = activeCandidates(now)
    if (candidates.isEmpty()) {
      return MeshFrame.InventoryPage(0, 0, false, emptyList())
    }
    val cursor = store.getPeerInventoryCursor(peerAddress).let { value ->
      if (value in candidates.indices) value else 0
    }
    val page = candidates.drop(cursor).take(MAX_INV_PAGE_MESSAGE_IDS)
    val nextCursor = cursor + page.size
    val hasMore = nextCursor < candidates.size
    val normalizedNextCursor = if (hasMore) nextCursor else 0
    store.upsertPeerInventoryCursor(peerAddress, normalizedNextCursor, now)
    return MeshFrame.InventoryPage(
      cursor = cursor,
      nextCursor = normalizedNextCursor,
      hasMore = hasMore,
      items = page.map { candidate ->
        MeshFrame.InventoryPageItem(
          messageType = candidate.messageType,
          createdAt = candidate.createdAt,
          messageId = candidate.messageId
        )
      }
    )
  }

  private fun activeCandidates(now: Long): List<RelayCandidate> =
    store.activeRelayCandidates(now)
      .filter { candidate ->
        candidate.payloadAvailable &&
          !candidate.terminalFanoutClosed &&
          (candidate.backoffUntil == null || candidate.backoffUntil <= now) &&
          candidate.localExpireAt > now
      }
      .sortedBy { candidate -> candidate.createdAt }

  private fun fairInventoryCandidates(candidates: List<RelayCandidate>, limit: Int): List<RelayCandidate> {
    val priority = candidates.filter { it.messageType == 2 }.take(5)
    val status = candidates.filter { it.messageType == 3 }.take(2)
    val normal = candidates.filter { it.messageType == 1 }

    val selected = mutableListOf<RelayCandidate>()
    selected += priority
    selected += status
    if (normal.isNotEmpty()) {
      selected += normal.first()
    }
    val selectedIds = selected.map { it.messageId }.toSet()
    val fillPool = candidates.filterNot { selectedIds.contains(it.messageId) }
    for (candidate in fillPool) {
      if (selected.size >= limit) {
        break
      }
      selected += candidate
    }
    return selected.take(limit)
  }

  fun getRelayPayload(messageId: String): RelayPayload? = store.getRelayPayload(messageId)
  fun activeRelayPayloads(now: Long): List<RelayPayload> = store.activeRelayPayloads(now)
  fun activeInventoryCount(now: Long): Int = activeCandidates(now).size
  fun advertiseMetadata(now: Long): MeshAdvertiseMetadata? =
    MeshAdvertiseMetadataCodec.forInventory(activeCandidates(now))

  fun hasPriorityMessage(now: Long): Boolean =
    store.activeRelayCandidates(now).any { it.messageType == 2 && it.localExpireAt > now }

  fun recordAck(peerAddress: String, messageId: String, receiverNodeId: String, result: AckResult) {
    val payload = store.getRelayPayload(messageId) ?: return
    val now = clock.nowSeconds()
    if (result != AckResult.NEW) {
      store.clearPendingAck(peerAddress)
      return
    }
    if (store.hasDeliveredPeer(messageId, receiverNodeId)) {
      store.clearPendingAck(peerAddress)
      return
    }

    val policy = MeshMessagePolicy.get(payload.messageType)
    val windowId = computeWindowId(now, policy)
    store.insertDeliveredPeer(messageId, receiverNodeId, windowId, result, now)
    val deliveredCount = store.countDeliveredPeers(messageId, windowId)

    val terminalClose = policy.fanoutMode == "terminal_close" && deliveredCount >= policy.fanoutLimit
    val backoffUntil = if (policy.fanoutMode == "backoff_reopen" && deliveredCount >= policy.fanoutLimit) {
      now + (policy.fanoutBackoffSeconds ?: 0)
    } else {
      payload.backoffUntil
    }
    val updatedPayload = if (terminalClose && policy.deletePayloadOnFanoutClose) null else payload.payload
    store.updateRelayState(messageId, terminalClose, backoffUntil, updatedPayload)
    store.clearPendingAck(peerAddress)
  }

  fun markFailedAttempt(messageId: String, peerAddress: String) {
    store.markFailedAttempt(messageId, peerAddress, clock.nowSeconds())
  }

  fun isInRetryCooldown(messageId: String, peerAddress: String): Boolean =
    store.isInRetryCooldown(messageId, peerAddress, clock.nowSeconds())
  fun retryCooldownMessageIds(messageIds: Collection<String>, peerAddress: String): Set<String> =
    store.retryCooldownMessageIds(messageIds, peerAddress, clock.nowSeconds())

  fun upsertPendingAck(peerAddress: String, messageId: String) =
    store.upsertPendingAck(peerAddress, messageId, clock.nowSeconds())

  fun pendingAck(peerAddress: String): String? = store.getPendingAck(peerAddress)
  fun clearPendingAck(peerAddress: String) = store.clearPendingAck(peerAddress)
  fun getPeerInventoryCursor(peerAddress: String): Int = store.getPeerInventoryCursor(peerAddress)
  fun upsertPeerInventoryCursor(peerAddress: String, cursor: Int) =
    store.upsertPeerInventoryCursor(peerAddress, cursor, clock.nowSeconds())
  fun clearExpired(now: Long) = store.clearExpired(now)
  fun clearAll() = store.clearAll()

  private fun computeWindowId(now: Long, policy: MeshPolicy): Long {
    val windowSeconds = if (policy.fanoutMode == "backoff_reopen") {
      policy.fanoutBackoffSeconds ?: policy.ttlSeconds
    } else {
      policy.ttlSeconds
    }
    return now / windowSeconds
  }
}
