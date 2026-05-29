# PC Mesh Helper

Windows BLE central test helper for `@offline-mesh/react-native`.

This PC adapter has Central role support but no Peripheral role support, so this helper does not advertise. It scans for Android demo devices advertising the offline mesh service, connects as a GATT client, reads inventory, requests every visible inventory message by default, reads DATA frames, and writes ACK frames.

## Prerequisites

- Windows 10/11
- .NET 8 SDK
- Bluetooth enabled
- Android demo app running with at least one active inventory message

## Run

```powershell
cd C:\Users\bilgehan\Documents\ble-mesh\pc-mesh-helper
dotnet run -- --max 5 --scan-seconds 45
```

Without `--max`, every visible inventory message is requested:

```powershell
dotnet run -- --scan-seconds 45
```

Optional direct target address:

```powershell
dotnet run -- --address AA:BB:CC:DD:EE:FF
```

## Expected Flow

1. Scan for service `7e570001-3c3a-4a8f-9f1d-111111111111`.
2. Connect to the Android peripheral.
3. Read `INV_PAGE`, falling back to `INV` if needed.
4. Write `REQ_BATCH` in 6-message chunks until every selected ID is requested.
5. Read `DATA` for each requested message.
6. Write `ACK NEW` for each decoded DATA frame.

If the Android phone has no active inventory, it may not advertise and the helper will not find it.
