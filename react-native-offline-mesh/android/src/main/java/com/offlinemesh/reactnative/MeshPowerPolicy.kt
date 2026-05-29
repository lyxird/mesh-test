package com.offlinemesh.reactnative

import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanSettings

enum class MeshPowerMode(val wireValue: String) {
  LOW_POWER("lowPower"),
  BALANCED("balanced"),
  LOW_LATENCY("lowLatency");

  companion object {
    fun fromWireValue(value: String): MeshPowerMode =
      entries.firstOrNull { it.wireValue == value } ?: BALANCED
  }
}

data class MeshPowerProfile(
  val scanMode: Int,
  val advertiseMode: Int,
  val txPowerLevel: Int,
  val scanWindowMs: Long,
  val scanPauseMs: Long,
  val inventoryScanWindowMs: Long,
  val inventoryScanPauseMs: Long,
  val continuousScan: Boolean,
  val priorityLowLatencyBoostEnabled: Boolean
)

object MeshPowerPolicy {
  fun get(mode: MeshPowerMode): MeshPowerProfile =
    when (mode) {
      MeshPowerMode.LOW_POWER -> MeshPowerProfile(
        scanMode = ScanSettings.SCAN_MODE_LOW_POWER,
        advertiseMode = AdvertiseSettings.ADVERTISE_MODE_LOW_POWER,
        txPowerLevel = AdvertiseSettings.ADVERTISE_TX_POWER_LOW,
        scanWindowMs = 5_000L,
        scanPauseMs = 120_000L,
        inventoryScanWindowMs = 10_000L,
        inventoryScanPauseMs = 90_000L,
        continuousScan = false,
        priorityLowLatencyBoostEnabled = false
      )
      MeshPowerMode.BALANCED -> MeshPowerProfile(
        scanMode = ScanSettings.SCAN_MODE_BALANCED,
        advertiseMode = AdvertiseSettings.ADVERTISE_MODE_BALANCED,
        txPowerLevel = AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM,
        scanWindowMs = 10_000L,
        scanPauseMs = 60_000L,
        inventoryScanWindowMs = 20_000L,
        inventoryScanPauseMs = 40_000L,
        continuousScan = false,
        priorityLowLatencyBoostEnabled = true
      )
      MeshPowerMode.LOW_LATENCY -> MeshPowerProfile(
        scanMode = ScanSettings.SCAN_MODE_LOW_LATENCY,
        advertiseMode = AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY,
        txPowerLevel = AdvertiseSettings.ADVERTISE_TX_POWER_HIGH,
        scanWindowMs = Long.MAX_VALUE,
        scanPauseMs = 0L,
        inventoryScanWindowMs = Long.MAX_VALUE,
        inventoryScanPauseMs = 0L,
        continuousScan = true,
        priorityLowLatencyBoostEnabled = true
      )
    }
}
