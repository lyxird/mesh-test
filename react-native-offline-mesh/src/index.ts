import { NativeEventEmitter } from 'react-native';

import NativeOfflineMesh, {
  type MeshIncomingMessage,
  type MeshMessageType,
  type MeshPowerMode,
  type MeshStatus,
  type MeshStatusFlag,
} from './NativeOfflineMesh';

export type { MeshIncomingMessage, MeshMessageType, MeshPowerMode, MeshStatus, MeshStatusFlag };
export type MeshLogEvent = {
  level: 'debug' | 'info' | 'warn' | 'error';
  message: string;
  timestamp: number;
};
export type MeshAckResult = 'new' | 'duplicate' | 'expired' | 'rejected';

export const OfflineMeshMessage = 'OfflineMeshMessage';
export const OfflineMeshStatus = 'OfflineMeshStatus';
export const OfflineMeshLog = 'OfflineMeshLog';

const eventEmitter = new NativeEventEmitter(NativeOfflineMesh as never);

export function getOrCreateNodeId(): Promise<string> {
  return NativeOfflineMesh.getOrCreateNodeId();
}

export function getStatus(): Promise<MeshStatus> {
  return NativeOfflineMesh.getStatus();
}

export function getPowerMode(): Promise<MeshPowerMode> {
  return NativeOfflineMesh.getPowerMode();
}

export function setPowerMode(mode: MeshPowerMode): Promise<void> {
  return NativeOfflineMesh.setPowerMode(mode);
}

export function getRequiredPermissions(): Promise<Array<string>> {
  return NativeOfflineMesh.getRequiredPermissions();
}

export function start(): Promise<void> {
  return NativeOfflineMesh.start();
}

export function stop(): Promise<void> {
  return NativeOfflineMesh.stop();
}

export function sendMessage(input: {
  type: MeshMessageType;
  payload: string;
  flags?: number;
}): Promise<MeshIncomingMessage> {
  return NativeOfflineMesh.sendMessage(input);
}

export function sendNormalMessage(payload: string): Promise<MeshIncomingMessage> {
  return NativeOfflineMesh.sendNormalMessage(payload);
}

export function sendPriorityMessage(payload: string): Promise<MeshIncomingMessage> {
  return NativeOfflineMesh.sendPriorityMessage(payload);
}

export function sendStatusMessage(
  flags: MeshStatusFlag,
  payload?: string
): Promise<MeshIncomingMessage> {
  return NativeOfflineMesh.sendStatusMessage(flags, payload);
}

export function getStoredMessages(): Promise<Array<MeshIncomingMessage>> {
  return NativeOfflineMesh.getStoredMessages();
}

export function clearExpired(): Promise<void> {
  return NativeOfflineMesh.clearExpired();
}

export function clearAllLocalStateForDebug(): Promise<void> {
  return NativeOfflineMesh.clearAllLocalStateForDebug();
}

export function addMessageListener(
  callback: (message: MeshIncomingMessage) => void
): () => void {
  const subscription = eventEmitter.addListener(OfflineMeshMessage, (payload) =>
    callback(payload as MeshIncomingMessage)
  );
  return () => subscription.remove();
}

export function addStatusListener(callback: (status: MeshStatus) => void): () => void {
  const subscription = eventEmitter.addListener(OfflineMeshStatus, (payload) =>
    callback(payload as MeshStatus)
  );
  return () => subscription.remove();
}

export function addLogListener(callback: (event: MeshLogEvent) => void): () => void {
  const subscription = eventEmitter.addListener(OfflineMeshLog, (payload) =>
    callback(payload as MeshLogEvent)
  );
  return () => subscription.remove();
}

export * from './meshProtocol';
