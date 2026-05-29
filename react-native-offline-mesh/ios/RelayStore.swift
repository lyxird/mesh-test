import Foundation

final class RelayStore {
  private let store: MeshStore
  private let clock: Clock

  init(store: MeshStore, clock: Clock) {
    self.store = store
    self.clock = clock
  }

  func storeOriginMessage(messageType: Int, flags: Int, messageId: String, originNodeId: Data, payload: Data) throws -> MeshRelayRecord {
    let now = clock.nowSeconds()
    let localExpireAt = try MeshMessagePolicy.computeLocalExpireAt(createdAt: now, firstSeenAt: now, now: now, messageType: messageType)
    let relay = MeshRelayRecord(
      messageId: messageId,
      messageType: messageType,
      flags: flags,
      createdAt: now,
      firstSeenAt: now,
      localExpireAt: localExpireAt,
      hopCount: 0,
      originNodeIdHex: ByteUtils.dataToHex(originNodeId),
      payloadBase64: payload.base64EncodedString(),
      isOrigin: true,
      terminalFanoutClosed: false,
      backoffUntil: nil
    )
    store.upsertRelay(relay)
    store.markSeen(
      MeshSeenRecord(
        messageId: messageId,
        messageType: messageType,
        createdAt: now,
        firstSeenAt: now,
        localExpireAt: localExpireAt,
        payloadAvailable: true,
        terminalFanoutClosed: false,
        backoffUntil: nil
      )
    )
    return relay
  }

  func maybeStoreRelayCopy(frame: MeshFrame.Data, firstSeenAt: Int) throws -> MeshRelayRecord? {
    let policy = try MeshMessagePolicy.get(frame.messageType)
    guard frame.hopCount < policy.maxHop else { return nil }
    let localExpireAt = try MeshMessagePolicy.computeLocalExpireAt(
      createdAt: frame.createdAt,
      firstSeenAt: firstSeenAt,
      now: firstSeenAt,
      messageType: frame.messageType
    )
    let relay = MeshRelayRecord(
      messageId: frame.messageId,
      messageType: frame.messageType,
      flags: frame.flags,
      createdAt: frame.createdAt,
      firstSeenAt: firstSeenAt,
      localExpireAt: localExpireAt,
      hopCount: frame.hopCount + 1,
      originNodeIdHex: ByteUtils.dataToHex(frame.originNodeId),
      payloadBase64: frame.payload.base64EncodedString(),
      isOrigin: false,
      terminalFanoutClosed: false,
      backoffUntil: nil
    )
    store.upsertRelay(relay)
    store.markSeen(
      MeshSeenRecord(
        messageId: frame.messageId,
        messageType: frame.messageType,
        createdAt: frame.createdAt,
        firstSeenAt: firstSeenAt,
        localExpireAt: localExpireAt,
        payloadAvailable: true,
        terminalFanoutClosed: false,
        backoffUntil: nil
      )
    )
    return relay
  }

  func inventory(now: Int) -> [String] {
    fairInventoryCandidates(activeCandidates(now: now), limit: MeshMessagePolicy.maxInvMessageIds).map(\.messageId)
  }

  func inventoryPage(peerAddress: String, now: Int) -> MeshFrame.InventoryPage {
    let candidates = activeCandidates(now: now)
    guard !candidates.isEmpty else {
      return MeshFrame.InventoryPage(cursor: 0, nextCursor: 0, hasMore: false, items: [])
    }
    let storedCursor = store.peerInventoryCursor(peerAddress: peerAddress)
    let cursor = candidates.indices.contains(storedCursor) ? storedCursor : 0
    let page = Array(candidates.dropFirst(cursor).prefix(MeshMessagePolicy.maxInvPageMessageIds))
    let nextCursor = cursor + page.count
    let hasMore = nextCursor < candidates.count
    let normalizedNextCursor = hasMore ? nextCursor : 0
    store.upsertPeerInventoryCursor(
      PeerSyncStateRecord(peerAddress: peerAddress, inventoryCursor: normalizedNextCursor, updatedAt: now)
    )
    return MeshFrame.InventoryPage(
      cursor: cursor,
      nextCursor: normalizedNextCursor,
      hasMore: hasMore,
      items: page.map {
        MeshFrame.InventoryPageItem(messageType: $0.messageType, createdAt: $0.createdAt, messageId: $0.messageId)
      }
    )
  }

  private func activeCandidates(now: Int) -> [RelayCandidateModel] {
    store.activeRelayCandidates(now: now)
      .filter {
        $0.payloadAvailable &&
          !$0.terminalFanoutClosed &&
          $0.localExpireAt > now &&
          ($0.backoffUntil == nil || $0.backoffUntil! <= now)
      }
      .sorted { $0.createdAt < $1.createdAt }
  }

  private func fairInventoryCandidates(_ candidates: [RelayCandidateModel], limit: Int) -> [RelayCandidateModel] {
    let priority = candidates.filter { $0.messageType == 2 }.prefix(5)
    let status = candidates.filter { $0.messageType == 3 }.prefix(2)
    let normal = candidates.filter { $0.messageType == 1 }
    var selected = Array(priority) + Array(status)
    if let firstNormal = normal.first {
      selected.append(firstNormal)
    }
    let selectedIds = Set(selected.map(\.messageId))
    for candidate in candidates where !selectedIds.contains(candidate.messageId) {
      if selected.count >= limit { break }
      selected.append(candidate)
    }
    return Array(selected.prefix(limit))
  }

