import { TurboModuleRegistry, type TurboModule } from 'react-native';

export type MeshMessageType = 1 | 2 | 3;
export type MeshStatusFlag = 1 | 2 | 3;
export type MeshPowerMode = 'lowPower' | 'balanced' | 'lowLatency';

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

export interface Spec extends TurboModule {
  getOrCreateNodeId(): Promise<string>;
  getStatus(): Promise<MeshStatus>;
  getPowerMode(): Promise<MeshPowerMode>;
  setPowerMode(mode: MeshPowerMode): Promise<void>;
  getRequiredPermissions(): Promise<Array<string>>;
  start(): Promise<void>;
  stop(): Promise<void>;
  sendMessage(input: {
    type: MeshMessageType;
    payload: string;
    flags?: number;
  }): Promise<MeshIncomingMessage>;
  sendNormalMessage(payload: string): Promise<MeshIncomingMessage>;
  sendPriorityMessage(payload: string): Promise<MeshIncomingMessage>;
  sendStatusMessage(flags: MeshStatusFlag, payload?: string): Promise<MeshIncomingMessage>;
  getStoredMessages(): Promise<Array<MeshIncomingMessage>>;
  clearExpired(): Promise<void>;
  clearAllLocalStateForDebug(): Promise<void>;
  addListener(eventName: string): void;
  removeListeners(count: number): void;
}

export default TurboModuleRegistry.getEnforcing<Spec>('OfflineMesh');
