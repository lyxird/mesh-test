# App Protocol Guide

This guide explains how an app should use and present the mesh protocol exposed
by `@offline-mesh/react-native`.

The library is a transport and relay framework. The app is responsible for
payload meaning, UI copy, local profile semantics, and product-specific flows.

## Message Types

There are exactly three user message types:

- `1 normal_message`: regular offline message
- `2 priority_message`: high-priority message, can be used for emergency/SOS
- `3 status_message`: state or broadcast message

Do not create app assumptions that require extra core message types unless the
wire protocol is intentionally versioned later.

## Payload Byte Limits

Payload limits are strict and enforced by native code:

- `normal_message`: `180 bytes`
- `priority_message`: `180 bytes`
- `status_message`: `80 bytes`

These are byte limits, not character limits.

UTF-8 characters may use more than one byte. Turkish letters such as dotless i,
g-breve, s-cedilla, uppercase dotted I, o-umlaut, u-umlaut, and c-cedilla can
make a payload larger than its visible character count.

App code should measure payload size before sending:

```ts
function utf8ByteLength(value: string): number {
  return new TextEncoder().encode(value).length;
}
```

Recommended app validation:

```ts
const maxBytes = type === 3 ? 80 : 180;
const payload = JSON.stringify(data);

if (utf8ByteLength(payload) > maxBytes) {
  throw new Error(`Mesh payload exceeds ${maxBytes} bytes`);
}
```

For emergency or priority payloads, prefer short keys and compact text:

```json
{"v":1,"pid":"a13f9c2b","n":"Bilgehan","m":"Tibbi yardim"}
```

Avoid verbose JSON:

```json
{"version":1,"profileId":"a13f9c2b","displayName":"Bilgehan","message":"Tibbi yardim gerekli"}
```

The second form may exceed the payload budget too easily.

## Status Flags

Status message flags:

- `1 safe`
- `2 can_help`
- `3 need_medical_help`

Recommended Turkish labels:

- `1`: `Guvendeyim`
- `2`: `Yardim edebilirim`
- `3`: `Tibbi yardim gerekli`

Status payloads are limited to `80 bytes`. Keep status payloads shorter than
priority payloads.

## Hop Count

`hopCount` is protocol state. It is transmitted in DATA frames and incremented
by relay nodes.

Important rules:

- The app should not manually change hop count.
- The app should not decide relay eligibility from hop count.
- The app may show hop count in debug or diagnostics.
- The app should avoid showing hop count as a distance measure.

Do not display user-facing claims such as:

- `Bu mesaj 3 cihaz uzaktan geldi`
- `Mesafe: 3 hop`
- `Kesin olarak 3 kisi aktardi`

Safer debug copy:

- `Hop count: 3`
- `Relay depth: 3`
- `Debug: message arrived with hop_count=3`

Why: hop count says how many relay transitions the message claims inside the
protocol. It does not prove physical distance, exact number of people, or
verified route.

Core policy handles max hop:

- `normal_message`: max hop `5`
- `priority_message`: max hop `64`
- `status_message`: max hop `16`

When a received message is already at max hop, the node may render it if it is
new and valid, but it must not add it to its relay queue.

## TTL And Clock Drift

Message lifetime is controlled by policy, not by app payload.

TTL values:

- `normal_message`: `15 minutes`
- `priority_message`: `60 minutes`
- `status_message`: `30 minutes`

Clock drift tolerance:

- `10 minutes`

The app should not include TTL, max hop, fanout limit, retry policy, or backoff
policy inside payloads to control relay behavior. Those values are native
policy.

App UI should treat expiry as local relay state:

- expired messages are removed from relay storage
- expired messages should not be advertised
- expired messages may no longer be available for transfer

Do not tell the user that TTL means guaranteed disappearance from every device.
Offline nodes may have already received their own local copies.

## Seen Versus Delivered

`seen` and `delivered` are different.

`seen` means:

- this node has already received or created the message id
- the message must not render again on this node

`delivered` means:

- this node transferred DATA to another peer
- that peer returned ACK `NEW`

App UI should not equate local send with delivery.

Good UI copy:

- `Mesaj relay icin hazir`
- `Yakinda mesh cihazi bekleniyor`
- `Bir cihaza aktarildi`
- `Son aktarim basarili`

