package com.offlinemesh.reactnative

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class MeshDatabase(context: Context) : SQLiteOpenHelper(context, "offline_mesh.db", null, 2) {
  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE seen_messages (
        message_id TEXT PRIMARY KEY,
        message_type INTEGER NOT NULL,
        created_at INTEGER NOT NULL,
        first_seen_at INTEGER NOT NULL,
        local_expire_at INTEGER NOT NULL,
        payload_available INTEGER NOT NULL,
        terminal_fanout_closed INTEGER NOT NULL,
        backoff_until INTEGER
      )
      """.trimIndent()
    )
    db.execSQL(
      """
      CREATE TABLE relay_messages (
        message_id TEXT PRIMARY KEY,
        message_type INTEGER NOT NULL,
        flags INTEGER NOT NULL,
        created_at INTEGER NOT NULL,
        first_seen_at INTEGER NOT NULL,
        local_expire_at INTEGER NOT NULL,
        hop_count INTEGER NOT NULL,
        origin_node_id BLOB NOT NULL,
        payload BLOB,
        is_origin INTEGER NOT NULL,
        terminal_fanout_closed INTEGER NOT NULL,
        backoff_until INTEGER
      )
      """.trimIndent()
    )
    db.execSQL(
      """
      CREATE TABLE delivered_peers (
        message_id TEXT NOT NULL,
        receiver_node_id TEXT NOT NULL,
        window_id INTEGER NOT NULL,
        result TEXT NOT NULL,
        created_at INTEGER NOT NULL,
        UNIQUE(message_id, receiver_node_id, result)
      )
      """.trimIndent()
    )
    db.execSQL(
      """
      CREATE TABLE failed_peers (
        message_id TEXT NOT NULL,
        peer_address TEXT NOT NULL,
        attempt_count INTEGER NOT NULL,
        last_attempt_at INTEGER NOT NULL,
        cooldown_until INTEGER NOT NULL,
        UNIQUE(message_id, peer_address)
      )
      """.trimIndent()
    )
    db.execSQL(
      """
      CREATE TABLE pending_acks (
        peer_address TEXT PRIMARY KEY,
        message_id TEXT NOT NULL,
        created_at INTEGER NOT NULL
      )
      """.trimIndent()
    )
    db.execSQL(
      """
      CREATE TABLE peer_sync_state (
        peer_address TEXT PRIMARY KEY,
        inventory_cursor INTEGER NOT NULL,
        updated_at INTEGER NOT NULL
      )
      """.trimIndent()
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    if (oldVersion < 2) {
      db.execSQL(
        """
        CREATE TABLE IF NOT EXISTS peer_sync_state (
          peer_address TEXT PRIMARY KEY,
          inventory_cursor INTEGER NOT NULL,
          updated_at INTEGER NOT NULL
        )
        """.trimIndent()
      )
    }
  }
}
