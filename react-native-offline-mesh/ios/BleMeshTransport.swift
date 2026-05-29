import CoreBluetooth
import Foundation

final class BleMeshTransport: NSObject {
  private let relayStore: RelayStore
  private let nodeIdentityStore: NodeIdentityStore
  private let clock: Clock
  private let onIncomingMessage: (MeshIncomingMessageModel) -> Void
  private let onStateChanged: () -> Void

  private lazy var centralManager = CBCentralManager(delegate: self, queue: nil)
  private lazy var peripheralManager = CBPeripheralManager(delegate: self, queue: nil)

  private var activePeripheral: CBPeripheral?
  private var activeAdvertiseMetadata: MeshAdvertiseMetadata?
  private var activePeerInventoryWasCurrent = false
  private var currentAdvertiseMetadataByPeer: [String: MeshAdvertiseMetadata] = [:]
  private var currentInventoryVersionId: Int?
  private var invCharacteristic: CBCharacteristic?
  private var invVersionCharacteristic: CBCharacteristic?
  private var invPageCharacteristic: CBCharacteristic?
  private var reqCharacteristic: CBCharacteristic?
  private var reqBatchCharacteristic: CBCharacteristic?
  private var dataCharacteristic: CBCharacteristic?
  private var ackCharacteristic: CBCharacteristic?
  private var lastAttemptByPeripheralId: [String: TimeInterval] = [:]

  private var reqByPeer: [String: [String]] = [:]
  private var preparedInvByPeer: [String: Data] = [:]
  private var preparedInvPageByPeer: [String: Data] = [:]
  private var preparedDataByPeer: [String: Data] = [:]
  private var manualInvCursorByPeer: [String: Int] = [:]
  private var manualInvPageCursorByPeer: [String: Int] = [:]
  private var manualDataCursorByPeer: [String: Int] = [:]
  private var lastPreparedAtByPeer: [String: TimeInterval] = [:]
  private var pendingIncomingMessageId: String?
  private var pendingRequestIds: [String] = []
  private var deferredRequestIds: [String] = []
  private var hasMoreInventoryPages = false
  private var pendingInventoryRead = Data()
  private var pendingDataRead = Data()
  private var operationTimeout: DispatchWorkItem?
  private var peerSyncTimeout: DispatchWorkItem?
  private var scanCycleWorkItem: DispatchWorkItem?
  private var shouldScan = false
  private var powerMode: MeshPowerMode = .balanced
  private var nearbyPeers: [String: TimeInterval] = [:]

  private var mutableInvCharacteristic: CBMutableCharacteristic?
  private var mutableInvVersionCharacteristic: CBMutableCharacteristic?
  private var mutableInvPageCharacteristic: CBMutableCharacteristic?
  private var mutableReqCharacteristic: CBMutableCharacteristic?
  private var mutableReqBatchCharacteristic: CBMutableCharacteristic?
  private var mutableDataCharacteristic: CBMutableCharacteristic?
  private var mutableAckCharacteristic: CBMutableCharacteristic?

  private(set) var isScanning = false
  private(set) var isAdvertising = false

  init(
    relayStore: RelayStore,
    nodeIdentityStore: NodeIdentityStore,
    clock: Clock,
    onIncomingMessage: @escaping (MeshIncomingMessageModel) -> Void,
    onStateChanged: @escaping () -> Void
  ) {
    self.relayStore = relayStore
    self.nodeIdentityStore = nodeIdentityStore
    self.clock = clock
    self.onIncomingMessage = onIncomingMessage
    self.onStateChanged = onStateChanged
    super.init()
  }

  func start() {
    shouldScan = true
    refreshAdvertising()
    restartScanningCycle()
    setupPeripheralServiceIfPossible()
    onStateChanged()
  }

  func stop() {
    shouldScan = false
    scanCycleWorkItem?.cancel()
    scanCycleWorkItem = nil
    centralManager.stopScan()
    isScanning = false
    cancelTimeouts()
    if let peripheral = activePeripheral {
      centralManager.cancelPeripheralConnection(peripheral)
    }
    activePeripheral = nil
    pendingIncomingMessageId = nil
    pendingRequestIds.removeAll()
    deferredRequestIds.removeAll()
    hasMoreInventoryPages = false
    reqByPeer.removeAll()
    preparedInvByPeer.removeAll()
    preparedInvPageByPeer.removeAll()
    preparedDataByPeer.removeAll()
    manualInvCursorByPeer.removeAll()
    manualInvPageCursorByPeer.removeAll()
    manualDataCursorByPeer.removeAll()
    lastPreparedAtByPeer.removeAll()
    clearAccumulatedReads()
    activeAdvertiseMetadata = nil
    activePeerInventoryWasCurrent = false
    currentInventoryVersionId = nil
    currentAdvertiseMetadataByPeer.removeAll()
    nearbyPeers.removeAll()
    stopAdvertising()
    onStateChanged()
  }

  func refreshAdvertising() {
    let metadata = relayStore.advertiseMetadata(now: clock.nowSeconds())
    if shouldScan && metadata != nil {
      startAdvertisingIfPossible()
    } else {
      stopAdvertising()
    }
    if shouldScan && activePeripheral == nil {
      restartScanningCycle()
    }
    onStateChanged()
  }