Avoid:

- `Herkese gonderildi`
- `Kisiye ulasti`
- `Okundu`
- `Teslim edildi`

unless the app has a stronger identity and receipt model.

## ACK Results

ACK result meanings:

- `NEW`: peer accepted a new message
- `DUPLICATE`: peer already had the message
- `EXPIRED`: peer rejected it as expired
- `REJECTED`: peer rejected it as invalid or unsupported

Only ACK `NEW` counts toward fanout.

These do not count toward fanout:

- `DUPLICATE`
- `EXPIRED`
- `REJECTED`
- failed transfer
- disconnected transfer
- timeout
- write failure
- read failure

Suggested UI interpretation:

- `NEW`: `Bir mesh cihaza aktarildi`
- `DUPLICATE`: hide from normal UI, optionally show in debug logs
- `EXPIRED`: `Mesaj suresi dolmus`
- `REJECTED`: `Mesaj reddedildi`

## Priority Message Backoff

Priority messages use a relay window, not a permanent close after the first
fanout limit.

Policy:

- fanout limit: `3` unique ACK `NEW` peers per relay window
- backoff: `120 seconds`
- payload remains available until TTL expiry

App implication:

- priority messages may reappear in inventory after local backoff
- UI should not say priority delivery is finished after one relay window
- UI may show `relay paused briefly` in debug mode if exposed later

Recommended user-facing copy:

- `Oncelikli mesaj aktarim icin bekliyor`
- `Oncelikli mesaj yakin cihazlara aktariliyor`

Avoid:

- `Acil mesaj tum agda`
- `Herkese ulasti`

## Peer Presence

Peer presence and delivery are different.

If peer presence API is added, a nearby peer means:

- a BLE device advertising the mesh service was seen
- it may or may not accept a message
- it may or may not be the intended person
- it may disconnect before sync completes

Recommended states:

- `discovered`
- `connecting`
- `connected`
- `identified`
- `syncing`
- `synced`
- `failed`
- `lost`

Good UI copy:

- `Yakinda 2 mesh cihazi var`
- `Bir mesh cihaza baglaniliyor`
- `Son sync basarili`
- `Yakinda mesh cihazi yok`

Avoid:

- `Bilgehan yakinda`
- `Mesaj Bilgehan'a gidiyor`
- `Alici bulundu`

unless app-level verified identity supports that claim.

## Partial Sync Rounds

A peer encounter may transfer only part of the active relay inventory.

The library uses compact binary inventory pages and bounded request batches.
This is intentional. It prevents one peer sync from monopolizing BLE time,
keeps priority ordering predictable, and lets later encounters continue from a
per-peer resume cursor.

Core limits:

- `MAX_INV_PAGE_MESSAGE_IDS = 16`
- `MAX_REQ_BATCH_MESSAGE_IDS = 6`
- `MAX_MESSAGES_PER_SYNC_ROUND = 6`
- `PEER_SYNC_BYTE_BUDGET = 4096`

Inventory pages are not zip/gzip blobs. Each item remains structured binary
metadata:

- `message_type`
- `created_at`
- `message_id`

This lets the receiver immediately check seen state, priority, retry cooldown,
and request budget without reading payloads.

App UI should treat partial sync as normal:

- `Yakindaki mesh cihazla sync yapildi`
- `Bazi mesajlar sonraki karsilasmada devam edebilir`
- `Aktarim sinirli turla yapiliyor`

Avoid:

- `Tum mesajlar gitti`
- `Herkese teslim edildi`
- `Aliciya kesin ulasti`

## Identity In Payloads

Identity belongs in app payloads, not in the core DATA frame.

Recommended compact identity payload:

```json
{"v":1,"pid":"a13f9c2b","n":"Bilgehan","m":"Tibbi yardim"}
```

Trust resolution should follow the identity guide:

- unverified
- seen before
- saved contact
- verified key

Until signatures are implemented, names are self-asserted.

## Recipient And Audience

Recipient information also belongs in the app payload, not in the core DATA
frame.

The mesh protocol is gossip-based. Every node may receive and relay messages
that are not meant for its local user. The app should decide whether to render a
message to the user after parsing the payload.

Recommended compact audience keys:

