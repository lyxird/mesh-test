package com.offlinemesh.reactnative

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context

class BleGattServer(
  private val context: Context,
  private val bluetoothAdapter: BluetoothAdapter?,
  private val relayStore: RelayStore,
  private val events: MeshEvents,
  private val onInventoryChanged: () -> Unit
) {
  private data class ReadResponse(val status: Int, val value: ByteArray)

  private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
  private var gattServer: BluetoothGattServer? = null
  private val requestedMessageIdsByPeer = mutableMapOf<String, MutableList<String>>()
  private val preparedInvByPeer = mutableMapOf<String, ByteArray>()
  private val preparedInvPageByPeer = mutableMapOf<String, ByteArray>()
  private val preparedDataByPeer = mutableMapOf<String, ByteArray>()
  private val manualInvCursorByPeer = mutableMapOf<String, Int>()
  private val manualInvPageCursorByPeer = mutableMapOf<String, Int>()
  private val manualDataCursorByPeer = mutableMapOf<String, Int>()
  private val lastPreparedAtByPeer = mutableMapOf<String, Long>()

  @SuppressLint("MissingPermission")
  fun start() {
    if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled || gattServer != null) {
      return
    }
    gattServer = bluetoothManager.openGattServer(context, callback)?.apply {
      addService(createService())
    }
    events.emitLog(MeshLogLevel.INFO, "GATT server started")
  }

  @SuppressLint("MissingPermission")
  fun stop() {
    gattServer?.close()
    gattServer = null
    requestedMessageIdsByPeer.clear()
    preparedInvByPeer.clear()
    preparedInvPageByPeer.clear()
    preparedDataByPeer.clear()
    manualInvCursorByPeer.clear()
    manualInvPageCursorByPeer.clear()
    manualDataCursorByPeer.clear()
    lastPreparedAtByPeer.clear()
    events.emitLog(MeshLogLevel.INFO, "GATT server stopped")
  }

  fun clearPeer(peerAddress: String) {
    requestedMessageIdsByPeer.remove(peerAddress)
    preparedInvByPeer.remove(peerAddress)
    preparedInvPageByPeer.remove(peerAddress)
    preparedDataByPeer.remove(peerAddress)
    manualInvCursorByPeer.remove(peerAddress)
    manualInvPageCursorByPeer.remove(peerAddress)
    manualDataCursorByPeer.remove(peerAddress)
    lastPreparedAtByPeer.remove(peerAddress)
    relayStore.clearPendingAck(peerAddress)
  }

  fun clearStalePeers(nowMs: Long = System.currentTimeMillis()) {
    val stalePeers = lastPreparedAtByPeer.filterValues { timestamp -> nowMs - timestamp > PEER_SYNC_TIMEOUT_MS }
      .keys
      .toList()
    stalePeers.forEach(::clearPeer)
  }

  private fun createService(): BluetoothGattService {
    val service = BluetoothGattService(MeshUuid.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
    service.addCharacteristic(
      BluetoothGattCharacteristic(
        MeshUuid.INV_VERSION_CHAR_UUID,
        BluetoothGattCharacteristic.PROPERTY_READ,
        BluetoothGattCharacteristic.PERMISSION_READ
      )
    )
    service.addCharacteristic(
      BluetoothGattCharacteristic(
        MeshUuid.INV_CHAR_UUID,
        BluetoothGattCharacteristic.PROPERTY_READ,
        BluetoothGattCharacteristic.PERMISSION_READ
      )
    )
    service.addCharacteristic(
      BluetoothGattCharacteristic(
        MeshUuid.REQ_CHAR_UUID,
        BluetoothGattCharacteristic.PROPERTY_WRITE,
        BluetoothGattCharacteristic.PERMISSION_WRITE
      )
    )
    service.addCharacteristic(
      BluetoothGattCharacteristic(
        MeshUuid.DATA_CHAR_UUID,
        BluetoothGattCharacteristic.PROPERTY_READ,
        BluetoothGattCharacteristic.PERMISSION_READ
      )
    )
    service.addCharacteristic(
      BluetoothGattCharacteristic(
        MeshUuid.ACK_CHAR_UUID,
        BluetoothGattCharacteristic.PROPERTY_WRITE,
        BluetoothGattCharacteristic.PERMISSION_WRITE
      )
    )
    service.addCharacteristic(
      BluetoothGattCharacteristic(
        MeshUuid.INV_PAGE_CHAR_UUID,
        BluetoothGattCharacteristic.PROPERTY_READ,
        BluetoothGattCharacteristic.PERMISSION_READ
      )
    )
    service.addCharacteristic(
      BluetoothGattCharacteristic(
        MeshUuid.REQ_BATCH_CHAR_UUID,
        BluetoothGattCharacteristic.PROPERTY_WRITE,
        BluetoothGattCharacteristic.PERMISSION_WRITE
      )
    )
    return service
  }

  private val callback = object : BluetoothGattServerCallback() {
    @SuppressLint("MissingPermission")
    override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
      if (newState == BluetoothProfile.STATE_CONNECTED) {
        events.emitLog(MeshLogLevel.INFO, "GATT server peer connected ${device.address} status=$status")
      }
      if (newState == BluetoothProfile.STATE_DISCONNECTED) {
        events.emitLog(MeshLogLevel.INFO, "GATT server peer disconnected ${device.address} status=$status")
        clearPeer(device.address)
      }
    }

    @SuppressLint("MissingPermission")
    override fun onCharacteristicReadRequest(
      device: BluetoothDevice,
      requestId: Int,
      offset: Int,
      characteristic: BluetoothGattCharacteristic
    ) {
      val response = when (characteristic.uuid) {
        MeshUuid.INV_VERSION_CHAR_UUID -> ReadResponse(BluetoothGatt.GATT_SUCCESS, readInventoryVersion())
        MeshUuid.INV_CHAR_UUID -> ReadResponse(BluetoothGatt.GATT_SUCCESS, readInventory(device.address, offset))
        MeshUuid.INV_PAGE_CHAR_UUID -> ReadResponse(BluetoothGatt.GATT_SUCCESS, readInventoryPage(device.address, offset))
        MeshUuid.DATA_CHAR_UUID -> readData(device.address, offset)
        else -> ReadResponse(BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, ByteArray(0))
      }
      events.emitLog(
        MeshLogLevel.DEBUG,
        "GATT read ${characteristicLabel(characteristic)} from ${device.address} offset=$offset status=${response.status} bytes=${response.value.size}"
      )
      gattServer?.sendResponse(device, requestId, response.status, offset, response.value)
    }

    override fun onCharacteristicWriteRequest(
      device: BluetoothDevice,
      requestId: Int,
      characteristic: BluetoothGattCharacteristic,
      preparedWrite: Boolean,
      responseNeeded: Boolean,
      offset: Int,
      value: ByteArray
    ) {
      events.emitLog(
        MeshLogLevel.DEBUG,
        "GATT write ${characteristicLabel(characteristic)} from ${device.address} offset=$offset bytes=${value.size}"
      )
      when (characteristic.uuid) {
        MeshUuid.REQ_CHAR_UUID -> handleReq(device.address, value)
        MeshUuid.REQ_BATCH_CHAR_UUID -> handleReqBatch(device.address, value)
        MeshUuid.ACK_CHAR_UUID -> handleAck(device.address, value)
      }
      if (responseNeeded) {
        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, byteArrayOf())
      }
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

  private fun readInventory(peerAddress: String, offset: Int): ByteArray {
    clearStalePeers()
    val prepared = preparedInvByPeer.getOrPut(peerAddress) {
      val inventory = relayStore.inventory(System.currentTimeMillis() / 1000L)
      lastPreparedAtByPeer[peerAddress] = System.currentTimeMillis()
      events.emitLog(MeshLogLevel.DEBUG, "Preparing INV for $peerAddress with ${inventory.size} ids")
      MeshFrameCodec.encodeInv(inventory)
    }
    val slice = nextPreparedChunk(peerAddress, offset, prepared, manualInvCursorByPeer)
    if (isReadComplete(peerAddress, offset, slice.size, prepared.size, manualInvCursorByPeer)) {
      preparedInvByPeer.remove(peerAddress)
      manualInvCursorByPeer.remove(peerAddress)
    }
    return slice
  }

  private fun readInventoryVersion(): ByteArray =
    ByteUtils.writeUint32(relayStore.advertiseMetadata(System.currentTimeMillis() / 1000L)?.inventoryVersionId ?: 0L)

  private fun handleReq(peerAddress: String, value: ByteArray) {
    val frame = runCatching { MeshFrameCodec.decodeReq(value) }.getOrNull() ?: return
    requestedMessageIdsByPeer[peerAddress] = mutableListOf(frame.messageId)
    preparedDataByPeer.remove(peerAddress)
    manualDataCursorByPeer.remove(peerAddress)
    lastPreparedAtByPeer[peerAddress] = System.currentTimeMillis()
    events.emitLog(MeshLogLevel.INFO, "REQ received from $peerAddress for ${frame.messageId}")
  }

  private fun readInventoryPage(peerAddress: String, offset: Int): ByteArray {
    clearStalePeers()
    val prepared = preparedInvPageByPeer.getOrPut(peerAddress) {
      val page = relayStore.inventoryPage(peerAddress, System.currentTimeMillis() / 1000L)
      lastPreparedAtByPeer[peerAddress] = System.currentTimeMillis()
      events.emitLog(MeshLogLevel.DEBUG, "Preparing inventory page for $peerAddress with ${page.items.size} items")
      MeshFrameCodec.encodeInventoryPage(page)
    }
    val slice = nextPreparedChunk(peerAddress, offset, prepared, manualInvPageCursorByPeer)
    if (isReadComplete(peerAddress, offset, slice.size, prepared.size, manualInvPageCursorByPeer)) {
      preparedInvPageByPeer.remove(peerAddress)
      manualInvPageCursorByPeer.remove(peerAddress)
    }
    return slice
  }

  private fun handleReqBatch(peerAddress: String, value: ByteArray) {
    val frame = runCatching { MeshFrameCodec.decodeReqBatch(value) }.getOrNull() ?: return
    requestedMessageIdsByPeer[peerAddress] = frame.messageIds.toMutableList()
    preparedDataByPeer.remove(peerAddress)
    manualDataCursorByPeer.remove(peerAddress)
    lastPreparedAtByPeer[peerAddress] = System.currentTimeMillis()
    events.emitLog(MeshLogLevel.INFO, "REQ_BATCH received from $peerAddress with ${frame.messageIds.size} ids")
  }

  private fun readData(peerAddress: String, offset: Int): ReadResponse {
    clearStalePeers()
    val requestedIds = requestedMessageIdsByPeer[peerAddress] ?: return ReadResponse(BluetoothGatt.GATT_FAILURE, ByteArray(0))
    val requestedId = requestedIds.firstOrNull() ?: return ReadResponse(BluetoothGatt.GATT_FAILURE, ByteArray(0))
    val payload = relayStore.getRelayPayload(requestedId) ?: return ReadResponse(BluetoothGatt.GATT_FAILURE, ByteArray(0))
    val payloadBytes = payload.payload ?: return ReadResponse(BluetoothGatt.GATT_FAILURE, ByteArray(0))
    if (payload.localExpireAt <= System.currentTimeMillis() / 1000L || payload.terminalFanoutClosed) {
      return ReadResponse(BluetoothGatt.GATT_FAILURE, ByteArray(0))
    }
    val prepared = preparedDataByPeer.getOrPut(peerAddress) {
      lastPreparedAtByPeer[peerAddress] = System.currentTimeMillis()
      events.emitLog(MeshLogLevel.INFO, "Preparing DATA for $peerAddress and $requestedId")
      MeshFrameCodec.encodeData(
        MeshFrame.Data(
          messageType = payload.messageType,
          flags = payload.flags,
          hopCount = payload.hopCount,
          createdAt = payload.createdAt,
          messageId = payload.messageId,
          originNodeId = payload.originNodeId,
          payload = payloadBytes
        )
      )
    }
    if (offset == 0) {
      relayStore.upsertPendingAck(peerAddress, requestedId)
    }
    val slice = nextPreparedChunk(peerAddress, offset, prepared, manualDataCursorByPeer)
    if (isReadComplete(peerAddress, offset, slice.size, prepared.size, manualDataCursorByPeer)) {
      preparedDataByPeer.remove(peerAddress)
      manualDataCursorByPeer.remove(peerAddress)
      requestedIds.removeAt(0)
      if (requestedIds.isEmpty()) {
        requestedMessageIdsByPeer.remove(peerAddress)
      }
    }
    return ReadResponse(BluetoothGatt.GATT_SUCCESS, slice)
  }

  private fun nextPreparedChunk(
    peerAddress: String,
    offset: Int,
    prepared: ByteArray,
    manualCursorByPeer: MutableMap<String, Int>
  ): ByteArray {
    if (offset > 0) {
      return ByteUtils.sliceWindow(prepared, offset, MANUAL_READ_CHUNK_SIZE)
    }
    val cursor = manualCursorByPeer[peerAddress] ?: 0
    val slice = ByteUtils.sliceWindow(prepared, cursor, MANUAL_READ_CHUNK_SIZE)
    val nextCursor = cursor + slice.size
    if (nextCursor in 1 until prepared.size) {
      manualCursorByPeer[peerAddress] = nextCursor
    } else {
      manualCursorByPeer.remove(peerAddress)
    }
    return slice
  }

  private fun isReadComplete(
    peerAddress: String,
    offset: Int,
    servedSize: Int,
    totalSize: Int,
    manualCursorByPeer: Map<String, Int>
  ): Boolean {
    if (offset > 0) {
      return offset + servedSize >= totalSize
    }
    val nextCursor = manualCursorByPeer[peerAddress]
    return nextCursor == null
  }

  companion object {
    private const val MANUAL_READ_CHUNK_SIZE = 20
  }

  private fun handleAck(peerAddress: String, value: ByteArray) {
    val frame = runCatching { MeshFrameCodec.decodeAck(value) }.getOrNull() ?: return
    val pendingAck = relayStore.pendingAck(peerAddress)
    if (pendingAck == null || pendingAck != frame.messageId) {
      events.emitLog(MeshLogLevel.WARN, "Ignoring mismatched ACK for $peerAddress")
      return
    }
    events.emitLog(MeshLogLevel.INFO, "ACK ${frame.result.name} from $peerAddress for ${frame.messageId}")
    relayStore.recordAck(peerAddress, frame.messageId, ByteUtils.bytesToHex(frame.receiverNodeId), frame.result)
    onInventoryChanged()
  }
}
