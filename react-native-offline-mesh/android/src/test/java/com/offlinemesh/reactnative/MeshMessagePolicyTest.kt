package com.offlinemesh.reactnative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshMessagePolicyTest {
  @Test
  fun returnsExpectedNormalPolicy() {
    val policy = MeshMessagePolicy.get(1)
    assertEquals(15 * 60L, policy.ttlSeconds)
    assertEquals(5, policy.maxHop)
    assertEquals(3, policy.fanoutLimit)
    assertEquals(180, policy.maxPayloadBytes)
    assertEquals("terminal_close", policy.fanoutMode)
  }

  @Test
  fun returnsExpectedPriorityPolicy() {
    val policy = MeshMessagePolicy.get(2)
    assertEquals("backoff_reopen", policy.fanoutMode)
    assertEquals(120L, policy.fanoutBackoffSeconds)
    assertEquals(CLOCK_DRIFT_TOLERANCE_SECONDS, policy.clockDriftToleranceSeconds)
  }

  @Test
  fun computesExpireWithoutRenewingOnEveryHop() {
    val expireAt = MeshMessagePolicy.computeLocalExpireAt(1000, 1300, 1300, 1)
    assertEquals(1300 + 15 * 60L, expireAt)
  }

  @Test(expected = IllegalArgumentException::class)
  fun rejectsFutureClockDrift() {
    MeshMessagePolicy.computeLocalExpireAt(2000, 1000, 1000, 1)
  }

  @Test
  fun inventoryLimitConstantMatchesProtocol() {
    assertTrue(MAX_INV_MESSAGE_IDS == 8)
  }
}
