export const FRAME_MAGIC = 'AAG1';
export const FRAME_MAGIC_BYTES = new Uint8Array([0x41, 0x41, 0x47, 0x31]);
export const FRAME_VERSION = 1;
export const MAX_INV_MESSAGE_IDS = 8;
export const MAX_INV_PAGE_MESSAGE_IDS = 16;
export const MAX_REQ_BATCH_MESSAGE_IDS = 6;
export const MAX_MESSAGES_PER_SYNC_ROUND = 6;
export const PEER_SYNC_BYTE_BUDGET = 4096;
export const INV_PAGE_CURSOR_START = 0;
export const CLOCK_DRIFT_TOLERANCE_SECONDS = 10 * 60;
export const FAILED_RETRY_COOLDOWN_SECONDS = 60;
export const MAX_ATTEMPTS_PER_PEER_MESSAGE = 3;

export type MeshFrameType = 1 | 2 | 3 | 4 | 5 | 6;
export type MeshAckResult = 'new' | 'duplicate' | 'expired' | 'rejected';
export type MeshMessageType = 1 | 2 | 3;
export type MeshStatusFlag = 1 | 2 | 3;

export type MeshPolicy = {
  ttlSeconds: number;
  maxHop: number;
  fanoutLimit: number;
  maxPayloadBytes: number;
  allowGatewayUpload: boolean;
  fanoutMode: 'terminal_close' | 'backoff_reopen';
  fanoutBackoffSeconds?: number;
  deletePayloadOnFanoutClose: boolean;
  clockDriftToleranceSeconds: number;
};

export type InvFrame = {
  frameType: 1;
  messageIds: string[];
};

export type InventoryPageItem = {
  messageId: string;
  messageType: MeshMessageType;
  createdAt: number;
};

export type InvPageFrame = {
  frameType: 5;
  cursor: number;
  nextCursor: number;
  hasMore: boolean;
  items: InventoryPageItem[];
};

export type ReqFrame = {
  frameType: 2;
  messageId: string;
};

export type ReqBatchFrame = {
  frameType: 6;
  messageIds: string[];
};

export type DataFrame = {
  frameType: 3;
  messageType: MeshMessageType;
  flags: number;
  hopCount: number;
  createdAt: number;
  messageId: string;
  originNodeId: string;
  payload: Uint8Array;
};

export type AckFrame = {
  frameType: 4;
  result: MeshAckResult;
  messageId: string;
  receiverNodeId: string;
};

export const MESH_MESSAGE_POLICIES: Record<MeshMessageType, MeshPolicy> = {
  1: {
    ttlSeconds: 15 * 60,
    maxHop: 5,
    fanoutLimit: 3,
    maxPayloadBytes: 180,
    allowGatewayUpload: false,
    fanoutMode: 'terminal_close',
    deletePayloadOnFanoutClose: true,
    clockDriftToleranceSeconds: CLOCK_DRIFT_TOLERANCE_SECONDS,
  },
  2: {
    ttlSeconds: 60 * 60,
    maxHop: 64,
    fanoutLimit: 3,
    maxPayloadBytes: 180,
    allowGatewayUpload: true,
    fanoutMode: 'backoff_reopen',
    fanoutBackoffSeconds: 120,
    deletePayloadOnFanoutClose: false,
    clockDriftToleranceSeconds: CLOCK_DRIFT_TOLERANCE_SECONDS,
  },
  3: {
    ttlSeconds: 30 * 60,
    maxHop: 16,
    fanoutLimit: 3,
    maxPayloadBytes: 80,
    allowGatewayUpload: true,
    fanoutMode: 'terminal_close',
    deletePayloadOnFanoutClose: true,
    clockDriftToleranceSeconds: CLOCK_DRIFT_TOLERANCE_SECONDS,
  },
};

