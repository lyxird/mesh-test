import Foundation

struct MeshPolicy {
  let ttlSeconds: Int
  let maxHop: Int
  let fanoutLimit: Int
  let maxPayloadBytes: Int
  let allowGatewayUpload: Bool
  let fanoutMode: String
  let fanoutBackoffSeconds: Int?
  let deletePayloadOnFanoutClose: Bool
  let clockDriftToleranceSeconds: Int
}

enum MeshMessagePolicy {
  static let clockDriftToleranceSeconds = 10 * 60
  static let failedRetryCooldownSeconds = 60
  static let maxAttemptsPerPeerMessage = 3
  static let maxInvMessageIds = 8
  static let maxInvPageMessageIds = 16
  static let maxReqBatchMessageIds = 6
  static let maxMessagesPerSyncRound = 6
  static let peerSyncByteBudget = 4096
  static let invPageCursorStart = 0
  static let maxActiveClientConnections = 1
  static let connectTimeoutSeconds: TimeInterval = 10
  static let discoverTimeoutSeconds: TimeInterval = 10
  static let readTimeoutSeconds: TimeInterval = 5
  static let writeTimeoutSeconds: TimeInterval = 5
  static let peerSyncTimeoutSeconds: TimeInterval = 30

  static func get(_ messageType: Int) throws -> MeshPolicy {
    switch messageType {
    case 1:
      return MeshPolicy(
        ttlSeconds: 15 * 60,
        maxHop: 5,
        fanoutLimit: 3,
        maxPayloadBytes: 180,
        allowGatewayUpload: false,
        fanoutMode: "terminal_close",
        fanoutBackoffSeconds: nil,
        deletePayloadOnFanoutClose: true,
        clockDriftToleranceSeconds: clockDriftToleranceSeconds
      )
    case 2:
      return MeshPolicy(
        ttlSeconds: 60 * 60,
        maxHop: 64,
        fanoutLimit: 3,
        maxPayloadBytes: 180,
        allowGatewayUpload: true,
        fanoutMode: "backoff_reopen",
        fanoutBackoffSeconds: 120,
        deletePayloadOnFanoutClose: false,
        clockDriftToleranceSeconds: clockDriftToleranceSeconds
      )
    case 3:
      return MeshPolicy(
        ttlSeconds: 30 * 60,
        maxHop: 16,
        fanoutLimit: 3,
        maxPayloadBytes: 80,
        allowGatewayUpload: true,
        fanoutMode: "terminal_close",
        fanoutBackoffSeconds: nil,
        deletePayloadOnFanoutClose: true,
        clockDriftToleranceSeconds: clockDriftToleranceSeconds
      )
    default:
      throw NSError(domain: "OfflineMesh", code: 2, userInfo: [NSLocalizedDescriptionKey: "Unsupported message type"])
    }
  }

  static func computeLocalExpireAt(createdAt: Int, firstSeenAt: Int, now: Int, messageType: Int) throws -> Int {
    let policy = try get(messageType)
    guard createdAt <= now + policy.clockDriftToleranceSeconds else {
      throw NSError(domain: "OfflineMesh", code: 3, userInfo: [NSLocalizedDescriptionKey: "created_at exceeds clock drift tolerance"])
    }
    let senderExpiry = createdAt + policy.ttlSeconds + policy.clockDriftToleranceSeconds
    guard senderExpiry >= now else {
      throw NSError(domain: "OfflineMesh", code: 4, userInfo: [NSLocalizedDescriptionKey: "message expired"])
    }
    let localExpiry = firstSeenAt + policy.ttlSeconds
    return min(senderExpiry, localExpiry)
  }
}
