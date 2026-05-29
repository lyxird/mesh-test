import Foundation

enum MeshEvents {
  static let bridgeNotification = Notification.Name("OfflineMeshBridgeEvent")
  static let message = "OfflineMeshMessage"
  static let status = "OfflineMeshStatus"
  static let log = "OfflineMeshLog"

  static func post(name: String, payload: [String: Any]) {
    NotificationCenter.default.post(
      name: bridgeNotification,
      object: nil,
      userInfo: [
        "name": name,
        "payload": payload,
      ]
    )
  }

  static func postLog(_ level: MeshLogLevel, _ message: String) {
    post(
      name: log,
      payload: [
        "level": level.rawValue,
        "message": message,
        "timestamp": Date().timeIntervalSince1970 * 1000,
      ]
    )
  }
}
