import CryptoKit
import Foundation

enum ByteUtils {
  static func writeUInt16(_ value: Int) -> Data {
    var be = UInt16(value).bigEndian
    return Data(bytes: &be, count: 2)
  }

  static func writeUInt32(_ value: Int) -> Data {
    var be = UInt32(value).bigEndian
    return Data(bytes: &be, count: 4)
  }

  static func readUInt16(_ data: Data, offset: Int) -> Int {
    let value = data.subdata(in: offset..<(offset + 2)).withUnsafeBytes { pointer in
      pointer.load(as: UInt16.self)
    }
    return Int(UInt16(bigEndian: value))
  }

  static func readUInt32(_ data: Data, offset: Int) -> Int {
    let value = data.subdata(in: offset..<(offset + 4)).withUnsafeBytes { pointer in
      pointer.load(as: UInt32.self)
    }
    return Int(UInt32(bigEndian: value))
  }

  static func uuidToBytes(_ uuid: String) throws -> Data {
    guard let value = UUID(uuidString: uuid) else {
      throw NSError(domain: "OfflineMesh", code: 1, userInfo: [NSLocalizedDescriptionKey: "Invalid UUID"])
    }
    var uuidBytes = value.uuid
    return withUnsafePointer(to: &uuidBytes) { pointer in
      Data(bytes: pointer, count: 16)
    }
  }

  static func bytesToUuid(_ data: Data) -> String {
    let tuple = data.withUnsafeBytes { pointer in
      pointer.load(as: uuid_t.self)
    }
    return UUID(uuid: tuple).uuidString.lowercased()
  }

  static func dataToHex(_ data: Data) -> String {
    data.map { String(format: "%02x", $0) }.joined()
  }

  static func hexToData(_ string: String) -> Data {
    var data = Data(capacity: string.count / 2)
    var index = string.startIndex
    while index < string.endIndex {
      let next = string.index(index, offsetBy: 2)
      let byte = UInt8(string[index..<next], radix: 16) ?? 0
      data.append(byte)
      index = next
    }
    return data
  }

  static func sha256Truncate8(_ input: Data) -> Data {
    let hash = SHA256.hash(data: input)
    return Data(hash.prefix(8))
  }

  static func sliceForOffset(_ data: Data, offset: Int) -> Data {
    if offset <= 0 {
      return data
    }
    if offset >= data.count {
      return Data()
    }
    return data.subdata(in: offset..<data.count)
  }

  static func sliceWindow(_ data: Data, offset: Int, maxLength: Int) -> Data {
    if offset < 0 || offset >= data.count || maxLength <= 0 {
      return Data()
    }
    let end = min(offset + maxLength, data.count)
    return data.subdata(in: offset..<end)
  }
}

extension Data {
  static func + (lhs: Data, rhs: Data) -> Data {
    var data = lhs
    data.append(rhs)
    return data
  }
}
