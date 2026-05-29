import Foundation

enum MeshFrame {
  struct Inv {
    let messageIds: [String]
  }

  struct InventoryPageItem {
    let messageType: Int
    let createdAt: Int
    let messageId: String
  }

  struct InventoryPage {
    let cursor: Int
    let nextCursor: Int
    let hasMore: Bool
    let items: [InventoryPageItem]
  }

  struct Req {
    let messageId: String
  }

  struct ReqBatch {
    let messageIds: [String]
  }

  struct Data {
    let messageType: Int
    let flags: Int
    let hopCount: Int
    let createdAt: Int
    let messageId: String
    let originNodeId: Data
    let payload: Data
  }

  struct Ack {
    let result: MeshAckResult
    let messageId: String
    let receiverNodeId: Data
  }
}

enum MeshFrameCodec {
  static let magic = Data([0x41, 0x41, 0x47, 0x31])
  static let version: UInt8 = 1

  static func encodeInv(_ messageIds: [String]) throws -> Data {
    var data = magic + Data([version, 1, UInt8(min(messageIds.count, MeshMessagePolicy.maxInvMessageIds))])
    for messageId in messageIds.prefix(MeshMessagePolicy.maxInvMessageIds) {
      data.append(try ByteUtils.uuidToBytes(messageId))
    }
    return data
  }

  static func decodeInv(_ data: Data) throws -> MeshFrame.Inv {
    try requirePrefix(data, frameType: 1)
    let count = Int(data[6])
    guard data.count == 7 + count * 16 else {
      throw NSError(domain: "OfflineMesh", code: 5, userInfo: [NSLocalizedDescriptionKey: "Invalid INV length"])
    }
    var ids: [String] = []
    for index in 0..<count {
      let start = 7 + index * 16
      ids.append(ByteUtils.bytesToUuid(data.subdata(in: start..<(start + 16))))
    }
    return MeshFrame.Inv(messageIds: ids)
  }

  static func encodeInventoryPage(_ frame: MeshFrame.InventoryPage) throws -> Data {
    let boundedItems = Array(frame.items.prefix(MeshMessagePolicy.maxInvPageMessageIds))
    var data = magic + Data([version, 5])
    data.append(ByteUtils.writeUInt16(frame.cursor))
    data.append(ByteUtils.writeUInt16(frame.nextCursor))
    data.append(Data([frame.hasMore ? 1 : 0, UInt8(boundedItems.count)]))
    for item in boundedItems {
      data.append(UInt8(item.messageType))
      data.append(ByteUtils.writeUInt32(item.createdAt))
      data.append(try ByteUtils.uuidToBytes(item.messageId))
    }
    return data
  }

  static func decodeInventoryPage(_ data: Data) throws -> MeshFrame.InventoryPage {
    try requirePrefix(data, frameType: 5)
    guard data.count >= 12 else {
      throw NSError(domain: "OfflineMesh", code: 16, userInfo: [NSLocalizedDescriptionKey: "Invalid INV_PAGE length"])
    }
    let count = Int(data[11])
    guard data.count == 12 + count * 21 else {
      throw NSError(domain: "OfflineMesh", code: 17, userInfo: [NSLocalizedDescriptionKey: "Invalid INV_PAGE length"])
    }
    var items: [MeshFrame.InventoryPageItem] = []
    for index in 0..<count {
      let start = 12 + index * 21
      let messageType = Int(data[start])
      guard (1...3).contains(messageType) else {
        throw NSError(domain: "OfflineMesh", code: 18, userInfo: [NSLocalizedDescriptionKey: "Invalid message type"])
      }
      items.append(
        MeshFrame.InventoryPageItem(
          messageType: messageType,
          createdAt: ByteUtils.readUInt32(data, offset: start + 1),
          messageId: ByteUtils.bytesToUuid(data.subdata(in: (start + 5)..<(start + 21)))
        )
      )
    }
    return MeshFrame.InventoryPage(
      cursor: ByteUtils.readUInt16(data, offset: 6),
      nextCursor: ByteUtils.readUInt16(data, offset: 8),
      hasMore: data[10] == 1,
      items: items
    )
  }

  static func encodeReq(_ messageId: String) throws -> Data {
    magic + Data([version, 2]) + (try ByteUtils.uuidToBytes(messageId))
  }

  static func decodeReq(_ data: Data) throws -> MeshFrame.Req {
    try requirePrefix(data, frameType: 2)
    guard data.count == 22 else {
      throw NSError(domain: "OfflineMesh", code: 6, userInfo: [NSLocalizedDescriptionKey: "Invalid REQ length"])
    }
    return MeshFrame.Req(messageId: ByteUtils.bytesToUuid(data.subdata(in: 6..<22)))
  }

  static func encodeReqBatch(_ messageIds: [String]) throws -> Data {
    let boundedIds = Array(messageIds.prefix(MeshMessagePolicy.maxReqBatchMessageIds))
    var data = magic + Data([version, 6, UInt8(boundedIds.count)])
    for messageId in boundedIds {
      data.append(try ByteUtils.uuidToBytes(messageId))
    }
    return data
  }