- `aud`: audience type
- `to`: target profile id for one-to-one messages
- `g`: target group id for group messages

Recommended values for `aud`:

- `b`: broadcast
- `d`: direct
- `g`: group

Broadcast priority example:

```json
{"v":1,"aud":"b","pid":"a13f9c2b","n":"Bilgehan","m":"Tibbi yardim"}
```

Direct message example:

```json
{"v":1,"aud":"d","to":"f91a2bc0","pid":"a13f9c2b","n":"Bilgehan","m":"Neredesin"}
```

Group message example:

```json
{"v":1,"aud":"g","g":"team7","pid":"a13f9c2b","n":"Bilgehan","m":"Toplanma"}
```

Rendering rule at app layer:

```ts
function shouldRenderForLocalUser(payload: any, localProfileId: string, groupIds: Set<string>) {
  if (payload.aud === 'b' || payload.aud == null) return true;
  if (payload.aud === 'd') return payload.to === localProfileId;
  if (payload.aud === 'g') return groupIds.has(payload.g);
  return false;
}
```

Relay rule:

- Do not stop relay just because the current user is not the recipient.
- The native library should still dedupe, store, and relay according to policy.
- The app should only suppress user-facing rendering for non-target direct or
  group messages.

Security note:

- Recipient fields are not private until encryption is added.
- Use profile ids, not phone numbers, names, emails, or hardware identifiers.
- Direct recipient payloads are routing hints, not guaranteed private delivery.

Delivery note:

- ACK `NEW` from a relay peer does not prove the target recipient received it.
- A future app-level receipt can be added inside payload conventions, but it
  must not be confused with transport ACK.

## Recommended App Send Flow

1. Build a compact app payload.
2. Check UTF-8 byte length.
3. Choose message type.
4. Choose a power mode appropriate for the current UX.
5. Call the library send function.
6. Render the local send result once.
7. Listen for status/log/peer updates.
8. Do not promise delivery unless ACK state supports the UI claim.

## Battery And Power Modes

The library exposes `setPowerMode(mode)` with:

- `lowPower`
- `balanced`
- `lowLatency`

Recommended app usage:

- Use `lowPower` when a user is waiting for help and battery life is more
  important than fast discovery. The node should keep advertising relayable
  priority/status messages while scanning sparsely.
- Use `balanced` as the default production mode.
- Use `lowLatency` only for active search, short demo sessions, diagnostics, or
  when the user explicitly wants faster nearby discovery.

Do not describe `lowPower` as offline or disabled. It still participates in the
mesh, but peer discovery can take longer.

Good UI copy:

- `Dusuk guc: yayin korunur, tarama seyreklesir`
- `Dengeli: normal mesh modu`
- `Hizli tarama: pil tuketimi artar`

Avoid:

- `Pil modu mesajlari garanti eder`
- `Dusuk guc teslimati durdurur`
- `Hizli tarama herkesi bulur`

Render-once rule:

- Local send result is the canonical render source for locally created messages.
- `addMessageListener` is the canonical render source for messages received from
  nearby peers.
- Always upsert UI messages by `messageId`.
- Do not blindly append the send result and listener event for the same
  `messageId`.

Example:

```ts
const payload = JSON.stringify({
  v: 1,
  pid: profile.profileId,
  n: profile.displayName,
  m: 'Tibbi yardim',
});

if (new TextEncoder().encode(payload).length > 180) {
  throw new Error('Priority payload exceeds 180 bytes');
}

await sendPriorityMessage(payload);
```

## Debug UI Suggestions

Debug-only fields:

- `messageId`
- `originNodeId`
- `hopCount`
- `createdAt`
- `receivedAt`
- `activeInventoryCount`
- ACK result logs
- peer state logs

Do not show raw UUIDs, peer addresses, or hop counts as primary user-facing
information in emergency UX.

## Product Copy Rules

Use cautious language:

- `aktarildi`
- `relay icin hazir`
- `yakinda mesh cihazi var`
- `son sync basarili`
- `profil dogrulanmamis`

Avoid unsupported guarantees:

- `okundu`
- `teslim edildi`
- `hedef kisi aldi`
- `herkese gonderildi`
- `dogrulandi`

unless the app adds the required identity, signature, and receipt mechanisms.
