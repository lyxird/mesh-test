package com.offlinemesh.reactnative

import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableMap

class OfflineMeshModule(reactContext: ReactApplicationContext) :
  NativeOfflineMeshSpec(reactContext) {

  private val events = MeshEvents(reactContext)
  private val manager = MeshManager(reactContext, events)

  override fun getName(): String = NAME

  override fun getOrCreateNodeId(promise: Promise) {
    promise.resolve(manager.getOrCreateNodeId())
  }

  override fun getStatus(promise: Promise) {
    val status = manager.getStatus()
    promise.resolve(Arguments.createMap().apply {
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

  override fun getPowerMode(promise: Promise) {
    promise.resolve(manager.getPowerMode())
  }

  override fun setPowerMode(mode: String, promise: Promise) {
    runCatching { manager.setPowerMode(mode) }
      .onSuccess { promise.resolve(null) }
      .onFailure { promise.reject("MESH_SET_POWER_MODE_FAILED", it.message, it) }
  }

  override fun getRequiredPermissions(promise: Promise) {
    val permissions = Arguments.createArray()
    BlePermissionHelper.requiredPermissions().forEach(permissions::pushString)
    promise.resolve(permissions)
  }

  override fun start(promise: Promise) {
    runCatching { manager.start() }
      .onSuccess { promise.resolve(null) }
      .onFailure { promise.reject("MESH_START_FAILED", it.message, it) }
  }

  override fun stop(promise: Promise) {
    runCatching { manager.stop() }
      .onSuccess { promise.resolve(null) }
      .onFailure { promise.reject("MESH_STOP_FAILED", it.message, it) }
  }

  override fun sendMessage(input: ReadableMap, promise: Promise) {
    val type = input.getInt("type")
    val payload = input.getString("payload") ?: ""
    val flags = if (input.hasKey("flags") && !input.isNull("flags")) input.getInt("flags") else 0
    resolveMessagePromise(type, payload, flags, promise)
  }

  override fun sendNormalMessage(payload: String, promise: Promise) {
    resolveMessagePromise(1, payload, 0, promise)
  }

  override fun sendPriorityMessage(payload: String, promise: Promise) {
    resolveMessagePromise(2, payload, 0, promise)
  }

  override fun sendStatusMessage(flags: Double, payload: String?, promise: Promise) {
    resolveMessagePromise(3, payload ?: "", flags.toInt(), promise)
  }

  override fun clearExpired(promise: Promise) {
    runCatching { manager.clearExpired() }
      .onSuccess { promise.resolve(null) }
      .onFailure { promise.reject("MESH_CLEAR_EXPIRED_FAILED", it.message, it) }
  }

  override fun getStoredMessages(promise: Promise) {
    runCatching { manager.getStoredMessages() }
      .onSuccess { messages ->
        promise.resolve(Arguments.createArray().apply {
          messages.forEach { message ->
            pushMap(Arguments.createMap().apply {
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
        })
      }
      .onFailure { promise.reject("MESH_GET_STORED_MESSAGES_FAILED", it.message, it) }
  }

  override fun clearAllLocalStateForDebug(promise: Promise) {
    runCatching { manager.clearAllLocalStateForDebug() }
      .onSuccess { promise.resolve(null) }
      .onFailure { promise.reject("MESH_CLEAR_DEBUG_FAILED", it.message, it) }
  }

  override fun addListener(eventName: String) = Unit

  override fun removeListeners(count: Double) = Unit

  private fun resolveMessagePromise(type: Int, payload: String, flags: Int, promise: Promise) {
    runCatching { manager.sendMessage(type, payload, flags) }
      .onSuccess { message ->
        promise.resolve(Arguments.createMap().apply {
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
      .onFailure { promise.reject("MESH_SEND_FAILED", it.message, it) }
  }

  companion object {
    const val NAME = "OfflineMesh"
  }
}