  func setPowerMode(_ mode: MeshPowerMode) {
    powerMode = mode
    restartScanningCycle()
    MeshEvents.postLog(.info, "iOS power mode set to \(mode.rawValue)")
    onStateChanged()
  }

  func clearPeerAdvertiseMetadataCache() {
    currentAdvertiseMetadataByPeer.removeAll()
  }

  func nearbyPeerCount() -> Int {
    let now = Date().timeIntervalSince1970
    pruneNearbyPeers(now: now)
    return nearbyPeers.count
  }

  private func setupPeripheralServiceIfPossible() {
    guard peripheralManager.state == .poweredOn else { return }
    let inv = CBMutableCharacteristic(
      type: MeshUuid.invVersion,
      properties: [.read],
      value: nil,
      permissions: [.readable]
    )
    let invState = CBMutableCharacteristic(
      type: MeshUuid.inv,
      properties: [.read],
      value: nil,
      permissions: [.readable]
    )
    let req = CBMutableCharacteristic(
      type: MeshUuid.req,
      properties: [.write],
      value: nil,
      permissions: [.writeable]
    )
    let data = CBMutableCharacteristic(
      type: MeshUuid.data,
      properties: [.read],
      value: nil,
      permissions: [.readable]
    )
    let ack = CBMutableCharacteristic(
      type: MeshUuid.ack,
      properties: [.write],
      value: nil,
      permissions: [.writeable]
    )
    let invPage = CBMutableCharacteristic(
      type: MeshUuid.invPage,
      properties: [.read],
      value: nil,
      permissions: [.readable]
    )
    let reqBatch = CBMutableCharacteristic(
      type: MeshUuid.reqBatch,
      properties: [.write],
      value: nil,
      permissions: [.writeable]
    )
    let service = CBMutableService(type: MeshUuid.service, primary: true)
    service.characteristics = [inv, invState, req, data, ack, invPage, reqBatch]
    peripheralManager.removeAllServices()
    peripheralManager.add(service)
    mutableInvVersionCharacteristic = inv
    mutableInvCharacteristic = invState
    mutableInvPageCharacteristic = invPage
    mutableReqCharacteristic = req
    mutableReqBatchCharacteristic = reqBatch
    mutableDataCharacteristic = data
    mutableAckCharacteristic = ack
  }

