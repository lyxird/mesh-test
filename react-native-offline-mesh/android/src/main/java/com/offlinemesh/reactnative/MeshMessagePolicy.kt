package com.offlinemesh.reactnative

data class MeshPolicy(
  val ttlSeconds: Long,
  val maxHop: Int,
  val fanoutLimit: Int,
  val maxPayloadBytes: Int,
  val allowGatewayUpload: Boolean,
  val fanoutMode: String,
  val fanoutBackoffSeconds: Long?,
  val deletePayloadOnFanoutClose: Boolean,
  val clockDriftToleranceSeconds: Long = CLOCK_DRIFT_TOLERANCE_SECONDS
)

const val CLOCK_DRIFT_TOLERANCE_SECONDS: Long = 10 * 60
const val FAILED_RETRY_COOLDOWN_SECONDS: Long = 60
const val MAX_ATTEMPTS_PER_PEER_MESSAGE: Int = 3
const val MAX_INV_MESSAGE_IDS: Int = 8
const val MAX_INV_PAGE_MESSAGE_IDS: Int = 16
const val MAX_REQ_BATCH_MESSAGE_IDS: Int = 6
const val MAX_MESSAGES_PER_SYNC_ROUND: Int = 6
const val PEER_SYNC_BYTE_BUDGET: Int = 4096
const val INV_PAGE_CURSOR_START: Int = 0
const val MAX_ACTIVE_CLIENT_CONNECTIONS: Int = 1
const val CONNECT_TIMEOUT_MS: Long = 10_000
const val MTU_TIMEOUT_MS: Long = 5_000
const val DISCOVER_TIMEOUT_MS: Long = 10_000
const val READ_TIMEOUT_MS: Long = 5_000
const val WRITE_TIMEOUT_MS: Long = 5_000
const val PEER_SYNC_TIMEOUT_MS: Long = 30_000

object MeshMessagePolicy {
  private val policies = mapOf(
    1 to MeshPolicy(
      ttlSeconds = 15 * 60,
      maxHop = 5,
      fanoutLimit = 3,
      maxPayloadBytes = 180,
      allowGatewayUpload = false,
      fanoutMode = "terminal_close",
      fanoutBackoffSeconds = null,
      deletePayloadOnFanoutClose = true
    ),
    2 to MeshPolicy(
      ttlSeconds = 60 * 60,
      maxHop = 64,
      fanoutLimit = 3,
      maxPayloadBytes = 180,
      allowGatewayUpload = true,
      fanoutMode = "backoff_reopen",
      fanoutBackoffSeconds = 120,
      deletePayloadOnFanoutClose = false
    ),
    3 to MeshPolicy(
      ttlSeconds = 30 * 60,
      maxHop = 16,
      fanoutLimit = 3,
      maxPayloadBytes = 80,
      allowGatewayUpload = true,
      fanoutMode = "terminal_close",
      fanoutBackoffSeconds = null,
      deletePayloadOnFanoutClose = true
    )
  )

  fun get(messageType: Int): MeshPolicy =
    policies[messageType] ?: throw IllegalArgumentException("Unsupported message type: $messageType")

  fun computeLocalExpireAt(createdAt: Long, firstSeenAt: Long, now: Long, messageType: Int): Long {
    val policy = get(messageType)
    require(createdAt <= now + policy.clockDriftToleranceSeconds) {
      "created_at exceeds clock drift tolerance"
    }
    val senderExpiry = createdAt + policy.ttlSeconds + policy.clockDriftToleranceSeconds
    require(senderExpiry >= now) { "message expired" }
    val localExpiry = firstSeenAt + policy.ttlSeconds
    return minOf(senderExpiry, localExpiry)
  }
}
