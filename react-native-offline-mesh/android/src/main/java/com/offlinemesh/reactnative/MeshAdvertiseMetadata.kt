package com.offlinemesh.reactnative

import java.io.ByteArrayOutputStream

data class MeshAdvertiseMetadata(
  val inventoryVersionId: Long
)

object MeshAdvertiseMetadataCodec {
  const val WIRE_SIZE = 4

  fun encode(metadata: MeshAdvertiseMetadata): ByteArray =
    ByteUtils.writeUint32(metadata.inventoryVersionId)

  fun decodeOrNull(bytes: ByteArray?): MeshAdvertiseMetadata? {
    if (bytes == null || bytes.size != WIRE_SIZE) {
      return null
    }
    return MeshAdvertiseMetadata(
      inventoryVersionId = ByteUtils.readUint32(bytes, 0)
    )
  }

  fun computeInventoryVersionId(candidates: List<RelayCandidate>): Long {
    val buffer = ByteArrayOutputStream()
    candidates
      .sortedBy { candidate -> candidate.messageId }
      .forEach { candidate ->
        buffer.write(ByteUtils.uuidToBytes(candidate.messageId))
        buffer.write(candidate.messageType)
        buffer.write(ByteUtils.writeUint32(candidate.createdAt))
      }
    return ByteUtils.readUint32(ByteUtils.sha256Truncate8(buffer.toByteArray()), 0)
  }

  fun forInventory(candidates: List<RelayCandidate>): MeshAdvertiseMetadata? {
    if (candidates.isEmpty()) {
      return null
    }
    return MeshAdvertiseMetadata(
      inventoryVersionId = computeInventoryVersionId(candidates)
    )
  }
}