  private func startAdvertisingIfPossible() {
    guard peripheralManager.state == .poweredOn else { return }
    guard !isAdvertising else { return }
    peripheralManager.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [MeshUuid.service]])
    isAdvertising = true
    MeshEvents.postLog(.info, "iOS advertising started")
  }

  private func stopAdvertising() {
    guard isAdvertising else { return }
    peripheralManager.stopAdvertising()
    isAdvertising = false
    MeshEvents.postLog(.info, "iOS advertising stopped")
  }

  private func restartScanningCycle() {
    guard shouldScan else { return }
    scanCycleWorkItem?.cancel()
    scanCycleWorkItem = nil
    if isScanning {
      centralManager.stopScan()
      isScanning = false
    }
    scheduleScanCycle(after: 0)
  }

  private func scheduleScanCycle(after delay: TimeInterval) {
    guard shouldScan else { return }
    let work = DispatchWorkItem { [weak self] in
      self?.startScanWindow()
    }
    scanCycleWorkItem = work
    DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
  }

  private func startScanWindow() {
    guard shouldScan else { return }
    guard activePeripheral == nil else { return }
    let profile = MeshPowerPolicy.get(powerMode)
    startScanningIfPossible()
    guard !profile.continuousScan else { return }
    let hasInventory = relayStore.activeInventoryCount(now: clock.nowSeconds()) > 0
    let windowSeconds = hasInventory ? profile.inventoryScanWindowSeconds : profile.scanWindowSeconds
    let pauseSeconds = hasInventory ? profile.inventoryScanPauseSeconds : profile.scanPauseSeconds
    let work = DispatchWorkItem { [weak self] in
      guard let self else { return }
      if self.isScanning {
        self.centralManager.stopScan()
        self.isScanning = false
        MeshEvents.postLog(.info, "iOS scanning stopped")
      }
      self.scheduleScanCycle(after: pauseSeconds)
      self.onStateChanged()
    }
    scanCycleWorkItem = work
    DispatchQueue.main.asyncAfter(deadline: .now() + windowSeconds, execute: work)
  }

  private func startScanningIfPossible() {
    guard shouldScan else { return }
    guard centralManager.state == .poweredOn else { return }
    guard activePeripheral == nil else { return }
    guard !isScanning else { return }
    centralManager.scanForPeripherals(withServices: [MeshUuid.service], options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
    isScanning = true
    MeshEvents.postLog(.info, "iOS scanning started")
  }

  private func scheduleOperationTimeout(_ seconds: TimeInterval, reason: String) {
    operationTimeout?.cancel()
    let work = DispatchWorkItem { [weak self] in
      self?.failActivePeer(reason)
    }
    operationTimeout = work
    DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: work)
  }

  private func schedulePeerSyncTimeout() {
    peerSyncTimeout?.cancel()
    let work = DispatchWorkItem { [weak self] in
      self?.failActivePeer("iOS peer sync timeout")
    }
    peerSyncTimeout = work
    DispatchQueue.main.asyncAfter(deadline: .now() + MeshMessagePolicy.peerSyncTimeoutSeconds, execute: work)
  }

  private func cancelOperationTimeout() {
    operationTimeout?.cancel()
    operationTimeout = nil
  }

  private func cancelTimeouts() {
    operationTimeout?.cancel()
    operationTimeout = nil
    peerSyncTimeout?.cancel()
    peerSyncTimeout = nil
  }

  private func failActivePeer(_ reason: String) {
    MeshEvents.postLog(.warn, reason)
    if let messageId = pendingIncomingMessageId, let peripheral = activePeripheral {
      relayStore.markFailedAttempt(messageId: messageId, peerAddress: peripheral.identifier.uuidString)
    }
    if let peripheral = activePeripheral {
      centralManager.cancelPeripheralConnection(peripheral)
    } else {
      cleanupActivePeer()
    }
  }

  private func finishActivePeer(_ peripheral: CBPeripheral) {
    cancelTimeouts()
    centralManager.cancelPeripheralConnection(peripheral)
  }

  private func cleanupActivePeer() {
    cancelTimeouts()
    if let peripheral = activePeripheral {
      if activePeerInventoryWasCurrent, let versionId = currentInventoryVersionId {
        currentAdvertiseMetadataByPeer[peripheral.identifier.uuidString] = MeshAdvertiseMetadata(inventoryVersionId: versionId)
      } else {
        currentAdvertiseMetadataByPeer.removeValue(forKey: peripheral.identifier.uuidString)
      }
      clearPeer(peripheral.identifier.uuidString)
    }
    activePeripheral = nil
    activeAdvertiseMetadata = nil
    activePeerInventoryWasCurrent = false
    currentInventoryVersionId = nil
    invVersionCharacteristic = nil
    invCharacteristic = nil
    invPageCharacteristic = nil
    reqCharacteristic = nil
    reqBatchCharacteristic = nil
    dataCharacteristic = nil
    ackCharacteristic = nil
    pendingIncomingMessageId = nil
    pendingRequestIds.removeAll()
    deferredRequestIds.removeAll()
    hasMoreInventoryPages = false
    clearAccumulatedReads()
  }

  private func clearPeer(_ peerId: String) {
    reqByPeer.removeValue(forKey: peerId)
    preparedInvByPeer.removeValue(forKey: peerId)
    preparedInvPageByPeer.removeValue(forKey: peerId)
    preparedDataByPeer.removeValue(forKey: peerId)
    manualInvCursorByPeer.removeValue(forKey: peerId)
    manualInvPageCursorByPeer.removeValue(forKey: peerId)
    manualDataCursorByPeer.removeValue(forKey: peerId)
    lastPreparedAtByPeer.removeValue(forKey: peerId)
    relayStore.clearPendingAck(peerAddress: peerId)
  }

  private func clearStalePeers(now: TimeInterval = Date().timeIntervalSince1970) {
    let stalePeerIds = lastPreparedAtByPeer
      .filter { now - $0.value > MeshMessagePolicy.peerSyncTimeoutSeconds }
      .map { $0.key }
    stalePeerIds.forEach(clearPeer(_:))
  }

  private func pruneNearbyPeers(now: TimeInterval) {
    nearbyPeers = nearbyPeers.filter { now - $0.value <= Self.nearbyPeerTtlSeconds }
  }

  private func advertisedMetadata(from advertisementData: [String: Any]) -> MeshAdvertiseMetadata? {
    guard let serviceData = advertisementData[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data] else {
      return nil
    }
    return MeshAdvertiseMetadataCodec.decodeOrNull(serviceData[MeshUuid.service])
  }

  private func accumulateReadChunk(for characteristicUuid: CBUUID, value: Data) -> Data {
    switch characteristicUuid {
    case MeshUuid.inv, MeshUuid.invPage:
      pendingInventoryRead.append(value)
      return pendingInventoryRead
    case MeshUuid.data:
      pendingDataRead.append(value)
      return pendingDataRead
    default:
      return value
    }
  }

  private func clearAccumulatedRead(for characteristicUuid: CBUUID) {
    switch characteristicUuid {
    case MeshUuid.inv, MeshUuid.invPage:
      pendingInventoryRead.removeAll(keepingCapacity: false)
    case MeshUuid.data:
      pendingDataRead.removeAll(keepingCapacity: false)
    default:
      break
    }
  }

  private func clearAccumulatedReads() {
    pendingInventoryRead.removeAll(keepingCapacity: false)
    pendingDataRead.removeAll(keepingCapacity: false)
  }

  private func nextPreparedChunk(
    peerId: String,
    offset: Int,
    prepared: Data,
    cursorMap: inout [String: Int]
  ) -> Data {
    if offset > 0 {
      return ByteUtils.sliceWindow(prepared, offset: offset, maxLength: Self.manualReadChunkSize)
    }
    let cursor = cursorMap[peerId] ?? 0
    let slice = ByteUtils.sliceWindow(prepared, offset: cursor, maxLength: Self.manualReadChunkSize)
    let nextCursor = cursor + slice.count
    if nextCursor > 0 && nextCursor < prepared.count {
      cursorMap[peerId] = nextCursor
    } else {
      cursorMap.removeValue(forKey: peerId)
    }
    return slice
  }

  private func isReadComplete(
    peerId: String,
    offset: Int,
    servedCount: Int,
    totalSize: Int,
    cursorMap: [String: Int]
  ) -> Bool {
    if offset > 0 {
      return offset + servedCount >= totalSize
    }
    return cursorMap[peerId] == nil
  }

  private func handleInventory(_ data: Data, peripheral: CBPeripheral) {
    guard let frame = try? MeshFrameCodec.decodeInv(data) else {
      failActivePeer("iOS failed to decode INV")
      return
    }
    let peerAddress = peripheral.identifier.uuidString
    let seenIds = relayStore.seenMessageIds(frame.messageIds)
    let coolingDownIds = relayStore.retryCooldownMessageIds(messageIds: frame.messageIds, peerAddress: peerAddress)
    if frame.messageIds.contains(where: { !seenIds.contains($0) }) {
      activePeerInventoryWasCurrent = false
    }
    let messageId = frame.messageIds.first { messageId in
      !seenIds.contains(messageId) &&
        !coolingDownIds.contains(messageId)
    }
    guard let requestedMessageId = messageId else {
      finishActivePeer(peripheral)
      return
    }
    if let characteristic = reqCharacteristic, let reqData = try? MeshFrameCodec.encodeReq(requestedMessageId) {
      pendingRequestIds = [requestedMessageId]
      peripheral.writeValue(reqData, for: characteristic, type: .withResponse)
      scheduleOperationTimeout(MeshMessagePolicy.writeTimeoutSeconds, reason: "iOS REQ write timeout")
    } else {
      failActivePeer("iOS missing REQ characteristic")
      return
    }
    pendingIncomingMessageId = requestedMessageId
  }

  private func handleInventoryVersion(_ data: Data, peripheral: CBPeripheral) {
    guard data.count == MeshAdvertiseMetadataCodec.wireSize else {
      failActivePeer("iOS invalid inventory version payload")
      return
    }
    let versionId = ByteUtils.readUInt32(data, offset: 0)
    currentInventoryVersionId = versionId
    let peerId = peripheral.identifier.uuidString
    if currentAdvertiseMetadataByPeer[peerId]?.inventoryVersionId == versionId {
      activePeerInventoryWasCurrent = true
      finishActivePeer(peripheral)
      return
    }
    activePeerInventoryWasCurrent = true
    deferredRequestIds.removeAll()
    hasMoreInventoryPages = false
    guard let characteristic = invPageCharacteristic ?? invCharacteristic else {
      failActivePeer("iOS missing inventory characteristic")
      return
    }
    peripheral.readValue(for: characteristic)
    scheduleOperationTimeout(MeshMessagePolicy.readTimeoutSeconds, reason: "iOS inventory read timeout")
  }

  private func handleInventoryPage(_ data: Data, peripheral: CBPeripheral) {
    guard let frame = try? MeshFrameCodec.decodeInventoryPage(data) else {
      guard let fallback = invCharacteristic else {
        failActivePeer("iOS failed to decode inventory page")
        return
      }
      peripheral.readValue(for: fallback)
      scheduleOperationTimeout(MeshMessagePolicy.readTimeoutSeconds, reason: "iOS INV fallback read timeout")
      return
    }
    let peerAddress = peripheral.identifier.uuidString
    relayStore.upsertPeerInventoryCursor(peerAddress: peerAddress, cursor: frame.nextCursor)
    let messageIds = frame.items.map(\.messageId)
    let seenIds = relayStore.seenMessageIds(messageIds)
    if messageIds.contains(where: { !seenIds.contains($0) }) {
      activePeerInventoryWasCurrent = false
    }
    let selected = selectPriorityAwareRequests(frame.items, peerAddress: peerAddress)
    deferredRequestIds = selected
    hasMoreInventoryPages = frame.hasMore
    guard !selected.isEmpty else {
      continueAfterPageSelection(peripheral)
      return
    }
    writeNextRequestBatch(peripheral)
  }

  private func selectPriorityAwareRequests(_ items: [MeshFrame.InventoryPageItem], peerAddress: String) -> [String] {
    let messageIds = items.map(\.messageId)
    let seenIds = relayStore.seenMessageIds(messageIds)
    let coolingDownIds = relayStore.retryCooldownMessageIds(messageIds: messageIds, peerAddress: peerAddress)
    return items
      .filter { !seenIds.contains($0.messageId) }
      .filter { !coolingDownIds.contains($0.messageId) }
      .sorted {
        let leftRank = $0.messageType == 2 ? 0 : ($0.messageType == 3 ? 1 : 2)
        let rightRank = $1.messageType == 2 ? 0 : ($1.messageType == 3 ? 1 : 2)
        if leftRank != rightRank { return leftRank < rightRank }
        return $0.createdAt < $1.createdAt
      }
      .map(\.messageId)
      .map { $0 }
  }

  private func writeNextRequestBatch(_ peripheral: CBPeripheral) {
    guard !deferredRequestIds.isEmpty else {
      continueAfterPageSelection(peripheral)
      return
    }
    let batch = Array(deferredRequestIds.prefix(MeshMessagePolicy.maxReqBatchMessageIds))
    deferredRequestIds.removeFirst(batch.count)
    pendingRequestIds = batch
    pendingIncomingMessageId = batch.first
    guard let characteristic = reqBatchCharacteristic, let requestData = try? MeshFrameCodec.encodeReqBatch(batch) else {
      failActivePeer("iOS missing REQ_BATCH characteristic")
      return
    }
    peripheral.writeValue(requestData, for: characteristic, type: .withResponse)
    scheduleOperationTimeout(MeshMessagePolicy.writeTimeoutSeconds, reason: "iOS REQ_BATCH write timeout")
  }

  private func continueAfterCurrentBatch(_ peripheral: CBPeripheral) {
    if !deferredRequestIds.isEmpty {
      writeNextRequestBatch(peripheral)
      return
    }
    continueAfterPageSelection(peripheral)
  }

  private func continueAfterPageSelection(_ peripheral: CBPeripheral) {
    guard hasMoreInventoryPages else {
      finishActivePeer(peripheral)
      return
    }
    guard let characteristic = invPageCharacteristic ?? invCharacteristic else {
      failActivePeer("iOS missing inventory characteristic")
      return
    }
    peripheral.readValue(for: characteristic)
    scheduleOperationTimeout(MeshMessagePolicy.readTimeoutSeconds, reason: "iOS inventory read timeout")
  }

  private func handleData(_ data: Data, peripheral: CBPeripheral) {
    let now = clock.nowSeconds()
    let expectedMessageId = pendingRequestIds.first
    guard let frame = try? MeshFrameCodec.decodeData(data) else {
      if let expectedMessageId {
        relayStore.markFailedAttempt(messageId: expectedMessageId, peerAddress: peripheral.identifier.uuidString)
        pendingRequestIds.removeAll { $0 == expectedMessageId }
        sendAck(.rejected, messageId: expectedMessageId, peripheral: peripheral)
      } else {
        failActivePeer("iOS DATA decode failed with no pending request")
      }
      return
    }
    guard expectedMessageId == nil || expectedMessageId == frame.messageId else {
      MeshEvents.postLog(.warn, "Ignoring DATA with unexpected message_id on iOS")
      if let expectedMessageId {
        relayStore.markFailedAttempt(messageId: expectedMessageId, peerAddress: peripheral.identifier.uuidString)
        pendingRequestIds.removeAll { $0 == expectedMessageId }
        sendAck(.rejected, messageId: expectedMessageId, peripheral: peripheral)
      }
      return
    }
    if relayStore.hasSeen(frame.messageId) {
      pendingRequestIds.removeAll { $0 == frame.messageId }
      sendAck(.duplicate, messageId: frame.messageId, peripheral: peripheral)
      return
    }
    if (try? MeshMessagePolicy.get(frame.messageType)) == nil {
      sendAck(.rejected, messageId: frame.messageId, peripheral: peripheral)
      return
    }
    guard let policy = try? MeshMessagePolicy.get(frame.messageType) else {
      sendAck(.rejected, messageId: frame.messageId, peripheral: peripheral)
      return
    }
    guard frame.payload.count <= policy.maxPayloadBytes else {
      sendAck(.rejected, messageId: frame.messageId, peripheral: peripheral)
      return
    }
    guard let localExpireAt = try? MeshMessagePolicy.computeLocalExpireAt(createdAt: frame.createdAt, firstSeenAt: now, now: now, messageType: frame.messageType) else {
      sendAck(.expired, messageId: frame.messageId, peripheral: peripheral)
      return
    }
    relayStore.clearExpired(now: now)
    pendingRequestIds.removeAll { $0 == frame.messageId }
    let seen = MeshSeenRecord(
      messageId: frame.messageId,
      messageType: frame.messageType,
      createdAt: frame.createdAt,
      firstSeenAt: now,
      localExpireAt: localExpireAt,
      payloadAvailable: true,
      terminalFanoutClosed: false,
      backoffUntil: nil
    )
    relayStore.markSeenOnly(seen)
    let relayCopy = try? relayStore.maybeStoreRelayCopy(frame: frame, firstSeenAt: now)
    MeshEvents.postLog(.info, "iOS received new message \(frame.messageId)")
    let message = MeshIncomingMessageModel(
      messageId: frame.messageId,
      originNodeId: ByteUtils.dataToHex(frame.originNodeId),
      type: frame.messageType,
      flags: frame.flags,
      hopCount: relayCopy?.hopCount ?? min(frame.hopCount + 1, 255),
      createdAt: frame.createdAt,
      receivedAt: now,
      payload: String(data: frame.payload, encoding: .utf8) ?? ""
    )
    _ = seen
    onIncomingMessage(message)
    onStateChanged()
    sendAck(.new, messageId: frame.messageId, peripheral: peripheral)
  }

  private func sendAck(_ result: MeshAckResult, messageId: String, peripheral: CBPeripheral) {
    pendingRequestIds.removeAll { $0 == messageId }
    guard let characteristic = ackCharacteristic else {
      failActivePeer("iOS missing ACK characteristic")
      return
    }
    let frame = MeshFrame.Ack(result: result, messageId: messageId, receiverNodeId: nodeIdentityStore.originNodeIdBytes())
    if let data = try? MeshFrameCodec.encodeAck(frame) {
      peripheral.writeValue(data, for: characteristic, type: .withResponse)
      scheduleOperationTimeout(MeshMessagePolicy.writeTimeoutSeconds, reason: "iOS ACK write timeout")
    } else {
      failActivePeer("iOS failed to encode ACK")
    }
  }

  private static let nearbyPeerTtlSeconds: TimeInterval = 60
  private static let manualReadChunkSize = 20
}

