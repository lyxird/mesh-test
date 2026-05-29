# @offline-mesh/react-native

Reusable React Native offline mesh messaging library for nearby BLE gossip delivery using compact binary inventory/request/data/ack frames.

## Scope

This package is a transport/framework layer.

It is:
- offline-first
- serverless
- login-free
- BLE based
- generic across normal, priority, and status messages

It is not:
- a cloud chat backend
- Firebase based
- Bridgefy based
- JSON-over-BLE
- permanent chat history
- contact discovery
- phone number auth

## Current platform status

- Android: primary implementation path
- iOS: real CoreBluetooth scaffold is present, but full build/device validation is still required before calling it production-verified

## Protocol summary

- Running nodes advertise only `SERVICE_UUID`, even when inventory is empty
- Peer reads a compact binary inventory page
- Peer compares message ids against persistent seen metadata
- Peer writes a bounded request batch for missing messages
- Sender returns only requested `DATA`, one message at a time
- Receiver validates each `DATA` and writes one `ACK` per message
- Messages render once per `message_id` on each node
- Sync rounds are bounded; remaining messages can continue on later encounters
- Local sends resolve with a `MeshIncomingMessage`; peer-received messages are emitted through `OfflineMeshMessage`

Inventory pages are compact binary metadata, not zip/gzip and not JSON. Each
item carries `message_type`, `created_at`, and `message_id`, allowing the
receiver to filter and prioritize without reading payloads.

See [MESH_SYNC_MODEL.md](./MESH_SYNC_MODEL.md) for sync states, inventory page
layout, request batch layout, per-peer cursor behavior, and app-level copy
rules.

## Render-once guidance

Use `messageId` as the UI key and upsert by `messageId`.

Local messages should be rendered from the `sendMessage`/`sendNormalMessage`/
`sendPriorityMessage`/`sendStatusMessage` promise result. Messages received from
nearby peers arrive through `addMessageListener`.

Do not append both a local send result and an `OfflineMeshMessage` event for the
same `messageId` without de-duping.

## Message types

- `1`: `normal_message`
- `2`: `priority_message`
- `3`: `status_message`

Status flags:

- `1`: `safe`
- `2`: `can_help`
- `3`: `need_medical_help`

## Installation

```sh
npm install @offline-mesh/react-native
```

## Public API

```ts
import {
  getOrCreateNodeId,
  getStatus,
  getPowerMode,
  setPowerMode,
  getRequiredPermissions,
  start,
  stop,
  sendMessage,
  sendNormalMessage,
  sendPriorityMessage,
  sendStatusMessage,
  clearExpired,
  clearAllLocalStateForDebug,
  addMessageListener,
  addStatusListener,
  addLogListener,
  type MeshIncomingMessage,
  type MeshStatus,
  type MeshLogEvent,
  type MeshMessageType,
  type MeshPowerMode,
  type MeshStatusFlag,
} from '@offline-mesh/react-native';
```

## TypeScript types

```ts
export type MeshMessageType = 1 | 2 | 3;

export type MeshStatusFlag = 1 | 2 | 3;

export type MeshPowerMode = "lowPower" | "balanced" | "lowLatency";

export type MeshIncomingMessage = {
  messageId: string;
  originNodeId: string;
  type: MeshMessageType;
  flags: number;
  hopCount: number;
  createdAt: number;
  receivedAt: number;
  payload: string;
};

export type MeshStatus = {
  isRunning: boolean;
  isScanning: boolean;
  isAdvertising: boolean;
  nodeId: string | null;
  activeInventoryCount: number;
  hasPriorityMessage: boolean;
  powerMode: MeshPowerMode;
  nearbyPeerCount: number;
};

export type MeshLogEvent = {
  level: "debug" | "info" | "warn" | "error";
  message: string;
  timestamp: number;
};
```

## Example usage

