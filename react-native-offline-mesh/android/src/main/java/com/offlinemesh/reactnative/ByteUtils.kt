package com.offlinemesh.reactnative

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID

object ByteUtils {
  fun writeUint16(value: Int): ByteArray =
    ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(value.toShort()).array()

  fun writeUint32(value: Long): ByteArray =
    ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value.toInt()).array()

  fun readUint16(bytes: ByteArray, offset: Int): Int =
    ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.BIG_ENDIAN).short.toInt() and 0xFFFF

  fun readUint32(bytes: ByteArray, offset: Int): Long =
    ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL

  fun uuidToBytes(uuid: String): ByteArray {
    val value = UUID.fromString(uuid)
    return ByteBuffer.allocate(16)
      .order(ByteOrder.BIG_ENDIAN)
      .putLong(value.mostSignificantBits)
      .putLong(value.leastSignificantBits)
      .array()
  }

  fun bytesToUuid(bytes: ByteArray): String {
    require(bytes.size == 16) { "UUID requires 16 bytes" }
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
    return UUID(buffer.long, buffer.long).toString()
  }

  fun sha256Truncate8(input: ByteArray): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256").digest(input)
    return digest.copyOfRange(0, 8)
  }

  fun bytesToHex(bytes: ByteArray): String =
    bytes.joinToString(separator = "") { byte -> "%02x".format(byte) }

  fun hexToBytes(hex: String): ByteArray {
    val normalized = hex.replace("-", "")
    require(normalized.length % 2 == 0) { "Hex length must be even" }
    return normalized.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
  }

  fun sliceForOffset(bytes: ByteArray, offset: Int): ByteArray {
    if (offset <= 0) {
      return bytes
    }
    if (offset >= bytes.size) {
      return ByteArray(0)
    }
    return bytes.copyOfRange(offset, bytes.size)
  }

  fun sliceWindow(bytes: ByteArray, offset: Int, maxLength: Int): ByteArray {
    if (offset < 0 || maxLength <= 0 || offset >= bytes.size) {
      return ByteArray(0)
    }
    val endExclusive = minOf(bytes.size, offset + maxLength)
    return bytes.copyOfRange(offset, endExclusive)
  }
}
