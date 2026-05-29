package com.offlinemesh.reactnative

class SeenMessageCache(private val store: MeshStore) {
  fun hasSeen(messageId: String): Boolean = store.hasSeen(messageId)
  fun seenMessageIds(messageIds: Collection<String>): Set<String> = store.seenMessageIds(messageIds)

  fun markNew(
    messageId: String,
    messageType: Int,
    createdAt: Long,
    firstSeenAt: Long,
    localExpireAt: Long,
    payloadAvailable: Boolean,
    terminalFanoutClosed: Boolean,
    backoffUntil: Long?
  ) {
    store.markSeen(
      messageId = messageId,
      messageType = messageType,
      createdAt = createdAt,
      firstSeenAt = firstSeenAt,
      localExpireAt = localExpireAt,
      payloadAvailable = payloadAvailable,
      terminalFanoutClosed = terminalFanoutClosed,
      backoffUntil = backoffUntil
    )
  }

  fun clearExpired(now: Long) = store.clearExpired(now)
  fun clearAll() = store.clearAll()
}
