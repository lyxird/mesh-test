import Foundation

enum MeshPowerMode: String {
  case lowPower
  case balanced
  case lowLatency

  static func fromWireValue(_ value: String) -> MeshPowerMode {
    MeshPowerMode(rawValue: value) ?? .balanced
  }
}

struct MeshPowerProfile {
  let scanWindowSeconds: TimeInterval
  let scanPauseSeconds: TimeInterval
  let inventoryScanWindowSeconds: TimeInterval
  let inventoryScanPauseSeconds: TimeInterval
  let continuousScan: Bool
}

enum MeshPowerPolicy {
  static func get(_ mode: MeshPowerMode) -> MeshPowerProfile {
    switch mode {
    case .lowPower:
      return MeshPowerProfile(
        scanWindowSeconds: 5,
        scanPauseSeconds: 120,
        inventoryScanWindowSeconds: 10,
        inventoryScanPauseSeconds: 90,
        continuousScan: false
      )
    case .balanced:
      return MeshPowerProfile(
        scanWindowSeconds: 10,
        scanPauseSeconds: 60,
        inventoryScanWindowSeconds: 20,
        inventoryScanPauseSeconds: 40,
        continuousScan: false
      )
    case .lowLatency:
      return MeshPowerProfile(
        scanWindowSeconds: TimeInterval.greatestFiniteMagnitude,
        scanPauseSeconds: 0,
        inventoryScanWindowSeconds: TimeInterval.greatestFiniteMagnitude,
        inventoryScanPauseSeconds: 0,
        continuousScan: true
      )
    }
  }
}