const ACK_CODE_TO_NAME: Record<number, MeshAckResult> = {
  1: 'new',
  2: 'duplicate',
  3: 'expired',
  4: 'rejected',
};

const ACK_NAME_TO_CODE: Record<MeshAckResult, number> = {
  new: 1,
  duplicate: 2,
  expired: 3,
  rejected: 4,
};

export function getMeshPolicy(type: MeshMessageType): MeshPolicy {
  return MESH_MESSAGE_POLICIES[type];
}

function ensureMagic(buffer: Uint8Array): void {
  for (let index = 0; index < FRAME_MAGIC_BYTES.length; index += 1) {
    if (buffer[index] !== FRAME_MAGIC_BYTES[index]) {
      throw new Error('Invalid magic');
    }
  }
}

function ensureVersion(version: number): void {
  if (version !== FRAME_VERSION) {
    throw new Error('Invalid version');
  }
}

function ensureFrameType(frameType: number, expected: MeshFrameType): void {
  if (frameType !== expected) {
    throw new Error('Invalid frame type');
  }
}

function hexToBytes(hex: string, expectedLength: number): Uint8Array {
  const normalized = hex.replace(/-/g, '').toLowerCase();
  if (normalized.length !== expectedLength * 2) {
    throw new Error('Invalid hex length');
  }
  const output = new Uint8Array(expectedLength);
  for (let index = 0; index < expectedLength; index += 1) {
    output[index] = Number.parseInt(normalized.slice(index * 2, index * 2 + 2), 16);
  }
  return output;
}

function bytesToHex(bytes: Uint8Array): string {
  return Array.from(bytes)
    .map((value) => value.toString(16).padStart(2, '0'))
    .join('');
}

function uuidToBytes(uuid: string): Uint8Array {
  return hexToBytes(uuid, 16);
}

function bytesToUuid(bytes: Uint8Array): string {
  const hex = bytesToHex(bytes);
  return [
    hex.slice(0, 8),
    hex.slice(8, 12),
    hex.slice(12, 16),
    hex.slice(16, 20),
    hex.slice(20, 32),
  ].join('-');
}

function nodeIdToBytes(nodeId: string): Uint8Array {
  return hexToBytes(nodeId, 8);
}

function bytesToNodeId(bytes: Uint8Array): string {
  return bytesToHex(bytes);
}

function writeUint16(value: number, bytes: Uint8Array, offset: number): void {
  bytes[offset] = (value >>> 8) & 0xff;
  bytes[offset + 1] = value & 0xff;
}

function writeUint32(value: number, bytes: Uint8Array, offset: number): void {
  bytes[offset] = (value >>> 24) & 0xff;
  bytes[offset + 1] = (value >>> 16) & 0xff;
  bytes[offset + 2] = (value >>> 8) & 0xff;
  bytes[offset + 3] = value & 0xff;
}

function readUint16(bytes: Uint8Array, offset: number): number {
  return (bytes[offset]! << 8) | bytes[offset + 1]!;
}

function readUint32(bytes: Uint8Array, offset: number): number {
  return (
    (bytes[offset]! << 24) |
    (bytes[offset + 1]! << 16) |
    (bytes[offset + 2]! << 8) |
    bytes[offset + 3]!
  ) >>> 0;
}

function buildPrefix(frameType: MeshFrameType): Uint8Array {
  return new Uint8Array([...FRAME_MAGIC_BYTES, FRAME_VERSION, frameType]);
}

function concatArrays(parts: Uint8Array[]): Uint8Array {
  const totalLength = parts.reduce((sum, part) => sum + part.length, 0);
  const output = new Uint8Array(totalLength);
  let offset = 0;
  for (const part of parts) {
    output.set(part, offset);
    offset += part.length;
  }
  return output;
}

export function sliceFrameForOffset(frame: Uint8Array, offset: number): Uint8Array {
  if (offset <= 0) {
    return frame;
  }
  if (offset >= frame.length) {
    return new Uint8Array(0);
  }
  return frame.slice(offset);
}