```ts
import {
  addLogListener,
  addMessageListener,
  addStatusListener,
  getRequiredPermissions,
  sendNormalMessage,
  start,
} from '@offline-mesh/react-native';
import { PermissionsAndroid, Platform } from 'react-native';

async function bootMesh() {
  if (Platform.OS === 'android') {
    const permissions = await getRequiredPermissions();
    await PermissionsAndroid.requestMultiple(permissions as never);
  }

  const removeMessage = addMessageListener((message) => {
    console.log('message', message.messageId, message.payload);
  });

  const removeStatus = addStatusListener((status) => {
    console.log('status', status);
  });

  const removeLog = addLogListener((event) => {
    console.log(event.level, event.message);
  });

  await start();
  await setPowerMode('balanced');
  await sendNormalMessage('hello mesh');

  return () => {
    removeMessage();
    removeStatus();
    removeLog();
  };
}
```

## Android integration

Library manifest already declares:

- `android.permission.BLUETOOTH` with `maxSdkVersion="30"`
- `android.permission.BLUETOOTH_ADMIN` with `maxSdkVersion="30"`
- `android.permission.ACCESS_FINE_LOCATION` with `maxSdkVersion="30"`
- `android.permission.BLUETOOTH_SCAN`
- `android.permission.BLUETOOTH_CONNECT`
- `android.permission.BLUETOOTH_ADVERTISE`

At runtime:

- Android 12+ should request `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE`
- Android 11 and lower should request classic Bluetooth plus location via `getRequiredPermissions()`

## iOS integration

Your app should provide Bluetooth privacy strings in `Info.plist`:

- `NSBluetoothAlwaysUsageDescription`
- `NSBluetoothPeripheralUsageDescription`

If you support older iOS combinations that still couple BLE scanning with location policy, also provide:

- `NSLocationWhenInUseUsageDescription`

## Storage model

- Seen metadata is persisted separately from relay payloads
- Relay payloads are temporary transport payloads, not durable chat history
- Payloads can be deleted when terminal fanout closes, depending on message policy
- Dedupe metadata remains until expiry

## Policy model

Policy is local and hardcoded by message type, not transmitted in `DATA`.

Examples:

- `normal_message`: short TTL, lower hop, terminal close
- `priority_message`: longer TTL, backoff-reopen relay window
- `status_message`: compact payload cap with terminal close

## Power modes

Default mode is `balanced`.

- `lowPower`: shortest scan windows and longest pauses; intended for long-running rescue/waiting scenarios where keeping local advertising alive matters more than aggressive discovery
- `balanced`: production default; duty-cycled scanning and service UUID advertising while the mesh is running
- `lowLatency`: continuous/aggressive scanning for active search, tests, and short-lived demo/debug use

Android maps these modes to BLE scan mode, advertise mode, TX power level, and scan duty cycle. iOS uses CoreBluetooth-compliant duty cycling because apps cannot directly set Android-style scan mode or advertisement TX power from CoreBluetooth.

Use:

```ts
await setPowerMode('lowPower');
const mode = await getPowerMode();
```

In all modes, advertising still contains only the service UUID and no payload,
inventory, device name, or TX power field.

## Example app

The included example app shows:

- node id
- mesh status
- active inventory count
- nearby peer count
- priority presence
- selected power mode
- local send actions
- incoming message cards
- log stream

## Verification completed in this workspace

- `yarn install`
- `yarn prepare`
- `tsc --noEmit`
- JS protocol test suite for `src/__tests__/meshProtocol.test.ts`

## Not yet production-verified

These are the remaining items before a strict production claim:

- final Android native compile verification
- final iOS native compile verification
- real device BLE interoperability validation across both platforms
- background behavior validation under OS restrictions
- storage pressure and long-run cleanup validation

## Known constraints

- one active client sync at a time
- no encryption yet
- no signatures yet
- no session-bound ACK yet
- no app-level fragmentation yet
- no gateway upload yet
- no background service yet
- no contact discovery
- no persistent chat history

## License

MIT
