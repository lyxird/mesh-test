package com.offlinemesh.reactnative

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context

class BleMeshTransport(
  context: Context,
  private val relayStore: RelayStore,
  private val seenMessageCache: SeenMessageCache,
  private val nodeIdentityStore: NodeIdentityStore,
  private val events: MeshEvents,
  private val clock: Clock,
  private val onIncomingMessage: (MeshIncomingMessage) -> Unit,
  private val onStateChanged: () -> Unit
) {
  private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
  private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter
  private var activeClientConnectionAddress: String? = null
  private var powerMode: MeshPowerMode = MeshPowerMode.BALANCED
  private var isStarted = false
  private val nearbyPeers = mutableMapOf<String, Long>()
  private val currentAdvertiseMetadataByAddress = mutableMapOf<String, MeshAdvertiseMetadata>()

  private val advertiser = BleAdvertiser(bluetoothAdapter, events)
  private val server = BleGattServer(context, bluetoothAdapter, relayStore, events, ::refreshAdvertising)
  private val client = BleGattClient(
    context,
    seenMessageCache,
    relayStore,
    nodeIdentityStore,
    events,
    clock,
    onIncomingMessage,
    onStateChanged
  )
  private val scanner = BleScanner(
    bluetoothAdapter,
    events,
    powerProfile = { MeshPowerPolicy.get(powerMode) },
    hasInventory = { relayStore.activeInventoryCount(clock.nowSeconds()) > 0 },
    isPeerMetadataCurrent = ::isPeerMetadataCurrent,
    onDeviceDiscovered = ::handleDiscoveredDevice
  )

  private fun isPeerMetadataCurrent(peerAddress: String, metadata: MeshAdvertiseMetadata): Boolean =
    currentAdvertiseMetadataByAddress[peerAddress] == metadata

  private fun handleDiscoveredDevice(
    device: android.bluetooth.BluetoothDevice,
    metadata: MeshAdvertiseMetadata?
  ) {
    val now = System.currentTimeMillis()
    nearbyPeers[device.address] = now
    pruneNearbyPeers(now)
    onStateChanged()
    if (activeClientConnectionAddress != null) {
      return
    }
    activeClientConnectionAddress = device.address
    scanner.pauseForSync()
    val knownInventoryVersionId = currentAdvertiseMetadataByAddress[device.address]?.inventoryVersionId
    client.syncPeer(device, knownInventoryVersionId) { result ->
      activeClientConnectionAddress = null
      if (result.inventoryWasCurrent && result.inventoryVersionId != null) {
        currentAdvertiseMetadataByAddress[device.address] =
          MeshAdvertiseMetadata(result.inventoryVersionId)
      } else {
        currentAdvertiseMetadataByAddress.remove(device.address)
      }
      if (isStarted) {
        refreshAdvertising()
        scanner.resumeAfterSync()
      }
      onStateChanged()
    }
  }

  private fun requireBluetoothReady() {
    val adapter = bluetoothAdapter ?: error("Bluetooth adapter unavailable")
    check(adapter.isEnabled) { "Bluetooth is disabled" }
  }

  fun start() {
    requireBluetoothReady()
    isStarted = true
    server.start()
    scanner.start()
    refreshAdvertising()
    onStateChanged()
  }

  fun stop() {
    isStarted = false
    client.stop()
    scanner.stop()
    advertiser.stop()
    server.stop()
    activeClientConnectionAddress = null
    nearbyPeers.clear()
    currentAdvertiseMetadataByAddress.clear()
    onStateChanged()
  }

  fun refreshAdvertising() {
    val metadata = relayStore.advertiseMetadata(clock.nowSeconds())
    advertiser.startIfNeeded(
      isStarted && metadata != null,
      MeshPowerPolicy.get(powerMode),
      metadata
    )
    scanner.restart()
  }

  fun setPowerMode(mode: MeshPowerMode) {
    powerMode = mode
    if (advertiser.isAdvertising) {
      advertiser.stop()
    }
    refreshAdvertising()
    events.emitLog(MeshLogLevel.INFO, "Power mode set to ${mode.wireValue}")
  }

  fun getPowerMode(): MeshPowerMode = powerMode

  fun clearPeerAdvertiseMetadataCache() {
    currentAdvertiseMetadataByAddress.clear()
  }

  fun isScanning(): Boolean = scanner.isScanning
  fun isAdvertising(): Boolean = advertiser.isAdvertising

  fun nearbyPeerCount(): Int {
    val now = System.currentTimeMillis()
    pruneNearbyPeers(now)
    return nearbyPeers.size
  }

  private fun pruneNearbyPeers(nowMs: Long) {
    nearbyPeers.entries.removeAll { nowMs - it.value > NEARBY_PEER_TTL_MS }
  }

  companion object {
    private const val NEARBY_PEER_TTL_MS = 60_000L
  }
}
