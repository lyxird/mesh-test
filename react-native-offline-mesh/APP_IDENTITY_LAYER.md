# App Identity Layer Guide

This library is a generic offline mesh transport. It should not own login,
contacts, verified identities, or app-specific emergency semantics.

The app should own the identity and trust layer.

## Responsibility Split

Library responsibilities:

- Stable local mesh node identity
- BLE discovery and advertising
- GATT client/server transport
- INV/REQ/DATA/ACK gossip protocol
- Message dedupe and render-once behavior
- Relay storage and fanout policy
- Peer presence events, when added

App responsibilities:

- User profile creation
- Display name and short identity text
- Contact/team directory
- Profile cache
- Trust level resolution
- Payload schema and versioning
- UI labels such as "verified", "seen before", or "unverified"

## Trust Levels

Recommended app-level trust model:

```ts
export type TrustLevel =
  | 'unverified'
  | 'seen_before'
  | 'saved_contact'
  | 'verified_key';
```

Suggested UI labels:

- `unverified`: `Bilgehan, profil dogrulanmamis`
- `seen_before`: `Bilgehan, daha once goruldu`
- `saved_contact`: `Bilgehan Arslan, kayitli kisi`
- `verified_key`: `Bilgehan Arslan, dogrulanmis`

Meaning:

- `unverified`: The message payload claims this display name, but the app has no prior trust record.
- `seen_before`: The app has seen the same profile id before on this device.
- `saved_contact`: The profile id exists in the app's saved contacts or team list.
- `verified_key`: The profile id maps to a previously verified public key.

Do not show "verified" unless the app has actually verified a key or equivalent
trust anchor.

## Minimal Offline Profile

For the first app version, keep identity data short because mesh payload size is
limited.

Recommended profile shape:

```ts
export type OfflineProfile = {
  profileId: string; // short public id or future public-key fingerprint
  displayName: string;
  fullName?: string;
  note?: string;
};
```

The app may generate and store this locally on first launch. If the app also has
an online account system, keep a cached offline profile so mesh messages can
still identify the sender without internet access.

## Payload Identity

Do not add identity fields to the binary DATA frame.

DATA frames must remain generic. App identity belongs inside the app payload.

Use compact JSON with short keys:

```json
{"v":1,"pid":"a13f9c2b","n":"Bilgehan","m":"Tibbi yardim"}
```

Recommended keys:

- `v`: app payload schema version
- `pid`: short profile id
- `n`: short display name
- `m`: message text
- `f`: status flag, if needed by the app payload

Priority message example:

```ts
await sendPriorityMessage(JSON.stringify({
  v: 1,
  pid: profile.profileId,
  n: profile.displayName,
  m: 'Tibbi yardim',
}));
```

Status message example:

```ts
await sendStatusMessage(1, JSON.stringify({
  v: 1,
  pid: profile.profileId,
  n: profile.displayName,
}));
```

## Payload Size Limits

Current library payload limits:

- `normal_message`: 180 bytes
- `priority_message`: 180 bytes
- `status_message`: 80 bytes

Keep Turkish characters in mind because UTF-8 characters may use more than one
byte. For the smallest possible payload, prefer ASCII fallback text in emergency
payloads when needed.

## Trust Resolution

Example app-side resolver:

```ts
function resolveTrust(profileId: string): TrustLevel {
  if (verifiedKeys.has(profileId)) return 'verified_key';
  if (contacts.has(profileId)) return 'saved_contact';
  if (seenProfiles.has(profileId)) return 'seen_before';
  return 'unverified';
}
```

On incoming messages:

```ts
function parseIncomingIdentity(payload: string) {
  try {
    const data = JSON.parse(payload);
    return {
      version: data.v,
      profileId: String(data.pid ?? ''),
      displayName: String(data.n ?? 'Bilinmeyen'),
      text: String(data.m ?? ''),
    };
  } catch {
    return {
      version: 0,
      profileId: '',
      displayName: 'Bilinmeyen',
      text: payload,
    };
  }
}
```

After parsing:

```ts
const identity = parseIncomingIdentity(message.payload);
const trust = identity.profileId
  ? resolveTrust(identity.profileId)
  : 'unverified';
```

## Recipient Identity

Recipient identity should also stay in the app payload.

Use profile ids instead of names or phone numbers:

```json
{"v":1,"aud":"d","to":"f91a2bc0","pid":"a13f9c2b","n":"Bilgehan","m":"Neredesin"}
```

Meaning:

- `aud:"b"`: broadcast to anyone who receives it
- `aud:"d"`: direct message intended for one profile id
- `aud:"g"`: group message intended for one app-defined group id

The app should use `to` or `g` only for rendering decisions. The mesh layer
should continue relaying non-target messages so they can reach the intended
recipient through other nodes.

Until encryption exists, recipient fields are visible to relay nodes. Do not put
phone numbers, emails, addresses, or other sensitive identifiers in `to`.

## Peer Presence

The app should not infer identity from BLE device address or iOS peripheral id.

Transport peer ids are useful for presence only:

- Android: Bluetooth device address
- iOS: CoreBluetooth peripheral UUID

When peer presence API is added to the library, it should stay generic:

```ts
export type MeshPeer = {
  peerId: string;
  nodeId?: string | null;
  state:
    | 'discovered'
    | 'connecting'
    | 'connected'
    | 'identified'
    | 'syncing'
    | 'synced'
    | 'failed'
    | 'lost';
  rssi?: number | null;
  firstSeenAt: number;
  lastSeenAt: number;
  lastSyncAt?: number | null;
  lastError?: string | null;
};
```

Recommended future API:

```ts
getDiscoveredPeers(): Promise<MeshPeer[]>;
addPeerListener(callback: (peer: MeshPeer) => void): () => void;
```

Recommended native event name:

```ts
OfflineMeshPeer
```

## Security Notes

Until signatures are implemented, names in payloads are self-asserted.

The app may display:

- `Bilgehan, profil dogrulanmamis`
- `Bilgehan, daha once goruldu`
- `Bilgehan Arslan, kayitli kisi`

The app must not display:

- `dogrulanmis`
- `guvenilir`
- `resmi kisi`

unless a real verification path exists.

Future hardening:

- Local keypair generation
- Public-key fingerprint as `profileId`
- Signed profile payloads
- Signed messages
- Contact QR exchange
- Team pre-provisioning
- Encrypted payloads