extension BleMeshTransport: CBCentralManagerDelegate {
  func centralManagerDidUpdateState(_ central: CBCentralManager) {
    if central.state == .poweredOn {
      restartScanningCycle()
    } else {
      scanCycleWorkItem?.cancel()
      scanCycleWorkItem = nil
      central.stopScan()
      isScanning = false
    }
    onStateChanged()
  }

  func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
    let peerId = peripheral.identifier.uuidString
    let now = Date().timeIntervalSince1970
    nearbyPeers[peerId] = now
    pruneNearbyPeers(now: now)
    onStateChanged()
    guard activePeripheral == nil else { return }
    let metadata = advertisedMetadata(from: advertisementData)
    if let metadata, currentAdvertiseMetadataByPeer[peerId] == metadata {
      MeshEvents.postLog(.debug, "iOS skipping \(peerId); advertised inventory digest unchanged")
      return
    }
    if let lastAttempt = lastAttemptByPeripheralId[peerId], now - lastAttempt < 15 {
      return
    }
    lastAttemptByPeripheralId[peerId] = now
    scanCycleWorkItem?.cancel()
    scanCycleWorkItem = nil
    activePeripheral = peripheral
    activeAdvertiseMetadata = metadata
    activePeerInventoryWasCurrent = false
    central.stopScan()
    isScanning = false
    peripheral.delegate = self
    central.connect(peripheral)
    scheduleOperationTimeout(MeshMessagePolicy.connectTimeoutSeconds, reason: "iOS connect timeout")
    schedulePeerSyncTimeout()
    MeshEvents.postLog(.info, "iOS connecting to \(peerId)")
  }

  func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
    cancelOperationTimeout()
    peripheral.discoverServices([MeshUuid.service])
    scheduleOperationTimeout(MeshMessagePolicy.discoverTimeoutSeconds, reason: "iOS service discovery timeout")
    MeshEvents.postLog(.info, "iOS connected to \(peripheral.identifier.uuidString)")
  }

  func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
    MeshEvents.postLog(.warn, "iOS failed to connect to \(peripheral.identifier.uuidString)")
    if let messageId = pendingIncomingMessageId {
      relayStore.markFailedAttempt(messageId: messageId, peerAddress: peripheral.identifier.uuidString)
    }
    cleanupActivePeer()
    restartScanningCycle()
    refreshAdvertising()
    onStateChanged()
  }

  func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
    cleanupActivePeer()
    restartScanningCycle()
    refreshAdvertising()
    onStateChanged()
  }

}

