# Mesh Sync Model

This document defines the general sync behavior for `@offline-mesh/react-native`.
It avoids version labels in app/product language. The library exposes one
consistent state-based mesh sync model.

## Core Idea

Mesh sync is inventory-first, but discovery is presence-first.

A running node advertises only the service UUID, even if its relay inventory is
empty. This lets unpaired nearby mesh devices discover each other without
putting payloads, message ids, inventory, node ids, device names, or TX power in
the advertisement.

A peer never sends message payloads immediately after discovery. It first shares
a compact binary inventory page. The receiver compares the listed message ids
with local persistent seen metadata, chooses missing messages, requests them,
then receives payloads one by one. If the inventory page is empty, the peer can
still be counted as nearby and the sync closes without DATA transfer.

Payload delivery remains message-scoped:

```text
inventory page -> batch request -> DATA -> ACK -> DATA -> ACK
```

Batching is only for request selection. `DATA` and `ACK` stay per-message so
dedupe, render-once, retry, and fanout accounting remain safe.

## Sync States

Recommended internal state names:

- `idle`
- `discovered`
- `connecting`
- `connected`
- `mtu_requested`
- `services_discovered`
- `reading_inventory_page`
- `selecting_missing_messages`
- `writing_request_batch`
- `reading_data`
- `writing_ack`
- `saving_resume_cursor`
- `closing`
- `closed`
- `failed`

Apps may show simplified status, but should not expose internal states as
delivery guarantees.

## Binary Inventory Page

Inventory pages use compact binary metadata, not zip/gzip and not JSON.

Each inventory item contains only:

```text
message_type: uint8
created_at: uint32
message_id: 16 bytes
```

This keeps inventory small while still allowing the receiver to decide:

- whether the message is already seen
- whether it is priority/status/normal
- whether it is new enough to request
- whether retry cooldown should skip it
- whether the current sync budget can include it

Do not use opaque compression such as zip/gzip for inventory pages. Opaque
compression makes partial reads, debug inspection, per-item filtering, and
state-based request ordering harder. The intended optimization is compact binary
layout, not archive compression.

## Inventory Page Frame

Binary layout:

```text
magic: 4 bytes = AAG1
version: uint8 = 1
frame_type: uint8 = 5
cursor: uint16
next_cursor: uint16
has_more: uint8
count: uint8
items: count * (
  message_type: uint8
  created_at: uint32
  message_id: 16 bytes
)
```

Limits:

- `MAX_INV_PAGE_MESSAGE_IDS = 16`
- max frame size: `12 + 16 * 21 = 348 bytes`

The page must include only active relayable messages:

- not expired
- not terminal fanout closed
- not backoff-suppressed priority messages
- payload available
- not payload-deleted

## Request Batch Frame

Binary layout:

```text
magic: 4 bytes = AAG1
version: uint8 = 1
frame_type: uint8 = 6
count: uint8
message_ids: count * 16 bytes
```

Limits:

- `MAX_REQ_BATCH_MESSAGE_IDS = 6`

The batch lists which missing message ids the receiver wants during this sync
round. Payload transfer still happens one requested message at a time.

## Request Ordering

Missing messages are selected in this order:

1. `priority_message`
2. `status_message`
3. `normal_message`

Inside each type, newer `created_at` values are preferred.

Priority messages should not permanently starve other types. The inventory page
source must still use fair inventory selection, and sync budgets reset on later
peer encounters.

## Sync Budgets

Each peer sync round is bounded:

- `MAX_MESSAGES_PER_SYNC_ROUND = 6`
- `PEER_SYNC_BYTE_BUDGET = 4096`
- `MAX_ACTIVE_CLIENT_CONNECTIONS = 1`

The client stops requesting more messages when:

- the request batch reaches the max message count
- estimated transfer bytes would exceed the peer sync budget
- no more useful missing ids exist
- retry cooldown excludes remaining ids
- the peer disconnects
- the sync times out

Stopping early is normal behavior, not an error.

## Power Mode Interaction

Power mode changes discovery cadence, not protocol correctness.

- `lowPower`: scan windows are short and pauses are long; service UUID advertising remains active while the mesh is running
- `balanced`: default duty-cycled scan behavior; peers with active inventory get longer scan windows than idle peers
- `lowLatency`: continuous/aggressive scanning for short active-search sessions

The inventory/request/DATA/ACK model does not change between modes. A lower
power mode may delay encounters, but it must not skip dedupe, retry cooldown,
ACK validation, fanout accounting, or TTL cleanup.

During an active GATT/CoreBluetooth peer sync, scanning pauses and resumes after
the sync closes. This avoids duplicate connection attempts and reduces radio
contention.

## Resume Cursor

The library stores a per-peer cursor:

```text
peer_sync_state:
- peer_address TEXT PRIMARY KEY
- inventory_cursor INTEGER
- updated_at INTEGER
```

The cursor points to the next inventory page offset to try with that peer. If
the cursor is beyond the current active inventory size, the sender wraps to
`0`.

The cursor is a best-effort sync hint. It is not identity, trust, delivery
receipt, or routing proof.

## DATA And ACK Remain Per Message

`DATA` remains unchanged:

- one message payload per DATA frame
- policy values are not transmitted
- payload size limits still apply
- hop_count and created_at remain message state

`ACK` remains unchanged:

- one ACK per DATA frame
- only ACK `NEW` counts toward fanout
- duplicate, expired, rejected, failed, disconnected, and timed-out transfers do
  not count toward fanout

This prevents batch transfer from corrupting relay accounting.

## App-Level Rule

Apps must not assume that one peer encounter transfers every active message.

Correct product language:

- `Yakindaki mesh cihazla sync yapildi`
- `Bazi mesajlar sonraki karsilasmada devam edebilir`
- `Aktarim sinirli turla yapiliyor`

Avoid:

- `Tum mesajlar gitti`
- `Herkese teslim edildi`
- `Aliciya kesin ulasti`

Transport ACK is not an app-level delivery receipt.
