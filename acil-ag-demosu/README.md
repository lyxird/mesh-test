# Acil Ag demosu

React Native CLI demo app for `@offline-mesh/react-native`.

This app intentionally lives next to the library:

```text
ble-mesh/
  react-native-offline-mesh/
  acil-ag-demosu/
```

The library is consumed through a local path dependency:

```json
"@offline-mesh/react-native": "file:../react-native-offline-mesh"
```

## Run

```sh
yarn install
yarn start
yarn android
```

## Demo surface

- one-page emergency mesh message broadcaster
- visible mesh status and active inventory count
- message composer
- settings modal for message type, status flag, auto-start and debug panel
- read-only policy values for TTL, max hop, fanout limit and max payload bytes
- raw `MeshStatus`, raw `MeshIncomingMessage` and log stream for debugging

Hop, TTL and fanout policy values are shown for inspection only. The current library public API lets the app set only `type`, `payload` and `flags`.
