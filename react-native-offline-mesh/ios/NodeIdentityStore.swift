import Foundation

final class NodeIdentityStore {
  private let defaults = UserDefaults.standard
  private let key = "offline_mesh_ios_node_id"

  func getOrCreateNodeId() -> String {
    if let existing = defaults.string(forKey: key) {
      return existing
    }
    let value = UUID().uuidString.lowercased()
    defaults.set(value, forKey: key)
    return value
  }

  func originNodeIdBytes() -> Data {
    ByteUtils.sha256Truncate8(Data(getOrCreateNodeId().utf8))
  }
}