extension BleMeshTransport: CBPeripheralDelegate {
  func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
    cancelOperationTimeout()
    if error != nil {
      failActivePeer("iOS service discovery failed")
      return
    }
    var foundService = false
    peripheral.services?.forEach { service in
      if service.uuid == MeshUuid.service {
        foundService = true
        peripheral.discoverCharacteristics([MeshUuid.invVersion, MeshUuid.inv, MeshUuid.req, MeshUuid.data, MeshUuid.ack, MeshUuid.invPage, MeshUuid.reqBatch], for: service)
        scheduleOperationTimeout(MeshMessagePolicy.discoverTimeoutSeconds, reason: "iOS characteristic discovery timeout")
      }
    }
    if !foundService {
      failActivePeer("iOS mesh service not found")
    }
  }

  func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
    cancelOperationTimeout()
    if error != nil {
      failActivePeer("iOS characteristic discovery failed")
      return
    }
    service.characteristics?.forEach { characteristic in
      switch characteristic.uuid {
      case MeshUuid.invVersion: invVersionCharacteristic = characteristic
      case MeshUuid.inv: invCharacteristic = characteristic
      case MeshUuid.invPage: invPageCharacteristic = characteristic
      case MeshUuid.req: reqCharacteristic = characteristic
      case MeshUuid.reqBatch: reqBatchCharacteristic = characteristic
      case MeshUuid.data: dataCharacteristic = characteristic
      case MeshUuid.ack: ackCharacteristic = characteristic
      default: break
      }
    }
    guard invVersionCharacteristic != nil, (invCharacteristic != nil || invPageCharacteristic != nil), reqCharacteristic != nil, dataCharacteristic != nil, ackCharacteristic != nil else {
      failActivePeer("iOS mesh characteristics missing")
      return
    }
    if let characteristic = invVersionCharacteristic {
      peripheral.readValue(for: characteristic)
      scheduleOperationTimeout(MeshMessagePolicy.readTimeoutSeconds, reason: "iOS inventory version read timeout")
    }
  }

  func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
    cancelOperationTimeout()
    if error != nil {
      failActivePeer("iOS characteristic read failed")
      return
    }
    guard let value = characteristic.value else {
      failActivePeer("iOS characteristic read returned no value")
      return
    }
    if characteristic.uuid == MeshUuid.invVersion {
      handleInventoryVersion(value, peripheral: peripheral)
      return
    }
    let assembledValue = accumulateReadChunk(for: characteristic.uuid, value: value)
    let expectedLength = MeshFrameCodec.expectedFrameLength(assembledValue)
    if value.isEmpty {
      if let messageId = pendingIncomingMessageId {
        relayStore.markFailedAttempt(messageId: messageId, peerAddress: peripheral.identifier.uuidString)
      }
      clearAccumulatedRead(for: characteristic.uuid)
      failActivePeer("iOS characteristic read returned empty chunk for \(characteristic.uuid.uuidString)")
      return
    }
    guard let expectedLength else {
      if let messageId = pendingIncomingMessageId {
        relayStore.markFailedAttempt(messageId: messageId, peerAddress: peripheral.identifier.uuidString)
      }
      clearAccumulatedRead(for: characteristic.uuid)
      failActivePeer("iOS characteristic read invalid header \(characteristic.uuid.uuidString)")
      return
    }
    if assembledValue.count < expectedLength {
      peripheral.readValue(for: characteristic)
      scheduleOperationTimeout(MeshMessagePolicy.readTimeoutSeconds, reason: "iOS continued read timeout")
      return
    }
    if assembledValue.count > expectedLength {
      if let messageId = pendingIncomingMessageId {
        relayStore.markFailedAttempt(messageId: messageId, peerAddress: peripheral.identifier.uuidString)
      }
      clearAccumulatedRead(for: characteristic.uuid)
      failActivePeer(
        "iOS characteristic read overflow \(characteristic.uuid.uuidString): bytes=\(assembledValue.count) expected=\(expectedLength)"
      )
      return
    }
    if characteristic.uuid == MeshUuid.inv {
      clearAccumulatedRead(for: characteristic.uuid)
      handleInventory(assembledValue, peripheral: peripheral)
    } else if characteristic.uuid == MeshUuid.invPage {
      clearAccumulatedRead(for: characteristic.uuid)
      handleInventoryPage(assembledValue, peripheral: peripheral)
    } else if characteristic.uuid == MeshUuid.data {
      clearAccumulatedRead(for: characteristic.uuid)
      handleData(assembledValue, peripheral: peripheral)
    }
  }

  func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
    cancelOperationTimeout()
    if error != nil {
      failActivePeer("iOS characteristic write failed")
      return
    }
    if characteristic.uuid == MeshUuid.req {
      guard let dataCharacteristic = dataCharacteristic else {
        failActivePeer("iOS missing DATA characteristic")
        return
      }
      peripheral.readValue(for: dataCharacteristic)
      scheduleOperationTimeout(MeshMessagePolicy.readTimeoutSeconds, reason: "iOS DATA read timeout")
      return
    }
    if characteristic.uuid == MeshUuid.reqBatch {
      guard let dataCharacteristic = dataCharacteristic else {
        failActivePeer("iOS missing DATA characteristic")
        return
      }
      peripheral.readValue(for: dataCharacteristic)
      scheduleOperationTimeout(MeshMessagePolicy.readTimeoutSeconds, reason: "iOS DATA read timeout")
      return
    }
    if characteristic.uuid == MeshUuid.ack {
      if !pendingRequestIds.isEmpty, let dataCharacteristic = dataCharacteristic {
        pendingIncomingMessageId = pendingRequestIds.first
        peripheral.readValue(for: dataCharacteristic)
        scheduleOperationTimeout(MeshMessagePolicy.readTimeoutSeconds, reason: "iOS DATA read timeout")
      } else {
        continueAfterCurrentBatch(peripheral)
      }
    }
  }
}

