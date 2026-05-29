package com.offlinemesh.reactnative

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Handler
import android.os.ParcelUuid
import android.os.Looper

class BleScanner(
  private val bluetoothAdapter: BluetoothAdapter?,
  private val events: MeshEvents,
  private val powerProfile: () -> MeshPowerProfile,
  private val hasInventory: () -> Boolean,
  private val isPeerMetadataCurrent: (String, MeshAdvertiseMetadata) -> Boolean,
  private val onDeviceDiscovered: (BluetoothDevice, MeshAdvertiseMetadata?) -> Unit
) {
  private val lastAttemptByAddress = mutableMapOf<String, Long>()
  private val handler = Handler(Looper.getMainLooper())
  private var callback: ScanCallback? = null
  private var shouldRun = false
  private var pausedForSync = false
  var isScanning: Boolean = false
    private set

  @SuppressLint("MissingPermission")
  fun start() {
    shouldRun = true
    pausedForSync = false
    scheduleScanCycle(0L)
  }

  fun restart() {
    if (!shouldRun || pausedForSync) {
      return
    }
    handler.removeCallbacksAndMessages(null)
    stopHardwareScan()
    scheduleScanCycle(0L)
  }

  fun pauseForSync() {
    pausedForSync = true
    handler.removeCallbacksAndMessages(null)
    stopHardwareScan()
  }

  fun resumeAfterSync() {
    if (!shouldRun) {
      return
    }
    pausedForSync = false
    scheduleScanCycle(0L)
  }

  @SuppressLint("MissingPermission")
  fun stop() {
    shouldRun = false
    pausedForSync = false
    handler.removeCallbacksAndMessages(null)
    stopHardwareScan()
  }

  private fun scheduleScanCycle(delayMs: Long) {
    handler.postDelayed({
      startScanWindow()
    }, delayMs)
  }

  @SuppressLint("MissingPermission")
  private fun startScanWindow() {
    if (!shouldRun || pausedForSync) {
      return
    }
    val profile = powerProfile()
    startHardwareScan(profile.scanMode)
    if (profile.continuousScan) {
      return
    }
    val windowMs = if (hasInventory()) profile.inventoryScanWindowMs else profile.scanWindowMs
    val pauseMs = if (hasInventory()) profile.inventoryScanPauseMs else profile.scanPauseMs
    handler.postDelayed({
      stopHardwareScan()
      if (shouldRun && !pausedForSync) {
        scheduleScanCycle(pauseMs)
      }
    }, windowMs)
  }

  @SuppressLint("MissingPermission")
  private fun startHardwareScan(scanMode: Int) {
    val adapter = bluetoothAdapter ?: run {
      events.emitLog(MeshLogLevel.WARN, "Bluetooth adapter unavailable")
      return
    }
    if (!adapter.isEnabled || isScanning) {
      return
    }
    val scanner = adapter.bluetoothLeScanner ?: run {
      events.emitLog(MeshLogLevel.WARN, "BLE scanner unavailable")
      return
    }
    val scanCallback = object : ScanCallback() {
      override fun onScanResult(callbackType: Int, result: ScanResult) {
        val device = result.device ?: return
        val metadata = MeshAdvertiseMetadataCodec.decodeOrNull(
          result.scanRecord?.getServiceData(ParcelUuid(MeshUuid.SERVICE_UUID))
        )
        if (metadata != null && isPeerMetadataCurrent(device.address, metadata)) {
          events.emitLog(
            MeshLogLevel.DEBUG,
            "Skipping ${device.address}; advertised inventory digest unchanged"
          )
          return
        }
        val now = System.currentTimeMillis()
        val lastAttempt = lastAttemptByAddress[device.address] ?: 0L
        if (now - lastAttempt < 15_000L) {
          return
        }
        lastAttemptByAddress[device.address] = now
        events.emitLog(
          MeshLogLevel.INFO,
          "BLE device discovered ${device.address} rssi=${result.rssi} metadata=${metadata != null}"
        )
        onDeviceDiscovered(device, metadata)
      }

      override fun onScanFailed(errorCode: Int) {
        callback = null
        isScanning = false
        events.emitLog(MeshLogLevel.ERROR, "BLE scan failed: $errorCode")
      }
    }
    scanner.startScan(
      listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(MeshUuid.SERVICE_UUID)).build()),
      ScanSettings.Builder().setScanMode(scanMode).build(),
      scanCallback
    )
    callback = scanCallback
    isScanning = true
    events.emitLog(MeshLogLevel.INFO, "Scanning started")
  }

  @SuppressLint("MissingPermission")
  private fun stopHardwareScan() {
    val adapter = bluetoothAdapter ?: return
    val scanner = adapter.bluetoothLeScanner ?: return
    val currentCallback = callback ?: return
    scanner.stopScan(currentCallback)
    callback = null
    isScanning = false
    events.emitLog(MeshLogLevel.INFO, "Scanning stopped")
  }
}
