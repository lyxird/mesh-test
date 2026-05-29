import Foundation

final class MeshManager {
  private let clock: Clock
  private let nodeIdentityStore = NodeIdentityStore()
  private let store = MeshStore()
  private lazy var relayStore = RelayStore(store: store, clock: clock)
  private lazy var transport = BleMeshTransport(
    relayStore: relayStore,
    nodeIdentityStore: nodeIdentityStore,
    clock: clock,
    onIncomingMessage: handleIncomingMessage(_:),
    onStateChanged: emitStatus
  )

  private var running = false
  private var powerMode: MeshPowerMode = .balanced

  init(clock: Clock = SystemClock()) {
    self.clock = clock
  }

  func getOrCreateNodeId() -> String {
    nodeIdentityStore.getOrCreateNodeId()
  }

  func getStatus() -> MeshStatusModel {
    MeshStatusModel(
      isRunning: running,
      isScanning: running ? transport.isScanning : false,
      isAdvertising: running ? transport.isAdvertising : false,
      nodeId: getOrCreateNodeId(),
      activeInventoryCount: relayStore.activeInventoryCount(now: clock.nowSeconds()),
      hasPriorityMessage: relayStore.hasPriorityMessage(now: clock.nowSeconds()),
      powerMode: powerMode.rawValue,
      nearbyPeerCount: running ? transport.nearbyPeerCount() : 0
    )
  }

  func getPowerMode() -> String {
    powerMode.rawValue
  }

  func setPowerMode(_ mode: String) {
    powerMode = MeshPowerMode.fromWireValue(mode)
    transport.setPowerMode(powerMode)
    emitStatus()
  }

  func start() {
    guard !running else { return }
    running = true
    transport.start()
    emitStatus()
    MeshEvents.postLog(.info, "iOS mesh manager started")
  }

  func stop() {
    guard running else { return }
    transport.stop()
    running = false
    emitStatus()
    MeshEvents.postLog(.info, "iOS mesh manager stopped")
  }

  func sendMessage(type: Int, payload: String, flags: Int) throws -> MeshIncomingMessageModel {
    let policy = try MeshMessagePolicy.get(type)
    if type == 3 && !(1...3).contains(flags) {
      throw NSError(domain: "OfflineMesh", code: 16, userInfo: [NSLocalizedDescriptionKey: "Status message requires flag 1, 2, or 3"])
    }
    let payloadData = Data(payload.utf8)
    guard payloadData.count <= policy.maxPayloadBytes else {
      throw NSError(domain: "OfflineMesh", code: 17, userInfo: [NSLocalizedDescriptionKey: "Payload exceeds maxPayloadBytes"])
    }
    let messageId = UUID().uuidString.lowercased()
    let relay = try relayStore.storeOriginMessage(
      messageType: type,
      flags: flags,
      messageId: messageId,
      originNodeId: nodeIdentityStore.originNodeIdBytes(),
      payload: payloadData
    )
    let message = MeshIncomingMessageModel(
      messageId: messageId,
      originNodeId: relay.originNodeIdHex,
      type: type,
      flags: flags,
      hopCount: relay.hopCount,
      createdAt: relay.createdAt,
      receivedAt: relay.firstSeenAt,
      payload: payload
    )
    emitStatus()
    transport.refreshAdvertising()
    return message
  }

  func getStoredMessages() -> [MeshIncomingMessageModel] {
    relayStore.activeRelayPayloads(now: clock.nowSeconds()).compactMap { relay in
      guard
        let payloadBase64 = relay.payloadBase64,
        let payloadData = Data(base64Encoded: payloadBase64),
        let payload = String(data: payloadData, encoding: .utf8)
      else {
        return nil
      }
      return MeshIncomingMessageModel(
        messageId: relay.messageId,
        originNodeId: relay.originNodeIdHex,
        type: relay.messageType,
        flags: relay.flags,
        hopCount: relay.hopCount,
        createdAt: relay.createdAt,
        receivedAt: relay.firstSeenAt,
        payload: payload
      )
    }
  }

  func clearExpired() {
    relayStore.clearExpired(now: clock.nowSeconds())
    transport.clearPeerAdvertiseMetadataCache()
    emitStatus()
    transport.refreshAdvertising()
  }

  func clearAllLocalStateForDebug() {
    relayStore.clearAll()
    transport.clearPeerAdvertiseMetadataCache()
    emitStatus()
    transport.refreshAdvertising()
  }

  private func handleIncomingMessage(_ message: MeshIncomingMessageModel) {
    MeshEvents.post(name: MeshEvents.message, payload: message.toDictionary())
  }

  private func emitStatus() {
    MeshEvents.post(name: MeshEvents.status, payload: getStatus().toDictionary())
  }
}