extension BleMeshTransport: CBPeripheralManagerDelegate {
  func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
    if peripheral.state == .poweredOn {
      setupPeripheralServiceIfPossible()
      refreshAdvertising()
    } else {
      stopAdvertising()
    }
    onStateChanged()
  }

  func peripheralManagerDidStartAdvertising(_ peripheral: CBPeripheralManager, error: Error?) {
    isAdvertising = error == nil
    if let error = error {
      MeshEvents.postLog(.warn, "iOS advertising failed: \(error.localizedDescription)")
    }
    onStateChanged()
  }

  func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
    clearStalePeers()
    let peerId = request.central.identifier.uuidString
    if request.characteristic.uuid == MeshUuid.invVersion {
      request.value = ByteUtils.writeUInt32(relayStore.advertiseMetadata(now: clock.nowSeconds())?.inventoryVersionId ?? 0)
      peripheral.respond(to: request, withResult: .success)
      return
    }
    if request.characteristic.uuid == MeshUuid.inv {
      let prepared = preparedInvByPeer[peerId] ?? {
        let data = (try? MeshFrameCodec.encodeInv(relayStore.inventory(now: clock.nowSeconds()))) ?? Data()
        preparedInvByPeer[peerId] = data
        lastPreparedAtByPeer[peerId] = Date().timeIntervalSince1970
        return data
      }()
      let chunk = nextPreparedChunk(
        peerId: peerId,
        offset: request.offset,
        prepared: prepared,
        cursorMap: &manualInvCursorByPeer
      )
      request.value = chunk
      if isReadComplete(
        peerId: peerId,
        offset: request.offset,
        servedCount: chunk.count,
        totalSize: prepared.count,
        cursorMap: manualInvCursorByPeer
      ) {
        preparedInvByPeer.removeValue(forKey: peerId)
        manualInvCursorByPeer.removeValue(forKey: peerId)
      }
      peripheral.respond(to: request, withResult: .success)
      return
    }
    if request.characteristic.uuid == MeshUuid.invPage {
      let prepared = preparedInvPageByPeer[peerId] ?? {
        let page = relayStore.inventoryPage(peerAddress: peerId, now: clock.nowSeconds())
        let data = (try? MeshFrameCodec.encodeInventoryPage(page)) ?? Data()
        preparedInvPageByPeer[peerId] = data
        lastPreparedAtByPeer[peerId] = Date().timeIntervalSince1970
        return data
      }()
      let chunk = nextPreparedChunk(
        peerId: peerId,
        offset: request.offset,
        prepared: prepared,
        cursorMap: &manualInvPageCursorByPeer
      )
      request.value = chunk
      if isReadComplete(
        peerId: peerId,
        offset: request.offset,
        servedCount: chunk.count,
        totalSize: prepared.count,
        cursorMap: manualInvPageCursorByPeer
      ) {
        preparedInvPageByPeer.removeValue(forKey: peerId)
        manualInvPageCursorByPeer.removeValue(forKey: peerId)
      }
      peripheral.respond(to: request, withResult: .success)
      return
    }
    if request.characteristic.uuid == MeshUuid.data {
      guard
        let messageId = reqByPeer[peerId]?.first,
        let relay = relayStore.relayRecord(messageId),
        relay.localExpireAt > clock.nowSeconds(),
        !relay.terminalFanoutClosed,
        let payload = relay.payloadBase64.flatMap(Data.init(base64Encoded:))
      else {
        peripheral.respond(to: request, withResult: .unlikelyError)
        return
      }
      let prepared = preparedDataByPeer[peerId] ?? {
        lastPreparedAtByPeer[peerId] = Date().timeIntervalSince1970
        let frame = MeshFrame.Data(
          messageType: relay.messageType,
          flags: relay.flags,
          hopCount: relay.hopCount,
          createdAt: relay.createdAt,
          messageId: relay.messageId,
          originNodeId: ByteUtils.hexToData(relay.originNodeIdHex),
          payload: payload
        )
        let data = (try? MeshFrameCodec.encodeData(frame)) ?? Data()
        preparedDataByPeer[peerId] = data
        return data
      }()
      if request.offset == 0 {
        relayStore.upsertPendingAck(peerAddress: peerId, messageId: messageId)
      }
      let chunk = nextPreparedChunk(
        peerId: peerId,
        offset: request.offset,
        prepared: prepared,
        cursorMap: &manualDataCursorByPeer
      )
      request.value = chunk
      if isReadComplete(
        peerId: peerId,
        offset: request.offset,
        servedCount: chunk.count,
        totalSize: prepared.count,
        cursorMap: manualDataCursorByPeer
      ) {
        preparedDataByPeer.removeValue(forKey: peerId)
        manualDataCursorByPeer.removeValue(forKey: peerId)
        reqByPeer[peerId]?.removeFirst()
        if reqByPeer[peerId]?.isEmpty == true {
          reqByPeer.removeValue(forKey: peerId)
        }
      }
      peripheral.respond(to: request, withResult: .success)
      return
    }
    peripheral.respond(to: request, withResult: .requestNotSupported)
  }

  func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
    clearStalePeers()
    for request in requests {
      let peerId = request.central.identifier.uuidString
      guard let value = request.value else { continue }
      if request.characteristic.uuid == MeshUuid.req, let frame = try? MeshFrameCodec.decodeReq(value) {
        reqByPeer[peerId] = [frame.messageId]
        preparedDataByPeer.removeValue(forKey: peerId)
        manualDataCursorByPeer.removeValue(forKey: peerId)
        lastPreparedAtByPeer[peerId] = Date().timeIntervalSince1970
      } else if request.characteristic.uuid == MeshUuid.reqBatch, let frame = try? MeshFrameCodec.decodeReqBatch(value) {
        reqByPeer[peerId] = frame.messageIds
        preparedDataByPeer.removeValue(forKey: peerId)
        manualDataCursorByPeer.removeValue(forKey: peerId)
        lastPreparedAtByPeer[peerId] = Date().timeIntervalSince1970
      } else if request.characteristic.uuid == MeshUuid.ack, let frame = try? MeshFrameCodec.decodeAck(value) {
        if relayStore.pendingAck(peerAddress: peerId) == frame.messageId {
          try? relayStore.recordAck(peerAddress: peerId, messageId: frame.messageId, receiverNodeId: ByteUtils.dataToHex(frame.receiverNodeId), result: frame.result)
          preparedDataByPeer.removeValue(forKey: peerId)
          manualDataCursorByPeer.removeValue(forKey: peerId)
          lastPreparedAtByPeer.removeValue(forKey: peerId)
          refreshAdvertising()
          onStateChanged()
        } else {
          MeshEvents.postLog(.warn, "Ignoring mismatched iOS ACK for \(peerId)")
        }
      }
      peripheral.respond(to: request, withResult: .success)
    }
  }
}
