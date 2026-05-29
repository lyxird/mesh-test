import Foundation
import SQLite3

private let sqliteTransient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

final class MeshStore {
  private let queue = DispatchQueue(label: "offline.mesh.store")
  private var db: OpaquePointer?

  init() {
    let baseURL = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
    try? FileManager.default.createDirectory(at: baseURL, withIntermediateDirectories: true, attributes: nil)
    let dbURL = baseURL.appendingPathComponent("offline_mesh.sqlite")

    if sqlite3_open(dbURL.path, &db) != SQLITE_OK {
      assertionFailure("Unable to open offline mesh SQLite database")
    }
    setupSchema()
  }

  deinit {
    sqlite3_close(db)
  }

  func hasSeen(_ messageId: String) -> Bool {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare("SELECT 1 FROM seen_messages WHERE message_id = ? LIMIT 1", &statement) else {
        return false
      }
      bindText(statement, 1, messageId)
      return sqlite3_step(statement) == SQLITE_ROW
    }
  }

  func seenMessageIds(_ messageIds: [String]) -> Set<String> {
    guard !messageIds.isEmpty else { return Set<String>() }
    return queue.sync {
      let placeholders = Array(repeating: "?", count: messageIds.count).joined(separator: ",")
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare("SELECT message_id FROM seen_messages WHERE message_id IN (\(placeholders))", &statement) else {
        return Set<String>()
      }
      for (index, messageId) in messageIds.enumerated() {
        bindText(statement, Int32(index + 1), messageId)
      }
      var ids = Set<String>()
      while sqlite3_step(statement) == SQLITE_ROW {
        ids.insert(columnText(statement, 0))
      }
      return ids
    }
  }

  func markSeen(_ record: MeshSeenRecord) {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare(
        """
        INSERT OR REPLACE INTO seen_messages (
          message_id, message_type, created_at, first_seen_at, local_expire_at,
          payload_available, terminal_fanout_closed, backoff_until
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        """,
        &statement
      ) else {
        return
      }
      bindText(statement, 1, record.messageId)
      bindInt(statement, 2, record.messageType)
      bindInt(statement, 3, record.createdAt)
      bindInt(statement, 4, record.firstSeenAt)
      bindInt(statement, 5, record.localExpireAt)
      bindBool(statement, 6, record.payloadAvailable)
      bindBool(statement, 7, record.terminalFanoutClosed)
      bindOptionalInt(statement, 8, record.backoffUntil)
      sqlite3_step(statement)
    }
  }

  func upsertRelay(_ record: MeshRelayRecord) {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare(
        """
        INSERT OR REPLACE INTO relay_messages (
          message_id, message_type, flags, created_at, first_seen_at, local_expire_at,
          hop_count, origin_node_id, payload, is_origin, terminal_fanout_closed, backoff_until
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        &statement
      ) else {
        return
      }
      bindText(statement, 1, record.messageId)
      bindInt(statement, 2, record.messageType)
      bindInt(statement, 3, record.flags)
      bindInt(statement, 4, record.createdAt)
      bindInt(statement, 5, record.firstSeenAt)
      bindInt(statement, 6, record.localExpireAt)
      bindInt(statement, 7, record.hopCount)
      bindBlob(statement, 8, ByteUtils.hexToData(record.originNodeIdHex))
      bindOptionalBlob(statement, 9, record.payloadBase64.flatMap(Data.init(base64Encoded:)))
      bindBool(statement, 10, record.isOrigin)
      bindBool(statement, 11, record.terminalFanoutClosed)
      bindOptionalInt(statement, 12, record.backoffUntil)
      sqlite3_step(statement)
    }
  }

  func relayRecord(_ messageId: String) -> MeshRelayRecord? {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare(
        """
        SELECT message_id, message_type, flags, created_at, first_seen_at, local_expire_at,
               hop_count, origin_node_id, payload, is_origin, terminal_fanout_closed, backoff_until
        FROM relay_messages
        WHERE message_id = ?
        LIMIT 1
        """,
        &statement
      ) else {
        return nil
      }
      bindText(statement, 1, messageId)
      guard sqlite3_step(statement) == SQLITE_ROW else {
        return nil
      }
      let payload = columnOptionalData(statement, 8)?.base64EncodedString()
      return MeshRelayRecord(
        messageId: columnText(statement, 0),
        messageType: columnInt(statement, 1),
        flags: columnInt(statement, 2),
        createdAt: columnInt(statement, 3),
        firstSeenAt: columnInt(statement, 4),
        localExpireAt: columnInt(statement, 5),
        hopCount: columnInt(statement, 6),
        originNodeIdHex: ByteUtils.dataToHex(columnData(statement, 7)),
        payloadBase64: payload,
        isOrigin: columnBool(statement, 9),
        terminalFanoutClosed: columnBool(statement, 10),
        backoffUntil: columnOptionalInt(statement, 11)
      )
    }
  }

  func activeRelayCandidates(now: Int) -> [RelayCandidateModel] {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare(
        """
        SELECT message_id, message_type, created_at, payload, terminal_fanout_closed, backoff_until, local_expire_at
        FROM relay_messages
        WHERE local_expire_at > ?
        """,
        &statement
      ) else {
        return []
      }
      bindInt(statement, 1, now)
      var candidates: [RelayCandidateModel] = []
      while sqlite3_step(statement) == SQLITE_ROW {
        candidates.append(
          RelayCandidateModel(
            messageId: columnText(statement, 0),
            messageType: columnInt(statement, 1),
            createdAt: columnInt(statement, 2),
            payloadAvailable: sqlite3_column_type(statement, 3) != SQLITE_NULL,
            terminalFanoutClosed: columnBool(statement, 4),
            backoffUntil: columnOptionalInt(statement, 5),
            localExpireAt: columnInt(statement, 6)
          )
        )
      }
      return candidates
    }
  }

  func activeRelayPayloads(now: Int) -> [MeshRelayRecord] {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare(
        """
        SELECT message_id, message_type, flags, created_at, first_seen_at, local_expire_at,
               hop_count, origin_node_id, payload, is_origin, terminal_fanout_closed, backoff_until
        FROM relay_messages
        WHERE local_expire_at > ? AND payload IS NOT NULL
        ORDER BY created_at DESC
        LIMIT 100
        """,
        &statement
      ) else {
        return []
      }
      bindInt(statement, 1, now)
      var records: [MeshRelayRecord] = []
      while sqlite3_step(statement) == SQLITE_ROW {
        records.append(
          MeshRelayRecord(
            messageId: columnText(statement, 0),
            messageType: columnInt(statement, 1),
            flags: columnInt(statement, 2),
            createdAt: columnInt(statement, 3),
            firstSeenAt: columnInt(statement, 4),
            localExpireAt: columnInt(statement, 5),
            hopCount: columnInt(statement, 6),
            originNodeIdHex: ByteUtils.dataToHex(columnData(statement, 7)),
            payloadBase64: columnOptionalData(statement, 8)?.base64EncodedString(),
            isOrigin: columnBool(statement, 9),
            terminalFanoutClosed: columnBool(statement, 10),
            backoffUntil: columnOptionalInt(statement, 11)
          )
        )
      }
      return records
    }
  }

  func updateRelayState(messageId: String, terminalFanoutClosed: Bool, backoffUntil: Int?, payloadBase64: String?) {
    queue.sync {
      runUpdate(
        """
        UPDATE relay_messages
        SET terminal_fanout_closed = ?, backoff_until = ?, payload = ?
        WHERE message_id = ?
        """,
        bindings: { statement in
          bindBool(statement, 1, terminalFanoutClosed)
          bindOptionalInt(statement, 2, backoffUntil)
          bindOptionalBlob(statement, 3, payloadBase64.flatMap(Data.init(base64Encoded:)))
          bindText(statement, 4, messageId)
        }
      )
      runUpdate(
        """
        UPDATE seen_messages
        SET payload_available = ?, terminal_fanout_closed = ?, backoff_until = ?
        WHERE message_id = ?
        """,
        bindings: { statement in
          bindBool(statement, 1, payloadBase64 != nil)
          bindBool(statement, 2, terminalFanoutClosed)
          bindOptionalInt(statement, 3, backoffUntil)
          bindText(statement, 4, messageId)
        }
      )
    }
  }

  func deliveredPeers(for messageId: String, windowId: Int) -> Set<String> {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare(
        """
        SELECT receiver_node_id
        FROM delivered_peers
        WHERE message_id = ? AND window_id = ? AND result = 'new'
        """,
        &statement
      ) else {
        return Set<String>()
      }
      bindText(statement, 1, messageId)
      bindInt(statement, 2, windowId)
      var peers = Set<String>()
      while sqlite3_step(statement) == SQLITE_ROW {
        peers.insert(columnText(statement, 0))
      }
      return peers
    }
  }

  func hasDeliveredPeer(messageId: String, receiverNodeId: String) -> Bool {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare(
        """
        SELECT 1 FROM delivered_peers
        WHERE message_id = ? AND receiver_node_id = ? AND result = 'new'
        LIMIT 1
        """,
        &statement
      ) else {
        return false
      }
      bindText(statement, 1, messageId)
      bindText(statement, 2, receiverNodeId)
      return sqlite3_step(statement) == SQLITE_ROW
    }
  }

  func insertDeliveredPeer(_ record: DeliveredPeerRecord) {
    queue.sync {
      runUpdate(
        """
        INSERT OR IGNORE INTO delivered_peers (
          message_id, receiver_node_id, window_id, result, created_at
        ) VALUES (?, ?, ?, ?, ?)
        """,
        bindings: { statement in
          bindText(statement, 1, record.messageId)
          bindText(statement, 2, record.receiverNodeId)
          bindInt(statement, 3, record.windowId)
          bindText(statement, 4, record.result)
          bindInt(statement, 5, record.createdAt)
        }
      )
    }
  }

  func failedPeer(messageId: String, peerAddress: String) -> FailedPeerRecord? {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare(
        """
        SELECT message_id, peer_address, attempt_count, last_attempt_at, cooldown_until
        FROM failed_peers
        WHERE message_id = ? AND peer_address = ?
        LIMIT 1
        """,
        &statement
      ) else {
        return nil
      }
      bindText(statement, 1, messageId)
      bindText(statement, 2, peerAddress)
      guard sqlite3_step(statement) == SQLITE_ROW else {
        return nil
      }
      return FailedPeerRecord(
        messageId: columnText(statement, 0),
        peerAddress: columnText(statement, 1),
        attemptCount: columnInt(statement, 2),
        lastAttemptAt: columnInt(statement, 3),
        cooldownUntil: columnInt(statement, 4)
      )
    }
  }

  func retryCooldownMessageIds(messageIds: [String], peerAddress: String, now: Int) -> Set<String> {
    guard !messageIds.isEmpty else { return Set<String>() }
    return queue.sync {
      let placeholders = Array(repeating: "?", count: messageIds.count).joined(separator: ",")
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare(
        """
        SELECT message_id
        FROM failed_peers
        WHERE peer_address = ?
          AND message_id IN (\(placeholders))
          AND (attempt_count >= ? OR cooldown_until > ?)
        """,
        &statement
      ) else {
        return Set<String>()
      }
      bindText(statement, 1, peerAddress)
      for (index, messageId) in messageIds.enumerated() {
        bindText(statement, Int32(index + 2), messageId)
      }
      bindInt(statement, Int32(messageIds.count + 2), MeshMessagePolicy.maxAttemptsPerPeerMessage)
      bindInt(statement, Int32(messageIds.count + 3), now)
      var ids = Set<String>()
      while sqlite3_step(statement) == SQLITE_ROW {
        ids.insert(columnText(statement, 0))
      }
      return ids
    }
  }

  func upsertFailedPeer(_ record: FailedPeerRecord) {
    queue.sync {
      runUpdate(
        """
        INSERT OR REPLACE INTO failed_peers (
          message_id, peer_address, attempt_count, last_attempt_at, cooldown_until
        ) VALUES (?, ?, ?, ?, ?)
        """,
        bindings: { statement in
          bindText(statement, 1, record.messageId)
          bindText(statement, 2, record.peerAddress)
          bindInt(statement, 3, record.attemptCount)
          bindInt(statement, 4, record.lastAttemptAt)
          bindInt(statement, 5, record.cooldownUntil)
        }
      )
    }
  }

  func pendingAck(peerAddress: String) -> PendingAckRecord? {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare(
        """
        SELECT peer_address, message_id, created_at
        FROM pending_acks
        WHERE peer_address = ?
        LIMIT 1
        """,
        &statement
      ) else {
        return nil
      }
      bindText(statement, 1, peerAddress)
      guard sqlite3_step(statement) == SQLITE_ROW else {
        return nil
      }
      return PendingAckRecord(
        peerAddress: columnText(statement, 0),
        messageId: columnText(statement, 1),
        createdAt: columnInt(statement, 2)
      )
    }
  }

  func upsertPendingAck(_ record: PendingAckRecord) {
    queue.sync {
      runUpdate(
        """
        INSERT OR REPLACE INTO pending_acks (
          peer_address, message_id, created_at
        ) VALUES (?, ?, ?)
        """,
        bindings: { statement in
          bindText(statement, 1, record.peerAddress)
          bindText(statement, 2, record.messageId)
          bindInt(statement, 3, record.createdAt)
        }
      )
    }
  }

  func clearPendingAck(peerAddress: String) {
    queue.sync {
      runUpdate("DELETE FROM pending_acks WHERE peer_address = ?") { statement in
        bindText(statement, 1, peerAddress)
      }
    }
  }

  func peerInventoryCursor(peerAddress: String) -> Int {
    queue.sync {
      var statement: OpaquePointer?
      defer { sqlite3_finalize(statement) }
      guard prepare("SELECT inventory_cursor FROM peer_sync_state WHERE peer_address = ? LIMIT 1", &statement) else {
        return MeshMessagePolicy.invPageCursorStart
      }
      bindText(statement, 1, peerAddress)
      guard sqlite3_step(statement) == SQLITE_ROW else {
        return MeshMessagePolicy.invPageCursorStart
      }
      return columnInt(statement, 0)
    }
  }

  func upsertPeerInventoryCursor(_ record: PeerSyncStateRecord) {
    queue.sync {
      runUpdate(
        """
        INSERT OR REPLACE INTO peer_sync_state (
          peer_address, inventory_cursor, updated_at
        ) VALUES (?, ?, ?)
        """,
        bindings: { statement in
          bindText(statement, 1, record.peerAddress)
          bindInt(statement, 2, record.inventoryCursor)
          bindInt(statement, 3, record.updatedAt)
        }
      )
    }
  }

  func clearExpired(now: Int) {
    queue.sync {
      let expiredIds = collectMessageIds(
        "SELECT message_id FROM relay_messages WHERE local_expire_at <= ?",
        binding: { statement in bindInt(statement, 1, now) }
      )
      for messageId in expiredIds {
        deleteRows(from: "relay_messages", messageId: messageId)
        deleteRows(from: "delivered_peers", messageId: messageId)
        deleteRows(from: "failed_peers", messageId: messageId)
        deleteRows(from: "pending_acks", messageId: messageId)
        deleteRows(from: "seen_messages", messageId: messageId)
      }
    }
  }

  func clearAll() {
    queue.sync {
      ["seen_messages", "relay_messages", "delivered_peers", "failed_peers", "pending_acks", "peer_sync_state"].forEach { table in
        execute("DELETE FROM \(table)")
      }
    }
  }

  private func setupSchema() {
    queue.sync {
      execute("PRAGMA journal_mode = WAL")
      execute(
        """
        CREATE TABLE IF NOT EXISTS seen_messages (
          message_id TEXT PRIMARY KEY,
          message_type INTEGER NOT NULL,
          created_at INTEGER NOT NULL,
          first_seen_at INTEGER NOT NULL,
          local_expire_at INTEGER NOT NULL,
          payload_available INTEGER NOT NULL,
          terminal_fanout_closed INTEGER NOT NULL,
          backoff_until INTEGER
        )
        """
      )
      execute(
        """
        CREATE TABLE IF NOT EXISTS relay_messages (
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
        """
      )
      execute(
        """
        CREATE TABLE IF NOT EXISTS delivered_peers (
          message_id TEXT NOT NULL,
          receiver_node_id TEXT NOT NULL,
          window_id INTEGER NOT NULL,
          result TEXT NOT NULL,
          created_at INTEGER NOT NULL,
          UNIQUE(message_id, receiver_node_id, result)
        )
        """
      )
      execute(
        """
        CREATE TABLE IF NOT EXISTS failed_peers (
          message_id TEXT NOT NULL,
          peer_address TEXT NOT NULL,
          attempt_count INTEGER NOT NULL,
          last_attempt_at INTEGER NOT NULL,
          cooldown_until INTEGER NOT NULL,
          UNIQUE(message_id, peer_address)
        )
        """
      )
      execute(
        """
        CREATE TABLE IF NOT EXISTS pending_acks (
          peer_address TEXT PRIMARY KEY,
          message_id TEXT NOT NULL,
          created_at INTEGER NOT NULL
        )
        """
      )
      execute(
        """
        CREATE TABLE IF NOT EXISTS peer_sync_state (
          peer_address TEXT PRIMARY KEY,
          inventory_cursor INTEGER NOT NULL,
          updated_at INTEGER NOT NULL
        )
        """
      )
    }
  }

  private func collectMessageIds(_ sql: String, binding: (OpaquePointer?) -> Void) -> [String] {
    var statement: OpaquePointer?
    defer { sqlite3_finalize(statement) }
    guard prepare(sql, &statement) else {
      return []
    }
    binding(statement)
    var ids: [String] = []
    while sqlite3_step(statement) == SQLITE_ROW {
      ids.append(columnText(statement, 0))
    }
    return ids
  }

  private func deleteRows(from table: String, messageId: String) {
    runUpdate("DELETE FROM \(table) WHERE message_id = ?") { statement in
      bindText(statement, 1, messageId)
    }
  }

  private func runUpdate(_ sql: String, bindings: (OpaquePointer?) -> Void) {
    var statement: OpaquePointer?
    defer { sqlite3_finalize(statement) }
    guard prepare(sql, &statement) else {
      return
    }
    bindings(statement)
    sqlite3_step(statement)
  }

  private func execute(_ sql: String) {
    sqlite3_exec(db, sql, nil, nil, nil)
  }

  private func prepare(_ sql: String, _ statement: inout OpaquePointer?) -> Bool {
    sqlite3_prepare_v2(db, sql, -1, &statement, nil) == SQLITE_OK
  }

  private func bindText(_ statement: OpaquePointer?, _ index: Int32, _ value: String) {
    sqlite3_bind_text(statement, index, value, -1, sqliteTransient)
  }

  private func bindInt(_ statement: OpaquePointer?, _ index: Int32, _ value: Int) {
    sqlite3_bind_int64(statement, index, sqlite3_int64(value))
  }

  private func bindOptionalInt(_ statement: OpaquePointer?, _ index: Int32, _ value: Int?) {
    if let value = value {
      bindInt(statement, index, value)
    } else {
      sqlite3_bind_null(statement, index)
    }
  }

  private func bindBool(_ statement: OpaquePointer?, _ index: Int32, _ value: Bool) {
    sqlite3_bind_int(statement, index, value ? 1 : 0)
  }

  private func bindBlob(_ statement: OpaquePointer?, _ index: Int32, _ data: Data) {
    data.withUnsafeBytes { rawBuffer in
      sqlite3_bind_blob(statement, index, rawBuffer.baseAddress, Int32(data.count), sqliteTransient)
    }
  }

  private func bindOptionalBlob(_ statement: OpaquePointer?, _ index: Int32, _ data: Data?) {
    guard let data = data else {
      sqlite3_bind_null(statement, index)
      return
    }
    bindBlob(statement, index, data)
  }

  private func columnText(_ statement: OpaquePointer?, _ index: Int32) -> String {
    guard let text = sqlite3_column_text(statement, index) else {
      return ""
    }
    return String(cString: text)
  }

  private func columnInt(_ statement: OpaquePointer?, _ index: Int32) -> Int {
    Int(sqlite3_column_int64(statement, index))
  }

  private func columnOptionalInt(_ statement: OpaquePointer?, _ index: Int32) -> Int? {
    sqlite3_column_type(statement, index) == SQLITE_NULL ? nil : columnInt(statement, index)
  }

  private func columnBool(_ statement: OpaquePointer?, _ index: Int32) -> Bool {
    sqlite3_column_int(statement, index) == 1
  }

  private func columnData(_ statement: OpaquePointer?, _ index: Int32) -> Data {
    columnOptionalData(statement, index) ?? Data()
  }

  private func columnOptionalData(_ statement: OpaquePointer?, _ index: Int32) -> Data? {
    guard sqlite3_column_type(statement, index) != SQLITE_NULL else {
      return nil
    }
    guard let bytes = sqlite3_column_blob(statement, index) else {
      return Data()
    }
    return Data(bytes: bytes, count: Int(sqlite3_column_bytes(statement, index)))
  }
}
