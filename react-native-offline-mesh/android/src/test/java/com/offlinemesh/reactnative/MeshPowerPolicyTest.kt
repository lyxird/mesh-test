package com.offlinemesh.reactnative

import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshPowerPolicyTest {
  @Test
  fun lowPowerPrioritizesLongRunningAdvertising() {
    val policy = MeshPowerPolicy.get(MeshPowerMode.LOW_POWER)

    assertEquals(ScanSettings.SCAN_MODE_LOW_POWER, policy.scanMode)
    assertEquals(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER, policy.advertiseMode)
    assertEquals(AdvertiseSettings.ADVERTISE_TX_POWER_LOW, policy.txPowerLevel)
    assertEquals(5_000L, policy.scanWindowMs)
    assertEquals(120_000L, policy.scanPauseMs)
    assertFalse(policy.continuousScan)
    assertFalse(policy.priorityLowLatencyBoostEnabled)
  }

  @Test
  fun balancedUsesDutyCycleAndMediumAdvertising() {
    val policy = MeshPowerPolicy.get(MeshPowerMode.BALANCED)

    assertEquals(ScanSettings.SCAN_MODE_BALANCED, policy.scanMode)
    assertEquals(AdvertiseSettings.ADVERTISE_MODE_BALANCED, policy.advertiseMode)
    assertEquals(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM, policy.txPowerLevel)
    assertEquals(20_000L, policy.inventoryScanWindowMs)
    assertEquals(40_000L, policy.inventoryScanPauseMs)
    assertEquals(10_000L, policy.scanWindowMs)
    assertEquals(60_000L, policy.scanPauseMs)
    assertTrue(policy.priorityLowLatencyBoostEnabled)
  }

  @Test
  fun lowLatencyKeepsDemoBehavior() {
    val policy = MeshPowerPolicy.get(MeshPowerMode.LOW_LATENCY)

    assertEquals(ScanSettings.SCAN_MODE_LOW_LATENCY, policy.scanMode)
    assertEquals(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY, policy.advertiseMode)
    assertEquals(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH, policy.txPowerLevel)
    assertTrue(policy.continuousScan)
  }
}
