package com.offlinemesh.reactnative

import android.content.Context
import java.util.UUID

class NodeIdentityStore(context: Context) {
  private val preferences = context.getSharedPreferences("offline_mesh_identity", Context.MODE_PRIVATE)

  fun getOrCreateNodeId(): String {
    val existing = preferences.getString("node_id", null)
    if (existing != null) {
      return existing
    }
    val created = UUID.randomUUID().toString()
    preferences.edit().putString("node_id", created).apply()
    return created
  }

  fun getOriginNodeIdBytes(): ByteArray = ByteUtils.sha256Truncate8(getOrCreateNodeId().toByteArray())
}
