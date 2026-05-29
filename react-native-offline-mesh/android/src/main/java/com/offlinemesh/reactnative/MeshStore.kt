package com.offlinemesh.reactnative

import android.content.ContentValues

class MeshStore(private val database: MeshDatabase) {
  fun markSeen(
    messageId: String,
    messageType: Int,
    createdAt: Long,
    firstSeenAt: Long,
    localExpireAt: Long,
    payloadAvailable: Boolean,
    terminalFanoutClosed: Boolean,
    backoffUntil: Long?
  ) {
    database.writableDatabase.insertWithOnConflict(
      "seen_messages",
      null,
      ContentValues().apply {
        put("message_id", messageId)
        put("message_type", messageType)
        put("created_at", createdAt)
        put("first_seen_at", firstSeenAt)
        put("local_expire_at", localExpireAt)
        put("payload_available", if (payloadAvailable) 1 else 0)
        put("terminal_fanout_closed", if (terminalFanoutClosed) 1 else 0)
        put("backoff_until", backoffUntil)
      },
      android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
    )
  }

  fun hasSeen(messageId: String): Boolean =
    database.readableDatabase.rawQuery(
      "SELECT 1 FROM seen_messages WHERE message_id = ? LIMIT 1",
      arrayOf(messageId)
    ).use { cursor -> cursor.moveToFirst() }

  fun seenMessageIds(messageIds: Collection<String>): Set<String> {
    if (messageIds.isEmpty()) {
      return emptySet()
    }
    val placeholders = messageIds.joinToString(",") { "?" }
    return database.readableDatabase.rawQuery(
      "SELECT message_id FROM seen_messages WHERE message_id IN ($placeholders)",
      messageIds.toTypedArray()
    ).use { cursor ->
      buildSet {
        while (cursor.moveToNext()) {
          add(cursor.getString(0))
        }
      }
    }
  }

  fun upsertRelay(payload: RelayPayload) {
    database.writableDatabase.insertWithOnConflict(
      "relay_messages",
      null,
      ContentValues().apply {
        put("message_id", payload.messageId)
        put("message_type", payload.messageType)
        put("flags", payload.flags)
        put("created_at", payload.createdAt)
        put("first_seen_at", payload.firstSeenAt)
        put("local_expire_at", payload.localExpireAt)
        put("hop_count", payload.hopCount)
        put("origin_node_id", payload.originNodeId)
        put("payload", payload.payload)
        put("is_origin", if (payload.isOrigin) 1 else 0)
        put("terminal_fanout_closed", if (payload.terminalFanoutClosed) 1 else 0)
        put("backoff_until", payload.backoffUntil)
      },
      android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
    )
  }

  fun activeRelayCandidates(now: Long): List<RelayCandidate> =
    database.readableDatabase.rawQuery(
      """
      SELECT message_id, message_type, created_at, payload, terminal_fanout_closed, backoff_until, local_expire_at
      FROM relay_messages
      WHERE local_expire_at > ?
      """.trimIndent(),
      arrayOf(now.toString())
    ).use { cursor ->
      buildList {
        while (cursor.moveToNext()) {
          add(
            RelayCandidate(
              messageId = cursor.getString(0),
              messageType = cursor.getInt(1),
              createdAt = cursor.getLong(2),
              payloadAvailable = !cursor.isNull(3),
              terminalFanoutClosed = cursor.getInt(4) == 1,
              backoffUntil = if (cursor.isNull(5)) null else cursor.getLong(5),
              localExpireAt = cursor.getLong(6)
            )
          )
        }
      }
    }

  fun getRelayPayload(messageId: String): RelayPayload? =
    database.readableDatabase.rawQuery(
      """
      SELECT message_id, message_type, flags, created_at, first_seen_at, local_expire_at,
             hop_count, origin_node_id, payload, is_origin, terminal_fanout_closed, backoff_until
      FROM relay_messages
      WHERE message_id = ?
      LIMIT 1
      """.trimIndent(),
      arrayOf(messageId)
    ).use { cursor ->
      if (!cursor.moveToFirst()) {
        return null
      }
      RelayPayload(
        messageId = cursor.getString(0),
        messageType = cursor.getInt(1),
        flags = cursor.getInt(2),
        createdAt = cursor.getLong(3),
        firstSeenAt = cursor.getLong(4),
        localExpireAt = cursor.getLong(5),
        hopCount = cursor.getInt(6),
        originNodeId = cursor.getBlob(7),
        payload = if (cursor.isNull(8)) null else cursor.getBlob(8),
        isOrigin = cursor.getInt(9) == 1,
        terminalFanoutClosed = cursor.getInt(10) == 1,
        backoffUntil = if (cursor.isNull(11)) null else cursor.getLong(11)
      )
    }

