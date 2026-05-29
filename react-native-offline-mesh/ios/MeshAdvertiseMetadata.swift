import Foundation

struct MeshAdvertiseMetadata: Equatable {
  let inventoryVersionId: Int
}

enum MeshAdvertiseMetadataCodec {
  static let wireSize = 4

  static func encode(_ metadata: MeshAdvertiseMetadata) -> Data {
    ByteUtils.writeUInt32(metadata.inventoryVersionId)
  }

  static func decodeOrNull(_ data: Data?) -> MeshAdvertiseMetadata? {
    guard let data, data.count == wireSize else { return nil }
    return MeshAdvertiseMetadata(
      inventoryVersionId: ByteUtils.readUInt32(data, offset: 0)
    )
  }

  static func computeInventoryVersionId(_ candidates: [RelayCandidateModel]) -> Int {
    var data = Data()
    for candidate in candidates.sorted(by: { $0.messageId < $1.messageId }) {
      if let messageIdBytes = try? ByteUtils.uuidToBytes(candidate.messageId) {
        data.append(messageIdBytes)
      }
      data.append(UInt8(candidate.messageType & 0xff))
      data.append(ByteUtils.writeUInt32(candidate.createdAt))
    }
    return ByteUtils.readUInt32(ByteUtils.sha256Truncate8(data), offset: 0)
  }

  static func forInventory(_ candidates: [RelayCandidateModel]) -> MeshAdvertiseMetadata? {
    guard !candidates.isEmpty else { return nil }
    return MeshAdvertiseMetadata(
      inventoryVersionId: computeInventoryVersionId(candidates)
    )
  }
}