export function encodeInvFrame(messageIds: string[]): Uint8Array {
  const boundedIds = messageIds.slice(0, MAX_INV_MESSAGE_IDS);
  const prefix = buildPrefix(1);
  const count = new Uint8Array([boundedIds.length]);
  const ids = boundedIds.map((messageId) => uuidToBytes(messageId));
  return concatArrays([prefix, count, ...ids]);
}

export function decodeInvFrame(bytes: Uint8Array): InvFrame {
  ensureMagic(bytes);
  ensureVersion(bytes[4]!);
  ensureFrameType(bytes[5]!, 1);
  const count = bytes[6]!;
  const expectedLength = 7 + count * 16;
  if (bytes.length !== expectedLength) {
    throw new Error('Invalid INV length');
  }
  const messageIds: string[] = [];
  for (let index = 0; index < count; index += 1) {
    const start = 7 + index * 16;
    messageIds.push(bytesToUuid(bytes.slice(start, start + 16)));
  }
  return { frameType: 1, messageIds };
}

export function encodeInvPageFrame(frame: Omit<InvPageFrame, 'frameType'>): Uint8Array {
  const boundedItems = frame.items.slice(0, MAX_INV_PAGE_MESSAGE_IDS);
  const header = new Uint8Array(12);
  header.set(buildPrefix(5), 0);
  writeUint16(frame.cursor, header, 6);
  writeUint16(frame.nextCursor, header, 8);
  header[10] = frame.hasMore ? 1 : 0;
  header[11] = boundedItems.length;

  const encodedItems = boundedItems.map((item) => {
    const bytes = new Uint8Array(21);
    bytes[0] = item.messageType;
    writeUint32(item.createdAt, bytes, 1);
    bytes.set(uuidToBytes(item.messageId), 5);
    return bytes;
  });

  return concatArrays([header, ...encodedItems]);
}

export function decodeInvPageFrame(bytes: Uint8Array): InvPageFrame {
  ensureMagic(bytes);
  ensureVersion(bytes[4]!);
  ensureFrameType(bytes[5]!, 5);
  if (bytes.length < 12) {
    throw new Error('Invalid INV_PAGE length');
  }
  const count = bytes[11]!;
  const expectedLength = 12 + count * 21;
  if (bytes.length !== expectedLength) {
    throw new Error('Invalid INV_PAGE length');
  }
  const items: InventoryPageItem[] = [];
  for (let index = 0; index < count; index += 1) {
    const start = 12 + index * 21;
    const messageType = bytes[start] as MeshMessageType;
    if (messageType !== 1 && messageType !== 2 && messageType !== 3) {
      throw new Error('Invalid message type');
    }
    items.push({
      messageType,
      createdAt: readUint32(bytes, start + 1),
      messageId: bytesToUuid(bytes.slice(start + 5, start + 21)),
    });
  }
  return {
    frameType: 5,
    cursor: readUint16(bytes, 6),
    nextCursor: readUint16(bytes, 8),
    hasMore: bytes[10] === 1,
    items,
  };
}

export function encodeReqFrame(messageId: string): Uint8Array {
  return concatArrays([buildPrefix(2), uuidToBytes(messageId)]);
}

export function decodeReqFrame(bytes: Uint8Array): ReqFrame {
  ensureMagic(bytes);
  ensureVersion(bytes[4]!);
  ensureFrameType(bytes[5]!, 2);
  if (bytes.length !== 22) {
    throw new Error('Invalid REQ length');
  }
  return {
    frameType: 2,
    messageId: bytesToUuid(bytes.slice(6, 22)),
  };
}

export function encodeReqBatchFrame(messageIds: string[]): Uint8Array {
  const boundedIds = messageIds.slice(0, MAX_REQ_BATCH_MESSAGE_IDS);
  const prefix = buildPrefix(6);
  const count = new Uint8Array([boundedIds.length]);
  const ids = boundedIds.map((messageId) => uuidToBytes(messageId));
  return concatArrays([prefix, count, ...ids]);
}