  fun activeRelayPayloads(now: Long): List<RelayPayload> =
    database.readableDatabase.rawQuery(
      """
      SELECT message_id, message_type, flags, created_at, first_seen_at, local_expire_at,
             hop_count, origin_node_id, payload, is_origin, terminal_fanout_closed, backoff_until
      FROM relay_messages
      WHERE local_expire_at > ? AND payload IS NOT NULL
      ORDER BY created_at DESC
      LIMIT 100
      """.trimIndent(),
      arrayOf(now.toString())
    ).use { cursor ->
      buildList {
        while (cursor.moveToNext()) {
          add(
            RelayPayload(
              messageId = cursor.getString(0),
              messageType = cursor.getInt(1),
              flags = cursor.getInt(2),
              createdAt = cursor.getLong(3),
              firstSeenAt = cursor.getLong(4),
              localExpireAt = cursor.getLong(5),
              hopCount = cursor.getInt(6),
              originNodeId = cursor.getBlob(7),
              payload = cursor.getBlob(8),
              isOrigin = cursor.getInt(9) == 1,
              terminalFanoutClosed = cursor.getInt(10) == 1,
              backoffUntil = if (cursor.isNull(11)) null else cursor.getLong(11)
            )
          )
        }
      }
    }

  fun updateRelayState(messageId: String, terminalFanoutClosed: Boolean, backoffUntil: Long?, payload: ByteArray?) {
    database.writableDatabase.update(
      "relay_messages",
      ContentValues().apply {
        put("terminal_fanout_closed", if (terminalFanoutClosed) 1 else 0)
        put("backoff_until", backoffUntil)
        put("payload", payload)
      },
      "message_id = ?",
      arrayOf(messageId)
    )
    database.writableDatabase.update(
      "seen_messages",
      ContentValues().apply {
        put("payload_available", if (payload != null) 1 else 0)
        put("terminal_fanout_closed", if (terminalFanoutClosed) 1 else 0)
        put("backoff_until", backoffUntil)
      },
      "message_id = ?",
      arrayOf(messageId)
    )
  }

  fun insertDeliveredPeer(messageId: String, receiverNodeId: String, windowId: Long, result: AckResult, now: Long) {
    database.writableDatabase.insertWithOnConflict(
      "delivered_peers",
      null,
      ContentValues().apply {
        put("message_id", messageId)
        put("receiver_node_id", receiverNodeId)
        put("window_id", windowId)
        put("result", result.name.lowercase())
        put("created_at", now)
      },
      android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE
    )
  }

  fun countDeliveredPeers(messageId: String, windowId: Long): Int =
    database.readableDatabase.rawQuery(
      """
      SELECT COUNT(DISTINCT receiver_node_id)
      FROM delivered_peers
      WHERE message_id = ? AND window_id = ? AND result = 'new'
      """.trimIndent(),
      arrayOf(messageId, windowId.toString())
    ).use { cursor ->
      if (cursor.moveToFirst()) cursor.getInt(0) else 0
    }

  fun hasDeliveredPeer(messageId: String, receiverNodeId: String): Boolean =
    database.readableDatabase.rawQuery(
      """
      SELECT 1 FROM delivered_peers
      WHERE message_id = ? AND receiver_node_id = ? AND result = 'new'
      LIMIT 1
      """.trimIndent(),
      arrayOf(messageId, receiverNodeId)
    ).use { cursor -> cursor.moveToFirst() }

  fun markFailedAttempt(messageId: String, peerAddress: String, now: Long) {
    val current = database.readableDatabase.rawQuery(
      """
      SELECT attempt_count FROM failed_peers WHERE message_id = ? AND peer_address = ?
      """.trimIndent(),
      arrayOf(messageId, peerAddress)
    ).use { cursor ->
      if (cursor.moveToFirst()) cursor.getInt(0) else 0
    }
    database.writableDatabase.insertWithOnConflict(
      "failed_peers",
      null,
      ContentValues().apply {
        put("message_id", messageId)
        put("peer_address", peerAddress)
        put("attempt_count", current + 1)
        put("last_attempt_at", now)
        put("cooldown_until", now + FAILED_RETRY_COOLDOWN_SECONDS)
      },
      android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
    )
  }

