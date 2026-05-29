package com.offlinemesh.reactnative

import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule

class MeshEvents(private val reactContext: ReactApplicationContext) {
  companion object {
    const val MESSAGE_EVENT = "OfflineMeshMessage"
    const val STATUS_EVENT = "OfflineMeshStatus"
    const val LOG_EVENT = "OfflineMeshLog"
  }

  fun emitMessage(message: MeshIncomingMessage) {
    emit(MESSAGE_EVENT, Arguments.createMap().apply {
      putString("messageId", message.messageId)
      putString("originNodeId", message.originNodeId)
      putInt("type", message.type)
      putInt("flags", message.flags)
      putInt("hopCount", message.hopCount)
      putDouble("createdAt", message.createdAt.toDouble())
      putDouble("receivedAt", message.receivedAt.toDouble())
      putString("payload", message.payload)
    })
  }

  fun emitStatus(status: MeshStatus) {
    emit(STATUS_EVENT, Arguments.createMap().apply {
      putBoolean("isRunning", status.isRunning)
      putBoolean("isScanning", status.isScanning)
      putBoolean("isAdvertising", status.isAdvertising)
      putString("nodeId", status.nodeId)
      putInt("activeInventoryCount", status.activeInventoryCount)
      putBoolean("hasPriorityMessage", status.hasPriorityMessage)
      putString("powerMode", status.powerMode)
      putInt("nearbyPeerCount", status.nearbyPeerCount)
    })
  }

  fun emitLog(level: MeshLogLevel, message: String) {
    emit(LOG_EVENT, Arguments.createMap().apply {
      putString("level", level.name.lowercase())
      putString("message", message)
      putDouble("timestamp", System.currentTimeMillis().toDouble())
    })
  }

  private fun emit(eventName: String, payload: WritableMap) {
    if (!reactContext.hasActiveReactInstance()) {
      return
    }
    reactContext
      .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
      .emit(eventName, payload)
  }
}
