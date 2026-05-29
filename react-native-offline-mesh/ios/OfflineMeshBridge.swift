import Foundation
import React

@objc final class OfflineMeshBridge: NSObject {
  @objc static let shared = OfflineMeshBridge()

  private let manager = MeshManager()

  @objc func getOrCreateNodeId(_ resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    resolve(manager.getOrCreateNodeId())
  }

  @objc func getStatus(_ resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    resolve(manager.getStatus().toDictionary())
  }

  @objc func getPowerMode(_ resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    resolve(manager.getPowerMode())
  }

  @objc func setPowerMode(_ mode: String, resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    manager.setPowerMode(mode)
    resolve(nil)
  }

  @objc func getRequiredPermissions(_ resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    resolve([])
  }

  @objc func start(_ resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    manager.start()
    resolve(nil)
  }

  @objc func stop(_ resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    manager.stop()
    resolve(nil)
  }

  @objc func sendMessage(_ input: NSDictionary, resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    do {
      let type = input["type"] as? Int ?? 0
      let payload = input["payload"] as? String ?? ""
      let flags = input["flags"] as? Int ?? 0
      resolve(try manager.sendMessage(type: type, payload: payload, flags: flags).toDictionary())
    } catch {
      reject("IOS_MESH_SEND_FAILED", error.localizedDescription, error)
    }
  }

  @objc func sendNormalMessage(_ payload: String, resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    do {
      resolve(try manager.sendMessage(type: 1, payload: payload, flags: 0).toDictionary())
    } catch {
      reject("IOS_MESH_SEND_FAILED", error.localizedDescription, error)
    }
  }

  @objc func sendPriorityMessage(_ payload: String, resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    do {
      resolve(try manager.sendMessage(type: 2, payload: payload, flags: 0).toDictionary())
    } catch {
      reject("IOS_MESH_SEND_FAILED", error.localizedDescription, error)
    }
  }

  @objc func sendStatusMessage(_ flags: Double, payload: String?, resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    do {
      resolve(try manager.sendMessage(type: 3, payload: payload ?? "", flags: Int(flags)).toDictionary())
    } catch {
      reject("IOS_MESH_SEND_FAILED", error.localizedDescription, error)
    }
  }

  @objc func clearExpired(_ resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    manager.clearExpired()
    resolve(nil)
  }

  @objc func getStoredMessages(_ resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    resolve(manager.getStoredMessages().map { $0.toDictionary() })
  }

  @objc func clearAllLocalStateForDebug(_ resolve: RCTPromiseResolveBlock, reject: RCTPromiseRejectBlock) {
    manager.clearAllLocalStateForDebug()
    resolve(nil)
  }
}