export function decodeReqBatchFrame(bytes: Uint8Array): ReqBatchFrame {
  ensureMagic(bytes);
  ensureVersion(bytes[4]!);
  ensureFrameType(bytes[5]!, 6);
  if (bytes.length < 7) {
    throw new Error('Invalid REQ_BATCH length');
  }
  const count = bytes[6]!;
  const expectedLength = 7 + count * 16;
  if (bytes.length !== expectedLength) {
    throw new Error('Invalid REQ_BATCH length');
  }
  const messageIds: string[] = [];
  for (let index = 0; index < count; index += 1) {
    const start = 7 + index * 16;
    messageIds.push(bytesToUuid(bytes.slice(start, start + 16)));
  }
  return { frameType: 6, messageIds };
}

export function encodeDataFrame(frame: Omit<DataFrame, 'frameType'>): Uint8Array {
  const header = new Uint8Array(39);
  header.set(buildPrefix(3), 0);
  header[6] = frame.messageType;
  header[7] = frame.flags & 0xff;
  header[8] = frame.hopCount & 0xff;
  writeUint32(frame.createdAt, header, 9);
  header.set(uuidToBytes(frame.messageId), 13);
  header.set(nodeIdToBytes(frame.originNodeId), 29);
  writeUint16(frame.payload.length, header, 37);
  return concatArrays([header, frame.payload]);
}

export function decodeDataFrame(bytes: Uint8Array): DataFrame {
  ensureMagic(bytes);
  ensureVersion(bytes[4]!);
  ensureFrameType(bytes[5]!, 3);
  if (bytes.length < 39) {
    throw new Error('Invalid DATA length');
  }
  const payloadLength = readUint16(bytes, 37);
  if (bytes.length !== 39 + payloadLength) {
    throw new Error('Invalid payload length');
  }
  const messageType = bytes[6] as MeshMessageType;
  if (messageType !== 1 && messageType !== 2 && messageType !== 3) {
    throw new Error('Invalid message type');
  }
  return {
    frameType: 3,
    messageType,
    flags: bytes[7]!,
    hopCount: bytes[8]!,
    createdAt: readUint32(bytes, 9),
    messageId: bytesToUuid(bytes.slice(13, 29)),
    originNodeId: bytesToNodeId(bytes.slice(29, 37)),
    payload: bytes.slice(39),
  };
}

export function encodeAckFrame(frame: Omit<AckFrame, 'frameType'>): Uint8Array {
  return concatArrays([
    buildPrefix(4),
    new Uint8Array([ACK_NAME_TO_CODE[frame.result]]),
    uuidToBytes(frame.messageId),
    nodeIdToBytes(frame.receiverNodeId),
  ]);
}

export function decodeAckFrame(bytes: Uint8Array): AckFrame {
  ensureMagic(bytes);
  ensureVersion(bytes[4]!);
  ensureFrameType(bytes[5]!, 4);
  if (bytes.length !== 31) {
    throw new Error('Invalid ACK length');
  }
  const result = ACK_CODE_TO_NAME[bytes[6]!];
  if (!result) {
    throw new Error('Invalid ACK result');
  }
  return {
    frameType: 4,
    result,
    messageId: bytesToUuid(bytes.slice(7, 23)),
    receiverNodeId: bytesToNodeId(bytes.slice(23, 31)),
  };
}

export function computeLocalExpireAt(input: {
  createdAt: number;
  firstSeenAt: number;
  now: number;
  policy: MeshPolicy;
}): number {
  const senderExpiry =
    input.createdAt + input.policy.ttlSeconds + input.policy.clockDriftToleranceSeconds;
  const localExpiry = input.firstSeenAt + input.policy.ttlSeconds;
  if (input.createdAt > input.now + input.policy.clockDriftToleranceSeconds) {
    throw new Error('Created at is too far in the future');
  }
  if (senderExpiry < input.now) {
    throw new Error('Message expired');
  }
  return Math.min(senderExpiry, localExpiry);
}

