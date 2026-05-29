package com.offlinemesh.reactnative

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MeshFrameCodecTest {
  private val messageId = "11111111-2222-3333-4444-555555555555"
  private val nodeId = ByteUtils.hexToBytes("0102030405060708")

  @Test
  fun encodesAndDecodesInv() {
    val encoded = MeshFrameCodec.encodeInv(listOf(messageId))
    assertEquals(listOf(messageId), MeshFrameCodec.decodeInv(encoded).messageIds)
  }

  @Test
  fun encodesAndDecodesReq() {
    val encoded = MeshFrameCodec.encodeReq(messageId)
    assertEquals(messageId, MeshFrameCodec.decodeReq(encoded).messageId)
  }

  @Test
  fun encodesAndDecodesInventoryPage() {
    val encoded = MeshFrameCodec.encodeInventoryPage(
      MeshFrame.InventoryPage(
        cursor = 4,
        nextCursor = 20,
        hasMore = true,
        items = listOf(MeshFrame.InventoryPageItem(2, 12345, messageId))
      )
    )
    val decoded = MeshFrameCodec.decodeInventoryPage(encoded)
    assertEquals(4, decoded.cursor)
    assertEquals(20, decoded.nextCursor)
    assertEquals(true, decoded.hasMore)
    assertEquals(1, decoded.items.size)
    assertEquals(2, decoded.items.first().messageType)
    assertEquals(12345, decoded.items.first().createdAt)
    assertEquals(messageId, decoded.items.first().messageId)
  }

  @Test
  fun encodesAndDecodesRequestBatchWithBoundedIds() {
    val ids = (0 until MAX_REQ_BATCH_MESSAGE_IDS + 2)
      .map { index -> "10000000-0000-0000-0000-00000000000$index" }
    val encoded = MeshFrameCodec.encodeReqBatch(ids)
    val decoded = MeshFrameCodec.decodeReqBatch(encoded)
    assertEquals(ids.take(MAX_REQ_BATCH_MESSAGE_IDS), decoded.messageIds)
  }

  @Test
  fun encodesAndDecodesData() {
    val payload = byteArrayOf(1, 2, 3)
    val encoded = MeshFrameCodec.encodeData(
      MeshFrame.Data(2, 7, 1, 1000, messageId, nodeId, payload)
    )
    val decoded = MeshFrameCodec.decodeData(encoded)
    assertEquals(2, decoded.messageType)
    assertEquals(7, decoded.flags)
    assertEquals(1, decoded.hopCount)
    assertEquals(1000, decoded.createdAt)
    assertEquals(messageId, decoded.messageId)
    assertArrayEquals(nodeId, decoded.originNodeId)
    assertArrayEquals(payload, decoded.payload)
  }

  @Test
  fun encodesAndDecodesAck() {
    val encoded = MeshFrameCodec.encodeAck(MeshFrame.Ack(AckResult.NEW, messageId, nodeId))
    val decoded = MeshFrameCodec.decodeAck(encoded)
    assertEquals(AckResult.NEW, decoded.result)
    assertEquals(messageId, decoded.messageId)
    assertArrayEquals(nodeId, decoded.receiverNodeId)
  }

  @Test
  fun reportsExpectedFrameLengthForCompleteAndPartialData() {
    val encoded = MeshFrameCodec.encodeData(
      MeshFrame.Data(2, 7, 1, 1000, messageId, nodeId, byteArrayOf(1, 2, 3, 4))
    )

    assertEquals(encoded.size, MeshFrameCodec.expectedFrameLength(encoded))
    assertEquals(encoded.size, MeshFrameCodec.expectedFrameLength(encoded.copyOfRange(0, 39)))
    assertEquals(39, MeshFrameCodec.expectedFrameLength(encoded.copyOfRange(0, 10)))
  }

  @Test
  fun rejectsOversizedFrameHeadersDuringLengthDetection() {
    val invalidInv = byteArrayOf(0x41, 0x41, 0x47, 0x31, 1, 1, (MAX_INV_MESSAGE_IDS + 1).toByte())
    assertNull(MeshFrameCodec.expectedFrameLength(invalidInv))

    val oversizedData = MeshFrameCodec.encodeData(
      MeshFrame.Data(3, 0, 0, 1000, messageId, nodeId, ByteArray(80))
    ).clone()
    oversizedData[37] = 0x00
    oversizedData[38] = 0x51
    assertNull(MeshFrameCodec.expectedFrameLength(oversizedData.copyOfRange(0, 39)))
  }

  @Test(expected = IllegalArgumentException::class)
  fun rejectsInvalidInventoryPageLength() {
    val encoded = MeshFrameCodec.encodeInventoryPage(
      MeshFrame.InventoryPage(
        cursor = 0,
        nextCursor = 0,
        hasMore = false,
        items = listOf(MeshFrame.InventoryPageItem(1, 1, messageId))
      )
    )
    MeshFrameCodec.decodeInventoryPage(encoded.copyOfRange(0, encoded.size - 1))
  }
}
