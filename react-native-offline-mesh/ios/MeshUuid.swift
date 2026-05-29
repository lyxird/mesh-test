import CoreBluetooth
import Foundation

enum MeshUuid {
  static let service = CBUUID(string: "7e570001-3c3a-4a8f-9f1d-111111111111")
  static let inv = CBUUID(string: "7e570002-3c3a-4a8f-9f1d-111111111111")
  static let req = CBUUID(string: "7e570003-3c3a-4a8f-9f1d-111111111111")
  static let data = CBUUID(string: "7e570004-3c3a-4a8f-9f1d-111111111111")
  static let ack = CBUUID(string: "7e570005-3c3a-4a8f-9f1d-111111111111")
  static let invPage = CBUUID(string: "7e570006-3c3a-4a8f-9f1d-111111111111")
  static let reqBatch = CBUUID(string: "7e570007-3c3a-4a8f-9f1d-111111111111")
  static let invVersion = CBUUID(string: "7e570008-3c3a-4a8f-9f1d-111111111111")
}
