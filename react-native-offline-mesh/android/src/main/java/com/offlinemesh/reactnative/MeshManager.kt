package com.offlinemesh.reactnative

import android.content.Context
import java.nio.charset.StandardCharsets
import java.util.UUID

class MeshManager(
  context: Context,
  private val events: MeshEvents,
  private val clock: Clock = SystemClock
) {
  private val database = MeshDatabase(context)
  private val store = MeshStore(database)
  private val seenMessageCache = SeenMessageCache(store)
  private val relayStore = RelayStore(store, clock)
  private val nodeIdentityStore = NodeIdentityStore(context)
  private val transport = BleMeshTransport(
    context,
    relayStore,
    seenMessageCache,
    nodeIdentityStore,
    events,
    clock,
    ::handleIncomingMessage,
    ::emitStatus
  )

  private var running = false

  fun getOrCreateNodeId(): String = nodeIdentityStore.getOrCreateNodeId()

  fun getStatus(): MeshStatus =
    MeshStatus(
      isRunning = running,
      isScanning = if (running) transport.isScanning() else false,
      isAdvertising = if (running) transport.isAdvertising() else false,
      nodeId = getOrCreateNodeId(),
      activeInventoryCount = relayStore.activeInventoryCount(clock.nowSeconds()),
      hasPriorityMessage = relayStore.hasPriorityMessage(clock.nowSeconds()),
      powerMode = transport.getPowerMode().wireValue,
      nearbyPeerCount = if (running) transport.nearbyPeerCount() else 0
    )

  fun getPowerMode(): String = transport.getPowerMode().wireValue

  fun setPowerMode(mode: String) {
    transport.setPowerMode(MeshPowerMode.fromWireValue(mode))
    emitStatus()
  }

  fun start() {
    if (running) {
      return
    }
    transport.start()
    running = true
    emitStatus()
    events.emitLog(MeshLogLevel.INFO, "Mesh manager started")
  }

  fun stop() {
    if (!running) {
      return
    }
    transport.stop()
    running = false
    emitStatus()
    events.emitLog(MeshLogLevel.INFO, "Mesh manager stopped")
  }

  fun sendMessage(type: Int, payload: String, flags: Int): MeshIncomingMessage {
    val policy = MeshMessagePolicy.get(type)
    if (type == 3) {
      require(flags in 1..3) { "Status message requires flag 1, 2, or 3" }
    }
    val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)
    require(payloadBytes.size <= policy.maxPayloadBytes) { "Payload exceeds maxPayloadBytes" }
    val messageId = UUID.randomUUID().toString()
    val relayPayload = relayStore.storeOriginMessage(
      messageType = type,
      flags = flags,
      messageId = messageId,
      originNodeId = nodeIdentityStore.getOriginNodeIdBytes(),
      payload = payloadBytes
    )
    val message = MeshIncomingMessage(
      messageId = messageId,
      originNodeId = ByteUtils.bytesToHex(relayPayload.originNodeId),
      type = type,
      flags = flags,
      hopCount = relayPayload.hopCount,
      createdAt = relayPayload.createdAt,
      receivedAt = relayPayload.firstSeenAt,
      payload = payload
    )
    emitStatus()
    transport.refreshAdvertising()
    events.emitLog(MeshLogLevel.INFO, "Local message queued for relay: $messageId")
    return message
  }

  fun getStoredMessages(): List<MeshIncomingMessage> =
    relayStore.activeRelayPayloads(clock.nowSeconds()).mapNotNull { relayPayload ->
      val payloadBytes = relayPayload.payload ?: return@mapNotNull null
      MeshIncomingMessage(
        messageId = relayPayload.messageId,
        originNodeId = ByteUtils.bytesToHex(relayPayload.originNodeId),
        type = relayPayload.messageType,
        flags = relayPayload.flags,
        hopCount = relayPayload.hopCount,
        createdAt = relayPayload.createdAt,
        receivedAt = relayPayload.firstSeenAt,
        payload = payloadBytes.toString(StandardCharsets.UTF_8)
      )
    }

  fun clearExpired() {
    seenMessageCache.clearExpired(clock.nowSeconds())
    transport.clearPeerAdvertiseMetadataCache()
    emitStatus()
    transport.refreshAdvertising()
  }

  fun clearAllLocalStateForDebug() {
    relayStore.clearAll()
    transport.clearPeerAdvertiseMetadataCache()
    emitStatus()
    transport.refreshAdvertising()
  }

  private fun emitStatus() {
    events.emitStatus(getStatus())
  }

  private fun handleIncomingMessage(message: MeshIncomingMessage) {
    events.emitMessage(message)
  }
}
