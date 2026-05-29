package com.offlinemesh.reactnative

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.os.ParcelUuid

class BleAdvertiser(
  private val bluetoothAdapter: BluetoothAdapter?,
  private val events: MeshEvents
) {
  private var advertiser: BluetoothLeAdvertiser? = null
  private var callback: AdvertiseCallback? = null
  private var advertisedMetadata: MeshAdvertiseMetadata? = null
  var isAdvertising: Boolean = false
    private set

  @SuppressLint("MissingPermission")
  fun startIfNeeded(
    shouldAdvertise: Boolean,
    profile: MeshPowerProfile,
    metadata: MeshAdvertiseMetadata?
  ) {
    val adapter = bluetoothAdapter
    if (!shouldAdvertise || metadata == null || adapter == null || !adapter.isEnabled) {
      stop()
      return
    }
    if ((isAdvertising || callback != null) && advertisedMetadata == metadata) {
      return
    }
    if (isAdvertising || callback != null) {
      stop()
    }
    advertiser = adapter.bluetoothLeAdvertiser ?: run {
      events.emitLog(
        MeshLogLevel.WARN,
        "BLE advertiser unavailable: multipleAdvertisementSupported=${adapter.isMultipleAdvertisementSupported}"
      )
      return
    }
    val settings = AdvertiseSettings.Builder()
      .setAdvertiseMode(profile.advertiseMode)
      .setConnectable(true)
      .setTxPowerLevel(profile.txPowerLevel)
      .build()
    val advertiseData = AdvertiseData.Builder()
      .setIncludeDeviceName(false)
      .setIncludeTxPowerLevel(false)
      .addServiceUuid(ParcelUuid(MeshUuid.SERVICE_UUID))
      .build()
    var fallbackStarted = false
    val advertiseCallback = object : AdvertiseCallback() {
      override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
        isAdvertising = true
        events.emitLog(MeshLogLevel.INFO, "Advertising started")
      }

      override fun onStartFailure(errorCode: Int) {
        if (!fallbackStarted && errorCode == ADVERTISE_FAILED_DATA_TOO_LARGE) {
          fallbackStarted = true
          advertisedMetadata = null
          events.emitLog(MeshLogLevel.WARN, "Advertising metadata too large; falling back to service UUID only")
          runCatching {
            advertiser?.startAdvertising(settings, advertiseData, this)
          }.onFailure { fallbackError ->
            callback = null
            advertiser = null
            isAdvertising = false
            events.emitLog(MeshLogLevel.ERROR, "Advertising fallback failed: ${fallbackError.message}")
          }
          return
        }
        callback = null
        advertiser = null
        advertisedMetadata = null
        isAdvertising = false
        events.emitLog(MeshLogLevel.ERROR, "Advertising failed: $errorCode")
      }
    }
    callback = advertiseCallback
    events.emitLog(
      MeshLogLevel.DEBUG,
      "Advertising start requested: multipleAdvertisementSupported=${adapter.isMultipleAdvertisementSupported}"
    )
    val scanResponse = AdvertiseData.Builder()
      .setIncludeDeviceName(false)
      .setIncludeTxPowerLevel(false)
      .addServiceData(ParcelUuid(MeshUuid.SERVICE_UUID), MeshAdvertiseMetadataCodec.encode(metadata))
      .build()

    runCatching {
      advertiser?.startAdvertising(settings, advertiseData, scanResponse, advertiseCallback)
      advertisedMetadata = metadata
    }.onFailure { error ->
      events.emitLog(MeshLogLevel.WARN, "Advertising metadata failed; falling back to service UUID only: ${error.message}")
      runCatching {
        advertiser?.startAdvertising(settings, advertiseData, advertiseCallback)
        advertisedMetadata = null
      }.onFailure { fallbackError ->
        callback = null
        advertiser = null
        advertisedMetadata = null
        isAdvertising = false
        events.emitLog(MeshLogLevel.ERROR, "Advertising fallback failed: ${fallbackError.message}")
      }
    }
  }

  @SuppressLint("MissingPermission")
  fun stop() {
    val currentAdvertiser = advertiser ?: return
    val currentCallback = callback ?: return
    currentAdvertiser.stopAdvertising(currentCallback)
    callback = null
    advertiser = null
    advertisedMetadata = null
    isAdvertising = false
    events.emitLog(MeshLogLevel.INFO, "Advertising stopped")
  }
}