  func relayRecord(_ messageId: String) -> MeshRelayRecord? {
    store.relayRecord(messageId)
  }

  func activeRelayPayloads(now: Int) -> [MeshRelayRecord] {
    store.activeRelayPayloads(now: now)
  }

  func hasSeen(_ messageId: String) -> Bool {
    store.hasSeen(messageId)
  }

  func seenMessageIds(_ messageIds: [String]) -> Set<String> {
    store.seenMessageIds(messageIds)
  }

  func markSeenOnly(_ record: MeshSeenRecord) {
    store.markSeen(record)
  }

  func activeInventoryCount(now: Int) -> Int {
    activeCandidates(now: now).count
  }

  func advertiseMetadata(now: Int) -> MeshAdvertiseMetadata? {
    MeshAdvertiseMetadataCodec.forInventory(activeCandidates(now: now))
  }

  func hasPriorityMessage(now: Int) -> Bool {
    store.activeRelayCandidates(now: now).contains { $0.messageType == 2 && $0.localExpireAt > now }
  }

  func recordAck(peerAddress: String, messageId: String, receiverNodeId: String, result: MeshAckResult) throws {
    guard let relay = store.relayRecord(messageId) else {
      store.clearPendingAck(peerAddress)
      return
    }
    guard result == .new else {
      store.clearPendingAck(peerAddress)
      return
    }
    guard !store.hasDeliveredPeer(messageId: messageId, receiverNodeId: receiverNodeId) else {
      store.clearPendingAck(peerAddress)
      return
    }
    let policy = try MeshMessagePolicy.get(relay.messageType)
    let now = clock.nowSeconds()
    let windowSeconds = policy.fanoutMode == "backoff_reopen" ? (policy.fanoutBackoffSeconds ?? policy.ttlSeconds) : policy.ttlSeconds
    let windowId = now / windowSeconds
    store.insertDeliveredPeer(
      DeliveredPeerRecord(
        messageId: messageId,
        receiverNodeId: receiverNodeId,
        windowId: windowId,
        result: "new",
        createdAt: now
      )
    )
    let deliveredCount = store.deliveredPeers(for: messageId, windowId: windowId).count
    let terminalClose = policy.fanoutMode == "terminal_close" && deliveredCount >= policy.fanoutLimit
    let backoffUntil = policy.fanoutMode == "backoff_reopen" && deliveredCount >= policy.fanoutLimit
      ? now + (policy.fanoutBackoffSeconds ?? 0)
      : relay.backoffUntil
    let payload = terminalClose && policy.deletePayloadOnFanoutClose ? nil : relay.payloadBase64
    store.updateRelayState(messageId: messageId, terminalFanoutClosed: terminalClose, backoffUntil: backoffUntil, payloadBase64: payload)
    store.clearPendingAck(peerAddress: peerAddress)
  }

  func markFailedAttempt(messageId: String, peerAddress: String) {
    let now = clock.nowSeconds()
    var record = store.failedPeer(messageId: messageId, peerAddress: peerAddress) ?? FailedPeerRecord(
      messageId: messageId,
      peerAddress: peerAddress,
      attemptCount: 0,
      lastAttemptAt: now,
      cooldownUntil: now + MeshMessagePolicy.failedRetryCooldownSeconds
    )
    record.attemptCount += 1
    record.lastAttemptAt = now
    record.cooldownUntil = now + MeshMessagePolicy.failedRetryCooldownSeconds
    store.upsertFailedPeer(record)
  }

  func isInRetryCooldown(messageId: String, peerAddress: String) -> Bool {
    guard let record = store.failedPeer(messageId: messageId, peerAddress: peerAddress) else { return false }
    return record.attemptCount >= MeshMessagePolicy.maxAttemptsPerPeerMessage || record.cooldownUntil > clock.nowSeconds()
  }

  func retryCooldownMessageIds(messageIds: [String], peerAddress: String) -> Set<String> {
    store.retryCooldownMessageIds(messageIds: messageIds, peerAddress: peerAddress, now: clock.nowSeconds())
  }

  func upsertPendingAck(peerAddress: String, messageId: String) {
    store.upsertPendingAck(
      PendingAckRecord(peerAddress: peerAddress, messageId: messageId, createdAt: clock.nowSeconds())
    )
  }

  func pendingAck(peerAddress: String) -> String? {
    store.pendingAck(peerAddress: peerAddress)?.messageId
  }

  func clearPendingAck(peerAddress: String) {
    store.clearPendingAck(peerAddress: peerAddress)
  }

  func upsertPeerInventoryCursor(peerAddress: String, cursor: Int) {
    store.upsertPeerInventoryCursor(
      PeerSyncStateRecord(peerAddress: peerAddress, inventoryCursor: cursor, updatedAt: clock.nowSeconds())
    )
  }

  func clearExpired(now: Int) {
    store.clearExpired(now: now)
  }

  func clearAll() {
    store.clearAll()
  }
}
