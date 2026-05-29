package com.offlinemesh.reactnative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MeshAdvertiseMetadataCodecTest {
  private val first = RelayCandidate(
    messageId = "11111111-1111-1111-1111-111111111111",
    messageType = 1,
    createdAt = 1000,
    payloadAvailable = true,
    terminalFanoutClosed = false,
    backoffUntil = null,
    localExpireAt = 2000
  )
  private val second = RelayCandidate(
    messageId = "22222222-2222-2222-2222-222222222222",
    messageType = 2,
    createdAt = 1001,
    payloadAvailable = true,
    terminalFanoutClosed = false,
    backoffUntil = null,
    localExpireAt = 2001
  )

  @Test
  fun encodesAndDecodesOnlyInventoryVersionId() {
    val metadata = MeshAdvertiseMetadata(inventoryVersionId = 0x01020304)
    val encoded = MeshAdvertiseMetadataCodec.encode(metadata)
    val decoded = MeshAdvertiseMetadataCodec.decodeOrNull(encoded)

    assertEquals(4, encoded.size)
    assertEquals(metadata, decoded)
  }

  @Test
  fun rejectsInvalidMetadata() {
    assertNull(MeshAdvertiseMetadataCodec.decodeOrNull(byteArrayOf(1, 2, 3)))
    assertNull(MeshAdvertiseMetadataCodec.decodeOrNull(byteArrayOf(1, 2, 3, 4, 5)))
  }

  @Test
  fun inventoryVersionIdIsStableAcrossInputOrder() {
    val left = MeshAdvertiseMetadataCodec.computeInventoryVersionId(listOf(first, second))
    val right = MeshAdvertiseMetadataCodec.computeInventoryVersionId(listOf(second, first))

    assertEquals(left, right)
  }

  @Test
  fun inventoryVersionIdChangesWhenInventoryChanges() {
    val oneMessage = MeshAdvertiseMetadataCodec.computeInventoryVersionId(listOf(first))
    val twoMessages = MeshAdvertiseMetadataCodec.computeInventoryVersionId(listOf(first, second))

    assertNotEquals(oneMessage, twoMessages)
  }
}
