package com.offlinemesh.reactnative

object MeshFrameCodec {
  private val magic = byteArrayOf(0x41, 0x41, 0x47, 0x31)
  private const val version: Byte = 1

  fun encodeInv(messageIds: List<String>): ByteArray {
    val bounded = messageIds.take(MAX_INV_MESSAGE_IDS)
    val ids = bounded.flatMap { ByteUtils.uuidToBytes(it).toList() }
    return magic + byteArrayOf(version, 1, bounded.size.toByte()) + ids.toByteArray()
  }

  fun decodeInv(bytes: ByteArray): MeshFrame.Inv {
    requirePrefix(bytes, 1)
    val count = bytes[6].toInt() and 0xFF
    require(bytes.size == 7 + count * 16) { "Invalid INV length" }
    val ids = mutableListOf<String>()
    repeat(count) { index ->
      val start = 7 + index * 16
      ids += ByteUtils.bytesToUuid(bytes.copyOfRange(start, start + 16))
    }
    return MeshFrame.Inv(ids)
  }

  fun encodeInventoryPage(frame: MeshFrame.InventoryPage): ByteArray {
    val bounded = frame.items.take(MAX_INV_PAGE_MESSAGE_IDS)
    val header = mutableListOf<Byte>()
    header += magic.toList()
    header += version
    header += 5.toByte()
    header += ByteUtils.writeUint16(frame.cursor).toList()
    header += ByteUtils.writeUint16(frame.nextCursor).toList()
    header += if (frame.hasMore) 1.toByte() else 0.toByte()
    header += bounded.size.toByte()

    val items = bounded.flatMap { item ->
      val bytes = mutableListOf<Byte>()
      bytes += item.messageType.toByte()
      bytes += ByteUtils.writeUint32(item.createdAt).toList()
      bytes += ByteUtils.uuidToBytes(item.messageId).toList()
      bytes
    }

    return header.toByteArray() + items.toByteArray()
  }

  fun decodeInventoryPage(bytes: ByteArray): MeshFrame.InventoryPage {
    requirePrefix(bytes, 5)
    require(bytes.size >= 12) { "Invalid INV_PAGE length" }
    val count = bytes[11].toInt() and 0xFF
    require(bytes.size == 12 + count * 21) { "Invalid INV_PAGE length" }
    val items = mutableListOf<MeshFrame.InventoryPageItem>()
    repeat(count) { index ->
      val start = 12 + index * 21
      val messageType = bytes[start].toInt() and 0xFF
      require(messageType in 1..3) { "Invalid message type" }
      items += MeshFrame.InventoryPageItem(
        messageType = messageType,
        createdAt = ByteUtils.readUint32(bytes, start + 1),
        messageId = ByteUtils.bytesToUuid(bytes.copyOfRange(start + 5, start + 21))
      )
    }
    return MeshFrame.InventoryPage(
      cursor = ByteUtils.readUint16(bytes, 6),
      nextCursor = ByteUtils.readUint16(bytes, 8),
      hasMore = (bytes[10].toInt() and 0xFF) == 1,
      items = items
    )
  }

  fun encodeReq(messageId: String): ByteArray =
    magic + byteArrayOf(version, 2) + ByteUtils.uuidToBytes(messageId)

  fun decodeReq(bytes: ByteArray): MeshFrame.Req {
    requirePrefix(bytes, 2)
    require(bytes.size == 22) { "Invalid REQ length" }
    return MeshFrame.Req(ByteUtils.bytesToUuid(bytes.copyOfRange(6, 22)))
  }

  fun encodeReqBatch(messageIds: List<String>): ByteArray {
    val bounded = messageIds.take(MAX_REQ_BATCH_MESSAGE_IDS)
    val ids = bounded.flatMap { ByteUtils.uuidToBytes(it).toList() }
    return magic + byteArrayOf(version, 6, bounded.size.toByte()) + ids.toByteArray()
  }

  fun decodeReqBatch(bytes: ByteArray): MeshFrame.ReqBatch {
    requirePrefix(bytes, 6)
    require(bytes.size >= 7) { "Invalid REQ_BATCH length" }
    val count = bytes[6].toInt() and 0xFF
    require(bytes.size == 7 + count * 16) { "Invalid REQ_BATCH length" }
    val ids = mutableListOf<String>()
    repeat(count) { index ->
      val start = 7 + index * 16
      ids += ByteUtils.bytesToUuid(bytes.copyOfRange(start, start + 16))
    }
    return MeshFrame.ReqBatch(ids)
  }