  static func decodeReqBatch(_ data: Data) throws -> MeshFrame.ReqBatch {
    try requirePrefix(data, frameType: 6)
    guard data.count >= 7 else {
      throw NSError(domain: "OfflineMesh", code: 19, userInfo: [NSLocalizedDescriptionKey: "Invalid REQ_BATCH length"])
    }
    let count = Int(data[6])
    guard data.count == 7 + count * 16 else {
      throw NSError(domain: "OfflineMesh", code: 20, userInfo: [NSLocalizedDescriptionKey: "Invalid REQ_BATCH length"])
    }
    var ids: [String] = []
    for index in 0..<count {
      let start = 7 + index * 16
      ids.append(ByteUtils.bytesToUuid(data.subdata(in: start..<(start + 16))))
    }
    return MeshFrame.ReqBatch(messageIds: ids)
  }

  static func encodeData(_ frame: MeshFrame.Data) throws -> Data {
    var data = magic + Data([version, 3, UInt8(frame.messageType), UInt8(frame.flags), UInt8(frame.hopCount)])
    data.append(ByteUtils.writeUInt32(frame.createdAt))
    data.append(try ByteUtils.uuidToBytes(frame.messageId))
    data.append(frame.originNodeId)
    data.append(ByteUtils.writeUInt16(frame.payload.count))
    data.append(frame.payload)
    return data
  }

  static func decodeData(_ data: Data) throws -> MeshFrame.Data {
    try requirePrefix(data, frameType: 3)
    guard data.count >= 39 else {
      throw NSError(domain: "OfflineMesh", code: 7, userInfo: [NSLocalizedDescriptionKey: "Invalid DATA length"])
    }
    let payloadLength = ByteUtils.readUInt16(data, offset: 37)
    guard data.count == 39 + payloadLength else {
      throw NSError(domain: "OfflineMesh", code: 8, userInfo: [NSLocalizedDescriptionKey: "Invalid payload length"])
    }
    let messageType = Int(data[6])
    guard (1...3).contains(messageType) else {
      throw NSError(domain: "OfflineMesh", code: 9, userInfo: [NSLocalizedDescriptionKey: "Invalid message type"])
    }
    return MeshFrame.Data(
      messageType: messageType,
      flags: Int(data[7]),
      hopCount: Int(data[8]),
      createdAt: ByteUtils.readUInt32(data, offset: 9),
      messageId: ByteUtils.bytesToUuid(data.subdata(in: 13..<29)),
      originNodeId: data.subdata(in: 29..<37),
      payload: data.subdata(in: 39..<data.count)
    )
  }

  static func encodeAck(_ frame: MeshFrame.Ack) throws -> Data {
    magic + Data([version, 4, frame.result.rawValue]) + (try ByteUtils.uuidToBytes(frame.messageId)) + frame.receiverNodeId
  }

  static func decodeAck(_ data: Data) throws -> MeshFrame.Ack {
    try requirePrefix(data, frameType: 4)
    guard data.count == 31 else {
      throw NSError(domain: "OfflineMesh", code: 10, userInfo: [NSLocalizedDescriptionKey: "Invalid ACK length"])
    }
    guard let result = MeshAckResult(rawValue: data[6]) else {
      throw NSError(domain: "OfflineMesh", code: 11, userInfo: [NSLocalizedDescriptionKey: "Invalid ACK result"])
    }
    return MeshFrame.Ack(
      result: result,
      messageId: ByteUtils.bytesToUuid(data.subdata(in: 7..<23)),
      receiverNodeId: data.subdata(in: 23..<31)
    )
  }

  static func expectedFrameLength(_ data: Data) -> Int? {
    guard data.count >= 6 else {
      return nil
    }
    switch data[5] {
    case 1:
      guard data.count >= 7 else { return 7 }
      let count = Int(data[6])
      guard count <= MeshMessagePolicy.maxInvMessageIds else { return nil }
      return 7 + count * 16
    case 2:
      return 22
    case 3:
      guard data.count >= 39 else { return 39 }
      let messageType = Int(data[6])
      let payloadLength = ByteUtils.readUInt16(data, offset: 37)
      guard let policy = try? MeshMessagePolicy.get(messageType) else { return nil }
      guard payloadLength <= policy.maxPayloadBytes else { return nil }
      return 39 + payloadLength
    case 4:
      return 31
    case 5:
      guard data.count >= 12 else { return 12 }
      let count = Int(data[11])
      guard count <= MeshMessagePolicy.maxInvPageMessageIds else { return nil }
      return 12 + count * 21
    case 6:
      guard data.count >= 7 else { return 7 }
      let count = Int(data[6])
      guard count <= MeshMessagePolicy.maxReqBatchMessageIds else { return nil }
      return 7 + count * 16
    default:
      return nil
    }
  }

  private static func requirePrefix(_ data: Data, frameType: UInt8) throws {
    guard data.count >= 6 else {
      throw NSError(domain: "OfflineMesh", code: 12, userInfo: [NSLocalizedDescriptionKey: "Frame too short"])
    }
    guard data.subdata(in: 0..<4) == magic else {
      throw NSError(domain: "OfflineMesh", code: 13, userInfo: [NSLocalizedDescriptionKey: "Invalid magic"])
    }
    guard data[4] == version else {
      throw NSError(domain: "OfflineMesh", code: 14, userInfo: [NSLocalizedDescriptionKey: "Invalid version"])
    }
    guard data[5] == frameType else {
      throw NSError(domain: "OfflineMesh", code: 15, userInfo: [NSLocalizedDescriptionKey: "Invalid frame type"])
    }
  }
}
