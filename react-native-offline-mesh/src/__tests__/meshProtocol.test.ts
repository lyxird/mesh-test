import { describe, expect, it } from '@jest/globals';

import {
  CLOCK_DRIFT_TOLERANCE_SECONDS,
  MAX_INV_MESSAGE_IDS,
  MAX_MESSAGES_PER_SYNC_ROUND,
  MAX_REQ_BATCH_MESSAGE_IDS,
  computeLocalExpireAt,
  decodeAckFrame,
  decodeDataFrame,
  decodeInvFrame,
  decodeInvPageFrame,
  decodeReqFrame,
  decodeReqBatchFrame,
  encodeAckFrame,
  encodeDataFrame,
  encodeInvFrame,
  encodeInvPageFrame,
  encodeReqFrame,
  encodeReqBatchFrame,
  getMeshPolicy,
  selectInventory,
  selectPriorityAwareRequests,
  selectNextRequestedMessageId,
  sliceFrameForOffset,
} from '../meshProtocol';

const messageId = '11111111-2222-3333-4444-555555555555';
const receiverNodeId = '0102030405060708';

describe('meshProtocol', () => {
  it('encodes and decodes INV frames', () => {
    const frame = encodeInvFrame([messageId]);
    expect(decodeInvFrame(frame)).toEqual({
      frameType: 1,
      messageIds: [messageId],
    });
  });

  it('encodes and decodes REQ frames', () => {
    const frame = encodeReqFrame(messageId);
    expect(decodeReqFrame(frame)).toEqual({
      frameType: 2,
      messageId,
    });
  });

  it('encodes and decodes INV_PAGE frames', () => {
    const frame = encodeInvPageFrame({
      cursor: 4,
      nextCursor: 20,
      hasMore: true,
      items: [
        {
          messageType: 2,
          createdAt: 12345,
          messageId,
        },
      ],
    });

    expect(decodeInvPageFrame(frame)).toEqual({
      frameType: 5,
      cursor: 4,
      nextCursor: 20,
      hasMore: true,
      items: [
        {
          messageType: 2,
          createdAt: 12345,
          messageId,
        },
      ],
    });
  });

  it('encodes and decodes REQ_BATCH frames with bounded ids', () => {
    const messageIds = Array.from(
      { length: MAX_REQ_BATCH_MESSAGE_IDS + 2 },
      (_, index) => `10000000-0000-0000-0000-00000000000${index}`
    );
    const frame = encodeReqBatchFrame(messageIds);
    const decoded = decodeReqBatchFrame(frame);

    expect(decoded.frameType).toBe(6);
    expect(decoded.messageIds).toEqual(messageIds.slice(0, MAX_REQ_BATCH_MESSAGE_IDS));
  });

  it('encodes and decodes DATA frames', () => {
    const payload = new Uint8Array([1, 2, 3]);
    const frame = encodeDataFrame({
      messageType: 2,
      flags: 3,
      hopCount: 1,
      createdAt: 1234,
      messageId,
      originNodeId: receiverNodeId,
      payload,
    });
    expect(decodeDataFrame(frame)).toEqual({
      frameType: 3,
      messageType: 2,
      flags: 3,
      hopCount: 1,
      createdAt: 1234,
      messageId,
      originNodeId: receiverNodeId,
      payload,
    });
  });

  it('encodes and decodes ACK frames', () => {
    const frame = encodeAckFrame({
      result: 'new',
      messageId,
      receiverNodeId,
    });
    expect(decodeAckFrame(frame)).toEqual({
      frameType: 4,
      result: 'new',
      messageId,
      receiverNodeId,
    });
  });

  it('rejects invalid magic', () => {
    expect(() =>
      decodeInvFrame(new Uint8Array([0, 0, 0, 0, 1, 1, 0]))
    ).toThrow('Invalid magic');
  });

  it('rejects invalid version', () => {
    const frame = encodeReqFrame(messageId);
    frame[4] = 9;
    expect(() => decodeReqFrame(frame)).toThrow('Invalid version');
  });

  it('rejects invalid frame type', () => {
    const frame = encodeReqFrame(messageId);
    frame[5] = 9;
    expect(() => decodeReqFrame(frame)).toThrow('Invalid frame type');
  });

  it('rejects invalid INV_PAGE length', () => {
    const frame = encodeInvPageFrame({
      cursor: 0,
      nextCursor: 0,
      hasMore: false,
      items: [{ messageType: 1, createdAt: 1, messageId }],
    });

    expect(() => decodeInvPageFrame(frame.slice(0, frame.length - 1))).toThrow(
      'Invalid INV_PAGE length'
    );
  });

  it('rejects invalid payload length', () => {
    const frame = encodeDataFrame({
      messageType: 1,
      flags: 0,
      hopCount: 0,
      createdAt: 1,
      messageId,
      originNodeId: receiverNodeId,
      payload: new Uint8Array([1, 2]),
    });
    frame[38] = 9;
    expect(() => decodeDataFrame(frame)).toThrow('Invalid payload length');
  });

  it('slices frames for offset reads', () => {
    const frame = encodeReqFrame(messageId);
    expect(sliceFrameForOffset(frame, 0)).toEqual(frame);
    expect(sliceFrameForOffset(frame, 6)).toEqual(frame.slice(6));
    expect(sliceFrameForOffset(frame, frame.length + 1)).toEqual(new Uint8Array(0));
  });

  it('returns the expected policy table', () => {
    expect(getMeshPolicy(1)).toMatchObject({
      ttlSeconds: 15 * 60,
      maxHop: 5,
      fanoutLimit: 3,
      maxPayloadBytes: 180,
      fanoutMode: 'terminal_close',
    });
    expect(getMeshPolicy(2)).toMatchObject({
      fanoutMode: 'backoff_reopen',
      fanoutBackoffSeconds: 120,
    });
    expect(getMeshPolicy(3)).toMatchObject({
      ttlSeconds: 30 * 60,
      maxPayloadBytes: 80,
    });
  });

  it('rejects created_at too far in the future', () => {
    expect(() =>
      computeLocalExpireAt({
        createdAt: 2000,
        firstSeenAt: 1000,
        now: 1000,
        policy: getMeshPolicy(1),
      })
    ).toThrow('Created at is too far in the future');
  });

  it('rejects expired messages beyond ttl plus drift', () => {
    expect(() =>
      computeLocalExpireAt({
        createdAt: 1000,
        firstSeenAt: 1001,
        now: 1000 + getMeshPolicy(1).ttlSeconds + CLOCK_DRIFT_TOLERANCE_SECONDS + 1,
        policy: getMeshPolicy(1),
      })
    ).toThrow('Message expired');
  });

  it('does not renew local lifetime on every hop', () => {
    const policy = getMeshPolicy(1);
    const localExpireAt = computeLocalExpireAt({
      createdAt: 1000,
      firstSeenAt: 1300,
      now: 1300,
      policy,
    });
    expect(localExpireAt).toBe(1300 + policy.ttlSeconds);
  });

  it('keeps inventory fairness under max size', () => {
    const inventory = selectInventory(
      [
        ...Array.from({ length: 6 }, (_, index) => ({
          messageId: `20000000-0000-0000-0000-00000000000${index}`,
          messageType: 2 as const,
          createdAt: 100 + index,
          payloadAvailable: true,
          terminalFanoutClosed: false,
          backoffUntil: null,
          localExpireAt: 9999,
        })),
        {
          messageId: '30000000-0000-0000-0000-000000000000',
          messageType: 3 as const,
          createdAt: 200,
          payloadAvailable: true,
          terminalFanoutClosed: false,
          backoffUntil: null,
          localExpireAt: 9999,
        },
        {
          messageId: '10000000-0000-0000-0000-000000000000',
          messageType: 1 as const,
          createdAt: 300,
          payloadAvailable: true,
          terminalFanoutClosed: false,
          backoffUntil: null,
          localExpireAt: 9999,
        },
      ],
      500
    );

    expect(inventory).toHaveLength(MAX_INV_MESSAGE_IDS);
    expect(inventory).toContain('10000000-0000-0000-0000-000000000000');
    expect(inventory).toContain('30000000-0000-0000-0000-000000000000');
  });

  it('excludes expired, closed, payload-deleted, and backoff-suppressed items', () => {
    const inventory = selectInventory(
      [
        {
          messageId: '10000000-0000-0000-0000-000000000000',
          messageType: 1 as const,
          createdAt: 300,
          payloadAvailable: false,
          terminalFanoutClosed: false,
          backoffUntil: null,
          localExpireAt: 9999,
        },
        {
          messageId: '20000000-0000-0000-0000-000000000000',
          messageType: 2 as const,
          createdAt: 300,
          payloadAvailable: true,
          terminalFanoutClosed: false,
          backoffUntil: 9999,
          localExpireAt: 9999,
        },
        {
          messageId: '30000000-0000-0000-0000-000000000000',
          messageType: 3 as const,
          createdAt: 300,
          payloadAvailable: true,
          terminalFanoutClosed: true,
          backoffUntil: null,
          localExpireAt: 9999,
        },
      ],
      100
    );

    expect(inventory).toEqual([]);
  });

  it('selects the next missing message id after seen and cooldown filtering', () => {
    const requested = selectNextRequestedMessageId({
      messageIds: [
        '10000000-0000-0000-0000-000000000000',
        '20000000-0000-0000-0000-000000000000',
        '30000000-0000-0000-0000-000000000000',
      ],
      seenMessageIds: new Set(['10000000-0000-0000-0000-000000000000']),
      coolingDownMessageIds: new Set(['20000000-0000-0000-0000-000000000000']),
    });

    expect(requested).toBe('30000000-0000-0000-0000-000000000000');
  });

  it('selects priority-aware requests within round and byte budgets', () => {
    const selected = selectPriorityAwareRequests({
      items: [
        {
          messageId: '10000000-0000-0000-0000-000000000000',
          messageType: 1,
          createdAt: 300,
          estimatedBytes: 220,
        },
        {
          messageId: '20000000-0000-0000-0000-000000000001',
          messageType: 2,
          createdAt: 100,
          estimatedBytes: 220,
        },
        {
          messageId: '20000000-0000-0000-0000-000000000002',
          messageType: 2,
          createdAt: 200,
          estimatedBytes: 220,
        },
        {
          messageId: '30000000-0000-0000-0000-000000000000',
          messageType: 3,
          createdAt: 400,
          estimatedBytes: 220,
        },
      ],
      seenMessageIds: new Set(),
      coolingDownMessageIds: new Set(),
      maxMessages: MAX_MESSAGES_PER_SYNC_ROUND,
      byteBudget: 500,
    });

    expect(selected).toEqual([
      '20000000-0000-0000-0000-000000000002',
      '20000000-0000-0000-0000-000000000001',
    ]);
  });
});
