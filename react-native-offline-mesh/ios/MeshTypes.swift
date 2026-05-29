import Foundation

enum MeshLogLevel: String {
  case debug
  case info
  case warn
  case error
}

enum MeshAckResult: UInt8 {
  case new = 1
  case duplicate = 2
  case expired = 3
  case rejected = 4
}

struct MeshIncomingMessageModel {
  let messageId: String
  let originNodeId: String
  let type: Int
  let flags: Int
  let hopCount: Int
  let createdAt: Int
  let receivedAt: Int
  let payload: String

  func toDictionary() -> [String: Any] {
    [
      "messageId": messageId,
      "originNodeId": originNodeId,
      "type": type,
      "flags": flags,
      "hopCount": hopCount,
      "createdAt": createdAt,
      "receivedAt": receivedAt,
      "payload": payload,
    ]
  }
}

struct MeshStatusModel {
  let isRunning: Bool
  let isScanning: Bool
  let isAdvertising: Bool
  let nodeId: String?
  let activeInventoryCount: Int
  let hasPriorityMessage: Bool
  let powerMode: String
  let nearbyPeerCount: Int

  func toDictionary() -> [String: Any] {
    [
      "isRunning": isRunning,
      "isScanning": isScanning,
      "isAdvertising": isAdvertising,
      "nodeId": nodeId as Any,
      "activeInventoryCount": activeInventoryCount,
      "hasPriorityMessage": hasPriorityMessage,
      "powerMode": powerMode,
      "nearbyPeerCount": nearbyPeerCount,
    ]
  }
}

struct MeshSeenRecord {
  let messageId: String
  let messageType: Int
  let createdAt: Int
  let firstSeenAt: Int
  let localExpireAt: Int
  var payloadAvailable: Bool
  var terminalFanoutClosed: Bool
  var backoffUntil: Int?
}

struct MeshRelayRecord {
  let messageId: String
  let messageType: Int
  let flags: Int
  let createdAt: Int
  let firstSeenAt: Int
  let localExpireAt: Int
  let hopCount: Int
  let originNodeIdHex: String
  var payloadBase64: String?
  let isOrigin: Bool
  var terminalFanoutClosed: Bool
  var backoffUntil: Int?
}

struct FailedPeerRecord {
  let messageId: String
  let peerAddress: String
  var attemptCount: Int
  var lastAttemptAt: Int
  var cooldownUntil: Int
}

struct PendingAckRecord {
  let peerAddress: String
  let messageId: String
  let createdAt: Int
}

struct PeerSyncStateRecord {
  let peerAddress: String
  let inventoryCursor: Int
  let updatedAt: Int
}

struct DeliveredPeerRecord {
  let messageId: String
  let receiverNodeId: String
  let windowId: Int
  let result: String
  let createdAt: Int
}

struct RelayCandidateModel {
  let messageId: String
  let messageType: Int
  let createdAt: Int
  let payloadAvailable: Bool
  let terminalFanoutClosed: Bool
  let backoffUntil: Int?
  let localExpireAt: Int
}
