package com.offlinemesh.reactnative

import android.annotation.SuppressLint
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

class BleGattClient(
  private val context: Context,
  private val seenMessageCache: SeenMessageCache,
  private val relayStore: RelayStore,
  private val nodeIdentityStore: NodeIdentityStore,
  private val events: MeshEvents,
  private val clock: Clock,
  private val onIncomingMessage: (MeshIncomingMessage) -> Unit,
  private val onStateChanged: () -> Unit
) {
  data class SyncResult(
    val inventoryWasCurrent: Boolean,
    val inventoryVersionId: Long?
  )

  private val operationQueue = GattOperationQueue()
  private val timeout = GattOperationTimeout()
  private val drainState = PeerSyncDrainState(MAX_REQ_BATCH_MESSAGE_IDS)
  private var currentGatt: BluetoothGatt? = null
  private var currentOnFinished: ((SyncResult) -> Unit)? = null
  private val pendingRequestIds = ArrayDeque<String>()
  private var closing = false
  private var peerInventoryWasCurrent = false
  private var currentInventoryVersionId: Long? = null
  private var pendingInventoryRead = ByteArrayOutputStream()
  private var pendingDataRead = ByteArrayOutputStream()

  @SuppressLint("MissingPermission")
  fun syncPeer(device: BluetoothDevice, knownInventoryVersionId: Long?, onFinished: (SyncResult) -> Unit) {
    closing = false
    peerInventoryWasCurrent = false
    currentInventoryVersionId = knownInventoryVersionId
    drainState.clear()
    currentOnFinished = onFinished
    events.emitLog(MeshLogLevel.INFO, "Connecting to ${device.address}")
    currentGatt = device.connectGatt(context, false, callback(knownInventoryVersionId, onFinished))
    timeout.schedule(PEER_SYNC_TIMEOUT_MS) {
      events.emitLog(MeshLogLevel.ERROR, "Peer sync timeout for ${device.address}")
      close(onFinished)
    }
  }

  @SuppressLint("MissingPermission")
  private fun callback(
    knownInventoryVersionId: Long?,
    onFinished: (SyncResult) -> Unit
  ) = object : BluetoothGattCallback() {
    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
      if (newState == BluetoothProfile.STATE_CONNECTED) {
        events.emitLog(MeshLogLevel.INFO, "Connected to ${gatt.device.address} status=$status")
        enqueueGattOperation(gatt, "MTU request") { gatt.requestMtu(517) }
      } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
        events.emitLog(MeshLogLevel.INFO, "Disconnected from ${gatt.device.address} status=$status")
        close(onFinished)
      }
    }

    override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
      events.emitLog(MeshLogLevel.INFO, "MTU result ${gatt.device.address}: mtu=$mtu status=$status")
      operationQueue.onOperationFinished()
      enqueueGattOperation(gatt, "service discovery") { gatt.discoverServices() }
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
      events.emitLog(MeshLogLevel.INFO, "Services discovered for ${gatt.device.address} status=$status")
      operationQueue.onOperationFinished()
      if (status != BluetoothGatt.GATT_SUCCESS) {
        close(onFinished)
        return
      }
      val service = gatt.getService(MeshUuid.SERVICE_UUID)
      val invCharacteristic = service?.getCharacteristic(MeshUuid.INV_CHAR_UUID)
      val invPageCharacteristic = service?.getCharacteristic(MeshUuid.INV_PAGE_CHAR_UUID)
      val reqCharacteristic = service?.getCharacteristic(MeshUuid.REQ_CHAR_UUID)
      val reqBatchCharacteristic = service?.getCharacteristic(MeshUuid.REQ_BATCH_CHAR_UUID)
      val dataCharacteristic = service?.getCharacteristic(MeshUuid.DATA_CHAR_UUID)
      val ackCharacteristic = service?.getCharacteristic(MeshUuid.ACK_CHAR_UUID)
      val inventoryVersionCharacteristic = service?.getCharacteristic(MeshUuid.INV_VERSION_CHAR_UUID)
      val inventoryCharacteristic = if (invPageCharacteristic != null && reqBatchCharacteristic != null) {
        invPageCharacteristic
      } else {
        invCharacteristic
      }
      if (inventoryVersionCharacteristic == null || inventoryCharacteristic == null || reqCharacteristic == null || dataCharacteristic == null || ackCharacteristic == null) {
        events.emitLog(MeshLogLevel.WARN, "Mesh characteristics missing for ${gatt.device.address}")
        close(onFinished)
        return
      }
      enqueueGattOperation(gatt, "inventory version read") {
        gatt.readCharacteristic(inventoryVersionCharacteristic)
      }
    }

    override fun onCharacteristicRead(
      gatt: BluetoothGatt,
      characteristic: BluetoothGattCharacteristic,
      value: ByteArray,
      status: Int
    ) {
      handleCharacteristicRead(gatt, characteristic, value, status, onFinished)
    }

    @Suppress("DEPRECATION")
    override fun onCharacteristicRead(
      gatt: BluetoothGatt,
      characteristic: BluetoothGattCharacteristic,
      status: Int
    ) {
      handleCharacteristicRead(gatt, characteristic, characteristic.value ?: ByteArray(0), status, onFinished)
    }

    private fun handleCharacteristicRead(
      gatt: BluetoothGatt,
      characteristic: BluetoothGattCharacteristic,
      value: ByteArray,
      status: Int,
      onFinished: (SyncResult) -> Unit
    ) {
      if (status != BluetoothGatt.GATT_SUCCESS) {
        events.emitLog(
          MeshLogLevel.WARN,
          "Characteristic read failed ${characteristicLabel(characteristic)} for ${gatt.device.address}: $status"
        )
        operationQueue.onOperationFinished()
        recordCurrentFailedAttempt(gatt)
        close(onFinished)
        return
      }
      events.emitLog(
        MeshLogLevel.DEBUG,
        "Characteristic read ${characteristicLabel(characteristic)} from ${gatt.device.address} bytes=${value.size}"
      )
      if (characteristic.uuid == MeshUuid.INV_VERSION_CHAR_UUID) {
        handleInventoryVersionRead(gatt, value, knownInventoryVersionId)
        operationQueue.onOperationFinished()
        return
      }
      val assembledValue = accumulateReadChunk(characteristic.uuid, value)
      val expectedLength = MeshFrameCodec.expectedFrameLength(assembledValue)
      if (value.isEmpty()) {
        events.emitLog(
          MeshLogLevel.WARN,
          "Characteristic read returned empty chunk ${characteristicLabel(characteristic)} from ${gatt.device.address}"
        )
        operationQueue.onOperationFinished()
        recordCurrentFailedAttempt(gatt)
        clearAccumulatedRead(characteristic.uuid)
        close(onFinished)
        return
      }
      if (expectedLength == null) {
        events.emitLog(
          MeshLogLevel.WARN,
          "Characteristic read invalid header ${characteristicLabel(characteristic)} from ${gatt.device.address}"
        )
        operationQueue.onOperationFinished()
        recordCurrentFailedAttempt(gatt)
        clearAccumulatedRead(characteristic.uuid)
        close(onFinished)
        return
      }
      if (assembledValue.size < expectedLength) {
        operationQueue.onOperationFinished()
        enqueueGattOperation(gatt, "continue ${characteristicLabel(characteristic)} read") {
          gatt.readCharacteristic(characteristic)
        }
        return
      }
      if (assembledValue.size > expectedLength) {
        events.emitLog(
          MeshLogLevel.WARN,
          "Characteristic read overflow ${characteristicLabel(characteristic)} from ${gatt.device.address}: bytes=${assembledValue.size} expected=$expectedLength"
        )
        operationQueue.onOperationFinished()
        recordCurrentFailedAttempt(gatt)
        clearAccumulatedRead(characteristic.uuid)
        close(onFinished)
        return
      }
      when (characteristic.uuid) {
        MeshUuid.INV_CHAR_UUID -> {
          clearAccumulatedRead(characteristic.uuid)
          handleInventoryRead(gatt, assembledValue)
        }
        MeshUuid.INV_PAGE_CHAR_UUID -> {
          clearAccumulatedRead(characteristic.uuid)
          handleInventoryPageRead(gatt, assembledValue)
        }
        MeshUuid.DATA_CHAR_UUID -> {
          clearAccumulatedRead(characteristic.uuid)
          handleDataRead(gatt, assembledValue)
        }
      }
      operationQueue.onOperationFinished()
    }

    override fun onCharacteristicWrite(
      gatt: BluetoothGatt,
      characteristic: BluetoothGattCharacteristic,
      status: Int
    ) {
      events.emitLog(
        MeshLogLevel.INFO,
        "Characteristic write ${characteristicLabel(characteristic)} for ${gatt.device.address} status=$status"
      )
      if (status != BluetoothGatt.GATT_SUCCESS) {
        recordCurrentFailedAttempt(gatt)
        close(onFinished)
        return
      }
      operationQueue.onOperationFinished()
      when (characteristic.uuid) {
        MeshUuid.REQ_CHAR_UUID,
        MeshUuid.REQ_BATCH_CHAR_UUID -> readNextData(gatt)
        MeshUuid.ACK_CHAR_UUID -> if (pendingRequestIds.isNotEmpty()) {
          readNextData(gatt)
        } else {
          continueAfterBatch(gatt, onFinished)
        }
      }
    }

    override fun onDescriptorWrite(
      gatt: BluetoothGatt,
      descriptor: BluetoothGattDescriptor,
      status: Int
    ) {
      operationQueue.onOperationFinished()
    }
  }

  private fun characteristicLabel(characteristic: BluetoothGattCharacteristic): String =
    when (characteristic.uuid) {
      MeshUuid.INV_CHAR_UUID -> "INV"
      MeshUuid.INV_VERSION_CHAR_UUID -> "INV_VERSION"
      MeshUuid.INV_PAGE_CHAR_UUID -> "INV_PAGE"
      MeshUuid.REQ_CHAR_UUID -> "REQ"
      MeshUuid.REQ_BATCH_CHAR_UUID -> "REQ_BATCH"
      MeshUuid.DATA_CHAR_UUID -> "DATA"
      MeshUuid.ACK_CHAR_UUID -> "ACK"
      else -> characteristic.uuid.toString()
    }

  @SuppressLint("MissingPermission")
  private fun handleInventoryVersionRead(gatt: BluetoothGatt, value: ByteArray, knownInventoryVersionId: Long?) {
    if (value.size != MeshAdvertiseMetadataCodec.WIRE_SIZE) {
      events.emitLog(MeshLogLevel.WARN, "INV_VERSION read failed from ${gatt.device.address}: invalid size=${value.size}")
      close()
      return
    }
    val versionId = ByteUtils.readUint32(value, 0)
    currentInventoryVersionId = versionId
    events.emitLog(MeshLogLevel.DEBUG, "INV_VERSION from ${gatt.device.address}: versionId=$versionId known=$knownInventoryVersionId")
    if (knownInventoryVersionId != null && knownInventoryVersionId == versionId) {
      peerInventoryWasCurrent = true
      close(metadataCurrent = true)
      return
    }
    peerInventoryWasCurrent = true
    drainState.clear()
    val inventoryCharacteristic =
      gatt.getService(MeshUuid.SERVICE_UUID)?.getCharacteristic(MeshUuid.INV_PAGE_CHAR_UUID)
        ?: gatt.getService(MeshUuid.SERVICE_UUID)?.getCharacteristic(MeshUuid.INV_CHAR_UUID)
        ?: return close()
    enqueueGattOperation(gatt, "inventory read") {
      gatt.readCharacteristic(inventoryCharacteristic)
    }
  }

  @SuppressLint("MissingPermission")
  private fun handleInventoryRead(gatt: BluetoothGatt, value: ByteArray) {
    val inv = runCatching { MeshFrameCodec.decodeInv(value) }.getOrElse {
      events.emitLog(MeshLogLevel.WARN, "INV decode failed from ${gatt.device.address}: bytes=${value.size} ${it.message}")
      close()
      return
    }
    val seenIds = seenMessageCache.seenMessageIds(inv.messageIds)
    val coolingDownIds = relayStore.retryCooldownMessageIds(inv.messageIds, gatt.device.address)
    if (inv.messageIds.any { messageId -> !seenIds.contains(messageId) }) {
      peerInventoryWasCurrent = false
    }
    events.emitLog(
      MeshLogLevel.DEBUG,
      "INV received from ${gatt.device.address}: ids=${inv.messageIds.size} seen=${seenIds.size} cooldown=${coolingDownIds.size}"
    )
    val requested = inv.messageIds.firstOrNull { !seenIds.contains(it) && !coolingDownIds.contains(it) }
      ?: run {
        events.emitLog(MeshLogLevel.DEBUG, "No new INV messages from ${gatt.device.address}")
        close(metadataCurrent = peerInventoryWasCurrent)
        return
      }
    pendingRequestIds.clear()
    pendingRequestIds.add(requested)
    val reqCharacteristic = gatt.getService(MeshUuid.SERVICE_UUID)?.getCharacteristic(MeshUuid.REQ_CHAR_UUID)
      ?: return close()
    val reqFrame = MeshFrameCodec.encodeReq(requested)
    enqueueGattOperation(gatt, "REQ write") { writeCharacteristic(gatt, reqCharacteristic, reqFrame) }
  }

  @SuppressLint("MissingPermission")
  private fun handleInventoryPageRead(gatt: BluetoothGatt, value: ByteArray) {
    val page = runCatching { MeshFrameCodec.decodeInventoryPage(value) }.getOrElse {
      events.emitLog(
        MeshLogLevel.WARN,
        "INV_PAGE decode failed from ${gatt.device.address}: bytes=${value.size} ${it.message}; falling back to INV"
      )
      fallbackToInventory(gatt)
      return
    }
    relayStore.upsertPeerInventoryCursor(gatt.device.address, page.nextCursor)
    val pageMessageIds = page.items.map { item -> item.messageId }
    val seenPageIds = seenMessageCache.seenMessageIds(pageMessageIds)
    val hasUnseenMessages = pageMessageIds.any { messageId -> !seenPageIds.contains(messageId) }
    if (hasUnseenMessages) {
      peerInventoryWasCurrent = false
    }
    val selected = selectPriorityAwareRequests(page.items, gatt.device.address)
    drainState.replacePageRequests(selected, page.hasMore)
    events.emitLog(
      MeshLogLevel.DEBUG,
      "INV_PAGE received from ${gatt.device.address}: cursor=${page.cursor} next=${page.nextCursor} hasMore=${page.hasMore} items=${page.items.size} selected=${selected.size}"
    )
    if (selected.isEmpty()) {
      events.emitLog(MeshLogLevel.DEBUG, "No new INV_PAGE messages from ${gatt.device.address}")
      continueAfterPageSelection(gatt)
      return
    }
    writeNextRequestBatch(gatt)
  }

  @SuppressLint("MissingPermission")
  private fun fallbackToInventory(gatt: BluetoothGatt) {
    val invCharacteristic = gatt.getService(MeshUuid.SERVICE_UUID)?.getCharacteristic(MeshUuid.INV_CHAR_UUID) ?: return close()
    enqueueGattOperation(gatt, "INV fallback read") { gatt.readCharacteristic(invCharacteristic) }
  }

  private fun selectPriorityAwareRequests(items: List<MeshFrame.InventoryPageItem>, peerAddress: String): List<String> {
    val messageIds = items.map { item -> item.messageId }
    val seenIds = seenMessageCache.seenMessageIds(messageIds)
    val coolingDownIds = relayStore.retryCooldownMessageIds(messageIds, peerAddress)
    return items
      .filter { item -> !seenIds.contains(item.messageId) }
      .filter { item -> !coolingDownIds.contains(item.messageId) }
      .sortedWith(
        compareBy<MeshFrame.InventoryPageItem> { item ->
          when (item.messageType) {
            2 -> 0
            3 -> 1
            else -> 2
          }
        }.thenBy { item -> item.createdAt }
      )
      .map { item -> item.messageId }
  }

  @SuppressLint("MissingPermission")
  private fun readNextData(gatt: BluetoothGatt) {
    if (pendingRequestIds.isEmpty()) {
      close()
      return
    }
    val dataCharacteristic = gatt.getService(MeshUuid.SERVICE_UUID)?.getCharacteristic(MeshUuid.DATA_CHAR_UUID) ?: return close()
    enqueueGattOperation(gatt, "DATA read") { gatt.readCharacteristic(dataCharacteristic) }
  }

  @SuppressLint("MissingPermission")
  private fun writeNextRequestBatch(gatt: BluetoothGatt) {
    val batch = drainState.dequeueNextBatch()
    if (batch.isEmpty()) {
      continueAfterPageSelection(gatt)
      return
    }
    val reqBatchCharacteristic = gatt.getService(MeshUuid.SERVICE_UUID)?.getCharacteristic(MeshUuid.REQ_BATCH_CHAR_UUID)
    if (reqBatchCharacteristic == null) {
      fallbackToInventory(gatt)
      return
    }
    pendingRequestIds.clear()
    pendingRequestIds.addAll(batch)
    val reqBatchFrame = MeshFrameCodec.encodeReqBatch(batch)
    enqueueGattOperation(gatt, "REQ_BATCH write") { writeCharacteristic(gatt, reqBatchCharacteristic, reqBatchFrame) }
  }

  @SuppressLint("MissingPermission")
  private fun continueAfterBatch(gatt: BluetoothGatt, onFinished: ((SyncResult) -> Unit)? = currentOnFinished) {
    when (drainState.nextContinuation()) {
      PeerSyncDrainState.Continuation.WRITE_NEXT_BATCH -> writeNextRequestBatch(gatt)
      PeerSyncDrainState.Continuation.READ_NEXT_PAGE -> continueAfterPageSelection(gatt)
      PeerSyncDrainState.Continuation.CLOSE -> close(onFinished, metadataCurrent = peerInventoryWasCurrent)
    }
  }

  @SuppressLint("MissingPermission")
  private fun continueAfterPageSelection(gatt: BluetoothGatt) {
    if (drainState.nextContinuation() == PeerSyncDrainState.Continuation.READ_NEXT_PAGE) {
      val inventoryCharacteristic =
        gatt.getService(MeshUuid.SERVICE_UUID)?.getCharacteristic(MeshUuid.INV_PAGE_CHAR_UUID)
          ?: gatt.getService(MeshUuid.SERVICE_UUID)?.getCharacteristic(MeshUuid.INV_CHAR_UUID)
          ?: return close(metadataCurrent = peerInventoryWasCurrent)
      enqueueGattOperation(gatt, "inventory page read") { gatt.readCharacteristic(inventoryCharacteristic) }
      return
    }
    close(metadataCurrent = peerInventoryWasCurrent)
  }

  @SuppressLint("MissingPermission")
  private fun handleDataRead(gatt: BluetoothGatt, value: ByteArray) {
    val expectedMessageId = pendingRequestIds.firstOrNull()
    val frame = runCatching { MeshFrameCodec.decodeData(value) }.getOrElse {
      events.emitLog(MeshLogLevel.WARN, "DATA decode failed from ${gatt.device.address}: bytes=${value.size} ${it.message}")
      if (expectedMessageId != null) {
        relayStore.markFailedAttempt(expectedMessageId, gatt.device.address)
        pendingRequestIds.remove(expectedMessageId)
        sendAck(gatt, AckResult.REJECTED, expectedMessageId)
      } else {
        close()
      }
      return
    }
    if (expectedMessageId != null && frame.messageId != expectedMessageId) {
      events.emitLog(
        MeshLogLevel.WARN,
        "DATA rejected from ${gatt.device.address}: expected=$expectedMessageId actual=${frame.messageId}"
      )
      relayStore.markFailedAttempt(expectedMessageId, gatt.device.address)
      pendingRequestIds.remove(expectedMessageId)
      sendAck(gatt, AckResult.REJECTED, expectedMessageId)
      return
    }
    val now = clock.nowSeconds()
    if (seenMessageCache.hasSeen(frame.messageId)) {
      events.emitLog(MeshLogLevel.DEBUG, "DATA duplicate ${frame.messageId} from ${gatt.device.address}")
      sendAck(gatt, AckResult.DUPLICATE, frame.messageId)
      return
    }
    val policy = runCatching { MeshMessagePolicy.get(frame.messageType) }.getOrElse {
      events.emitLog(MeshLogLevel.WARN, "DATA rejected ${frame.messageId}: unknown type ${frame.messageType}")
      sendAck(gatt, AckResult.REJECTED, frame.messageId)
      return
    }
    if (frame.payload.size > policy.maxPayloadBytes) {
      events.emitLog(
        MeshLogLevel.WARN,
        "DATA rejected ${frame.messageId}: payload ${frame.payload.size} > ${policy.maxPayloadBytes}"
      )
      sendAck(gatt, AckResult.REJECTED, frame.messageId)
      return
    }
    val localExpireAt = runCatching {
      MeshMessagePolicy.computeLocalExpireAt(frame.createdAt, now, now, frame.messageType)
    }.getOrElse {
      events.emitLog(MeshLogLevel.WARN, "DATA expired ${frame.messageId} from ${gatt.device.address}")
      sendAck(gatt, AckResult.EXPIRED, frame.messageId)
      return
    }
    seenMessageCache.markNew(frame.messageId, frame.messageType, frame.createdAt, now, localExpireAt, true, false, null)
    val relayCopy = relayStore.maybeStoreRelayCopy(frame, now)
    events.emitLog(
      MeshLogLevel.INFO,
      "DATA accepted ${frame.messageId} from ${gatt.device.address}: type=${frame.messageType} flags=${frame.flags} hop=${frame.hopCount} payloadBytes=${frame.payload.size} relayed=${relayCopy != null}"
    )
    val acceptedHopCount = relayCopy?.hopCount ?: (frame.hopCount + 1).coerceAtMost(255)
    onIncomingMessage(
      MeshIncomingMessage(
        messageId = frame.messageId,
        originNodeId = ByteUtils.bytesToHex(frame.originNodeId),
        type = frame.messageType,
        flags = frame.flags,
        hopCount = acceptedHopCount,
        createdAt = frame.createdAt,
        receivedAt = now,
        payload = frame.payload.toString(StandardCharsets.UTF_8)
      )
    )
    onStateChanged()
    events.emitLog(MeshLogLevel.INFO, "Received new message ${frame.messageId} from ${gatt.device.address}")
    sendAck(gatt, AckResult.NEW, frame.messageId)
  }

  @SuppressLint("MissingPermission")
  private fun sendAck(gatt: BluetoothGatt, result: AckResult, messageId: String) {
    pendingRequestIds.remove(messageId)
    val ackCharacteristic = gatt.getService(MeshUuid.SERVICE_UUID)?.getCharacteristic(MeshUuid.ACK_CHAR_UUID)
      ?: return close()
    val ackFrame = MeshFrameCodec.encodeAck(
      MeshFrame.Ack(
        result = result,
        messageId = messageId,
        receiverNodeId = nodeIdentityStore.getOriginNodeIdBytes()
      )
    )
    enqueueGattOperation(gatt, "ACK write") { writeCharacteristic(gatt, ackCharacteristic, ackFrame) }
  }

  @SuppressLint("MissingPermission")
  fun stop() {
    close(null)
  }

  @SuppressLint("MissingPermission")
  fun close(
    onFinished: ((SyncResult) -> Unit)? = currentOnFinished,
    metadataCurrent: Boolean = false
  ) {
    if (closing) {
      return
    }
    closing = true
    timeout.cancel()
    operationQueue.clear()
    pendingRequestIds.clear()
    drainState.clear()
    pendingInventoryRead.reset()
    pendingDataRead.reset()
    currentGatt?.close()
    currentGatt = null
    currentOnFinished = null
    peerInventoryWasCurrent = false
    val result = SyncResult(metadataCurrent, currentInventoryVersionId)
    currentInventoryVersionId = null
    onFinished?.invoke(result)
  }

  private fun enqueueGattOperation(gatt: BluetoothGatt, label: String, operation: () -> Boolean) {
    operationQueue.enqueueStarted(
      operation = operation,
      onStartFailed = {
        events.emitLog(MeshLogLevel.WARN, "$label did not start for ${gatt.device.address}")
        recordCurrentFailedAttempt(gatt)
        close()
      }
    )
  }

  private fun recordCurrentFailedAttempt(gatt: BluetoothGatt) {
    pendingRequestIds.firstOrNull()?.let { messageId ->
      relayStore.markFailedAttempt(messageId, gatt.device.address)
    }
  }

  @SuppressLint("MissingPermission")
  private fun writeCharacteristic(
    gatt: BluetoothGatt,
    characteristic: BluetoothGattCharacteristic,
    value: ByteArray
  ): Boolean {
    characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      gatt.writeCharacteristic(
        characteristic,
        value,
        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
      ) == BluetoothStatusCodes.SUCCESS
    } else {
      writeCharacteristicLegacy(gatt, characteristic, value)
    }
  }

  @Suppress("DEPRECATION")
  @SuppressLint("MissingPermission")
  private fun writeCharacteristicLegacy(
    gatt: BluetoothGatt,
    characteristic: BluetoothGattCharacteristic,
    value: ByteArray
  ): Boolean {
    characteristic.value = value
    return gatt.writeCharacteristic(characteristic)
  }

  private fun accumulateReadChunk(uuid: java.util.UUID, value: ByteArray): ByteArray {
    val buffer = when (uuid) {
      MeshUuid.INV_CHAR_UUID,
      MeshUuid.INV_PAGE_CHAR_UUID -> pendingInventoryRead
      MeshUuid.DATA_CHAR_UUID -> pendingDataRead
      else -> return value
    }
    buffer.write(value)
    return buffer.toByteArray()
  }

  private fun clearAccumulatedRead(uuid: java.util.UUID) {
    when (uuid) {
      MeshUuid.INV_CHAR_UUID,
      MeshUuid.INV_PAGE_CHAR_UUID -> pendingInventoryRead.reset()
      MeshUuid.DATA_CHAR_UUID -> pendingDataRead.reset()
    }
  }
}