export type RelayCandidate = {
  messageId: string;
  messageType: MeshMessageType;
  createdAt: number;
  payloadAvailable: boolean;
  terminalFanoutClosed: boolean;
  backoffUntil?: number | null;
  localExpireAt: number;
};

export function selectInventory(
  candidates: RelayCandidate[],
  now: number
): string[] {
  const active = candidates
    .filter((candidate) => {
      if (!candidate.payloadAvailable) {
        return false;
      }
      if (candidate.terminalFanoutClosed) {
        return false;
      }
      if (candidate.localExpireAt <= now) {
        return false;
      }
      if (candidate.backoffUntil && candidate.backoffUntil > now) {
        return false;
      }
      return true;
    })
    .sort((left, right) => right.createdAt - left.createdAt);

  const priority = active.filter((candidate) => candidate.messageType === 2);
  const status = active.filter((candidate) => candidate.messageType === 3);
  const normal = active.filter((candidate) => candidate.messageType === 1);
  const chosen: RelayCandidate[] = [];

  chosen.push(...priority.slice(0, 5));
  chosen.push(...status.slice(0, 2));
  const normalCandidate = normal[0];
  if (normalCandidate) {
    chosen.push(normalCandidate);
  }

  const selectedIds = new Set(chosen.map((candidate) => candidate.messageId));
  const fillPool = [...priority, ...status, ...normal].filter(
    (candidate) => !selectedIds.has(candidate.messageId)
  );

  for (const candidate of fillPool) {
    if (chosen.length >= MAX_INV_MESSAGE_IDS) {
      break;
    }
    chosen.push(candidate);
  }

  return chosen.slice(0, MAX_INV_MESSAGE_IDS).map((candidate) => candidate.messageId);
}

export function selectNextRequestedMessageId(input: {
  messageIds: string[];
  seenMessageIds: Set<string>;
  coolingDownMessageIds: Set<string>;
}): string | null {
  for (const messageId of input.messageIds) {
    if (input.seenMessageIds.has(messageId)) {
      continue;
    }
    if (input.coolingDownMessageIds.has(messageId)) {
      continue;
    }
    return messageId;
  }
  return null;
}

export type RequestCandidate = InventoryPageItem & {
  estimatedBytes?: number;
};

export function selectPriorityAwareRequests(input: {
  items: RequestCandidate[];
  seenMessageIds: Set<string>;
  coolingDownMessageIds: Set<string>;
  maxMessages?: number;
  byteBudget?: number;
}): string[] {
  const maxMessages = input.maxMessages ?? MAX_MESSAGES_PER_SYNC_ROUND;
  const byteBudget = input.byteBudget ?? PEER_SYNC_BYTE_BUDGET;
  const candidates = input.items
    .filter((item) => !input.seenMessageIds.has(item.messageId))
    .filter((item) => !input.coolingDownMessageIds.has(item.messageId))
    .sort((left, right) => {
      if (left.messageType !== right.messageType) {
        const rank = (type: MeshMessageType) => (type === 2 ? 0 : type === 3 ? 1 : 2);
        return rank(left.messageType) - rank(right.messageType);
      }
      return right.createdAt - left.createdAt;
    });

  const selected: string[] = [];
  let usedBytes = 0;
  for (const candidate of candidates) {
    if (selected.length >= maxMessages) {
      break;
    }
    const estimatedBytes = candidate.estimatedBytes ?? 0;
    if (usedBytes + estimatedBytes > byteBudget) {
      continue;
    }
    selected.push(candidate.messageId);
    usedBytes += estimatedBytes;
  }
  return selected;
}