  fun isInRetryCooldown(messageId: String, peerAddress: String, now: Long): Boolean =
    database.readableDatabase.rawQuery(
      """
      SELECT attempt_count, cooldown_until
      FROM failed_peers
      WHERE message_id = ? AND peer_address = ?
      LIMIT 1
      """.trimIndent(),
      arrayOf(messageId, peerAddress)
    ).use { cursor ->
      if (!cursor.moveToFirst()) {
        return false
      }
      val attempts = cursor.getInt(0)
      val cooldownUntil = cursor.getLong(1)
      attempts >= MAX_ATTEMPTS_PER_PEER_MESSAGE || cooldownUntil > now
    }

  fun retryCooldownMessageIds(messageIds: Collection<String>, peerAddress: String, now: Long): Set<String> {
    if (messageIds.isEmpty()) {
      return emptySet()
    }
    val placeholders = messageIds.joinToString(",") { "?" }
    val args = mutableListOf(peerAddress)
    args += messageIds
    return database.readableDatabase.rawQuery(
      """
      SELECT message_id
      FROM failed_peers
      WHERE peer_address = ?
        AND message_id IN ($placeholders)
        AND (attempt_count >= ? OR cooldown_until > ?)
      """.trimIndent(),
      (args + MAX_ATTEMPTS_PER_PEER_MESSAGE.toString() + now.toString()).toTypedArray()
    ).use { cursor ->
      buildSet {
        while (cursor.moveToNext()) {
          add(cursor.getString(0))
        }
      }
    }
  }

  fun upsertPendingAck(peerAddress: String, messageId: String, now: Long) {
    database.writableDatabase.insertWithOnConflict(
      "pending_acks",
      null,
      ContentValues().apply {
        put("peer_address", peerAddress)
        put("message_id", messageId)
        put("created_at", now)
      },
      android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
    )
  }

  fun getPendingAck(peerAddress: String): String? =
    database.readableDatabase.rawQuery(
      "SELECT message_id FROM pending_acks WHERE peer_address = ? LIMIT 1",
      arrayOf(peerAddress)
    ).use { cursor ->
      if (cursor.moveToFirst()) cursor.getString(0) else null
    }

  fun clearPendingAck(peerAddress: String) {
    database.writableDatabase.delete("pending_acks", "peer_address = ?", arrayOf(peerAddress))
  }

  fun getPeerInventoryCursor(peerAddress: String): Int =
    database.readableDatabase.rawQuery(
      "SELECT inventory_cursor FROM peer_sync_state WHERE peer_address = ? LIMIT 1",
      arrayOf(peerAddress)
    ).use { cursor ->
      if (cursor.moveToFirst()) cursor.getInt(0) else INV_PAGE_CURSOR_START
    }

  fun upsertPeerInventoryCursor(peerAddress: String, inventoryCursor: Int, now: Long) {
    database.writableDatabase.insertWithOnConflict(
      "peer_sync_state",
      null,
      ContentValues().apply {
        put("peer_address", peerAddress)
        put("inventory_cursor", inventoryCursor)
        put("updated_at", now)
      },
      android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
    )
  }

  fun clearExpired(now: Long) {
    val expiredIds = database.readableDatabase.rawQuery(
      "SELECT message_id FROM relay_messages WHERE local_expire_at <= ?",
      arrayOf(now.toString())
    ).use { cursor ->
      buildList {
        while (cursor.moveToNext()) {
          add(cursor.getString(0))
        }
      }
    }

    for (messageId in expiredIds) {
      database.writableDatabase.delete("relay_messages", "message_id = ?", arrayOf(messageId))
      database.writableDatabase.delete("delivered_peers", "message_id = ?", arrayOf(messageId))
      database.writableDatabase.delete("failed_peers", "message_id = ?", arrayOf(messageId))
      database.writableDatabase.delete("pending_acks", "message_id = ?", arrayOf(messageId))
      database.writableDatabase.delete("seen_messages", "message_id = ?", arrayOf(messageId))
    }
  }

  fun clearAll() {
    listOf("seen_messages", "relay_messages", "delivered_peers", "failed_peers", "pending_acks", "peer_sync_state")
      .forEach { table -> database.writableDatabase.delete(table, null, null) }
  }
}