  fun encodeData(frame: MeshFrame.Data): ByteArray {
    val header = mutableListOf<Byte>()
    header += magic.toList()
    header += version
    header += 3.toByte()
    header += frame.messageType.toByte()
    header += frame.flags.toByte()
    header += frame.hopCount.toByte()
    header += ByteUtils.writeUint32(frame.createdAt).toList()
    header += ByteUtils.uuidToBytes(frame.messageId).toList()
    header += frame.originNodeId.toList()
    header += ByteUtils.writeUint16(frame.payload.size).toList()
    return header.toByteArray() + frame.payload
  }

  fun decodeData(bytes: ByteArray): MeshFrame.Data {
    requirePrefix(bytes, 3)
    require(bytes.size >= 39) { "Invalid DATA length" }
    val payloadLength = ByteUtils.readUint16(bytes, 37)
    require(bytes.size == 39 + payloadLength) { "Invalid payload length" }
    val messageType = bytes[6].toInt() and 0xFF
    require(messageType in 1..3) { "Invalid message type" }
    return MeshFrame.Data(
      messageType = messageType,
      flags = bytes[7].toInt() and 0xFF,
      hopCount = bytes[8].toInt() and 0xFF,
      createdAt = ByteUtils.readUint32(bytes, 9),
      messageId = ByteUtils.bytesToUuid(bytes.copyOfRange(13, 29)),
      originNodeId = bytes.copyOfRange(29, 37),
      payload = bytes.copyOfRange(39, bytes.size)
    )
  }

  fun encodeAck(frame: MeshFrame.Ack): ByteArray =
    magic + byteArrayOf(version, 4, frame.result.wireValue.toByte()) +
      ByteUtils.uuidToBytes(frame.messageId) +
      frame.receiverNodeId

  fun decodeAck(bytes: ByteArray): MeshFrame.Ack {
    requirePrefix(bytes, 4)
    require(bytes.size == 31) { "Invalid ACK length" }
    val result = AckResult.fromWireValue(bytes[6].toInt() and 0xFF)
      ?: throw IllegalArgumentException("Invalid ACK result")
    return MeshFrame.Ack(
      result = result,
      messageId = ByteUtils.bytesToUuid(bytes.copyOfRange(7, 23)),
      receiverNodeId = bytes.copyOfRange(23, 31)
    )
  }

  fun expectedFrameLength(bytes: ByteArray): Int? {
    if (bytes.size < 6) {
      return null
    }
    val frameType = bytes[5].toInt() and 0xFF
    return when (frameType) {
      1 -> {
        if (bytes.size < 7) {
          7
        } else {
          val count = bytes[6].toInt() and 0xFF
          if (count > MAX_INV_MESSAGE_IDS) null else 7 + (count * 16)
        }
      }
      2 -> 22
      3 -> {
        if (bytes.size < 39) {
          39
        } else {
          val messageType = bytes[6].toInt() and 0xFF
          val payloadLength = ByteUtils.readUint16(bytes, 37)
          val policy = runCatching { MeshMessagePolicy.get(messageType) }.getOrNull() ?: return null
          if (payloadLength > policy.maxPayloadBytes) null else 39 + payloadLength
        }
      }
      4 -> 31
      5 -> {
        if (bytes.size < 12) {
          12
        } else {
          val count = bytes[11].toInt() and 0xFF
          if (count > MAX_INV_PAGE_MESSAGE_IDS) null else 12 + (count * 21)
        }
      }
      6 -> {
        if (bytes.size < 7) {
          7
        } else {
          val count = bytes[6].toInt() and 0xFF
          if (count > MAX_REQ_BATCH_MESSAGE_IDS) null else 7 + (count * 16)
        }
      }
      else -> null
    }
  }

  private fun requirePrefix(bytes: ByteArray, frameType: Int) {
    require(bytes.size >= 6) { "Frame too short" }
    require(bytes.copyOfRange(0, 4).contentEquals(magic)) { "Invalid magic" }
    require(bytes[4] == version) { "Invalid version" }
    require((bytes[5].toInt() and 0xFF) == frameType) { "Invalid frame type" }
  }
}
