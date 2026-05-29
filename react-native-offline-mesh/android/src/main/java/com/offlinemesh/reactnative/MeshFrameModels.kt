package com.offlinemesh.reactnative

data class MeshIncomingMessage(
  val messageId: String,
  val originNodeId: String,
  val type: Int,
  val flags: Int,
  val hopCount: Int,
  val createdAt: Long,
  val receivedAt: Long,
  val payload: String
)

data class MeshStatus(
  val isRunning: Boolean,
  val isScanning: Boolean,
  val isAdvertising: Boolean,
  val nodeId: String?,
  val activeInventoryCount: Int,
  val hasPriorityMessage: Boolean,
  val powerMode: String,
  val nearbyPeerCount: Int
)

data class RelayCandidate(
  val messageId: String,
  val messageType: Int,
  val createdAt: Long,
  val payloadAvailable: Boolean,
  val terminalFanoutClosed: Boolean,
  val backoffUntil: Long?,
  val localExpireAt: Long
)

data class RelayPayload(
  val messageId: String,
  val messageType: Int,
  val flags: Int,
  val createdAt: Long,
  val firstSeenAt: Long,
  val localExpireAt: Long,
  val hopCount: Int,
  val originNodeId: ByteArray,
  val payload: ByteArray?,
  val isOrigin: Boolean,
  val terminalFanoutClosed: Boolean,
  val backoffUntil: Long?
)

sealed class MeshFrame {
  data class Inv(val messageIds: List<String>) : MeshFrame()
  data class InventoryPageItem(
    val messageType: Int,
    val createdAt: Long,
    val messageId: String
  )

  data class InventoryPage(
    val cursor: Int,
    val nextCursor: Int,
    val hasMore: Boolean,
    val items: List<InventoryPageItem>
  ) : MeshFrame()

  data class Req(val messageId: String) : MeshFrame()
  data class ReqBatch(val messageIds: List<String>) : MeshFrame()
  data class Data(
    val messageType: Int,
    val flags: Int,
    val hopCount: Int,
    val createdAt: Long,
    val messageId: String,
    val originNodeId: ByteArray,
    val payload: ByteArray
  ) : MeshFrame()

  data class Ack(
    val result: AckResult,
    val messageId: String,
    val receiverNodeId: ByteArray
  ) : MeshFrame()
}

enum class AckResult(val wireValue: Int) {
  NEW(1),
  DUPLICATE(2),
  EXPIRED(3),
  REJECTED(4);

  companion object {
    fun fromWireValue(value: Int): AckResult? = entries.firstOrNull { it.wireValue == value }
  }
}

enum class MeshLogLevel {
  DEBUG,
  INFO,
  WARN,
  ERROR
}
