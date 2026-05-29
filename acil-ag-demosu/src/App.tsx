import { useEffect, useMemo, useState } from 'react';
import {
  Modal,
  PermissionsAndroid,
  Platform,
  Pressable,
  SafeAreaView,
  ScrollView,
  StyleSheet,
  Switch,
  Text,
  TextInput,
  View,
  type Permission,
} from 'react-native';
import {
  addLogListener,
  addMessageListener,
  addStatusListener,
  clearAllLocalStateForDebug,
  clearExpired,
  getOrCreateNodeId,
  getRequiredPermissions,
  getStoredMessages,
  getStatus,
  sendMessage,
  setPowerMode,
  start,
  stop,
  type MeshIncomingMessage,
  type MeshLogEvent,
  type MeshMessageType,
  type MeshPowerMode,
  type MeshStatus,
  type MeshStatusFlag,
} from '@offline-mesh/react-native';

const MESSAGE_TYPES: Array<{ label: string; value: MeshMessageType }> = [
  { label: 'Normal', value: 1 },
  { label: 'Öncelikli', value: 2 },
  { label: 'Durum', value: 3 },
];

const STATUS_FLAGS: Array<{ label: string; value: MeshStatusFlag; payload: string }> = [
  { label: 'Güvendeyim', value: 1, payload: 'Güvendeyim' },
  { label: 'Yardım edebilirim', value: 2, payload: 'Yardım edebilirim' },
  { label: 'Tıbbi yardım gerekli', value: 3, payload: 'Tıbbi yardım gerekli' },
];

const MESSAGE_POLICIES: Record<
  MeshMessageType,
  {
    ttlSeconds: number;
    maxHop: number;
    fanoutLimit: number;
    maxPayloadBytes: number;
  }
> = {
  1: { ttlSeconds: 15 * 60, maxHop: 5, fanoutLimit: 3, maxPayloadBytes: 180 },
  2: { ttlSeconds: 60 * 60, maxHop: 64, fanoutLimit: 3, maxPayloadBytes: 180 },
  3: { ttlSeconds: 30 * 60, maxHop: 16, fanoutLimit: 3, maxPayloadBytes: 80 },
};

const DEMO_POWER_MODE: MeshPowerMode = 'lowLatency';

const initialStatus: MeshStatus = {
  isRunning: false,
  isScanning: false,
  isAdvertising: false,
  nodeId: null,
  activeInventoryCount: 0,
  hasPriorityMessage: false,
  powerMode: DEMO_POWER_MODE,
  nearbyPeerCount: 0,
};

type DeviceStage =
  | 'seen'
  | 'connecting'
  | 'connected'
  | 'disconnected'
  | 'data'
  | 'timeout'
  | 'error';

type DeviceDirection = 'scan' | 'client' | 'server' | 'data';

type MeshPeerDevice = {
  address: string;
  direction: DeviceDirection;
  lastEvent: string;
  lastSeen: number;
  rssi?: number;
  stage: DeviceStage;
};

function messageTypeLabel(type: MeshMessageType): string {
  return MESSAGE_TYPES.find((item) => item.value === type)?.label ?? 'Bilinmeyen';
}

function statusFlagLabel(flag: number): string {
  return STATUS_FLAGS.find((item) => item.value === flag)?.label ?? `Flag ${flag}`;
}

function formatPolicyTtl(seconds: number): string {
  if (seconds >= 3600) {
    return `${seconds / 3600} saat`;
  }
  return `${seconds / 60} dk`;
}

function formatMessageTime(value: number): string {
  const millis = value < 20_000_000_000 ? value * 1000 : value;
  return new Date(millis).toLocaleTimeString('tr-TR', {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

function summarizeMessage(message: MeshIncomingMessage): string {
  if (message.type === 3) {
    return statusFlagLabel(message.flags);
  }
  return messageTypeLabel(message.type);
}

function mergeMessages(
  current: MeshIncomingMessage[],
  incoming: MeshIncomingMessage[]
): MeshIncomingMessage[] {
  const byId = new Map<string, MeshIncomingMessage>();
  [...current, ...incoming].forEach((message) => {
    byId.set(message.messageId, message);
  });
  return Array.from(byId.values())
    .sort((left, right) => {
      const leftTime = left.receivedAt || left.createdAt;
      const rightTime = right.receivedAt || right.createdAt;
      return rightTime - leftTime;
    })
    .slice(0, 50);
}

function deviceStageLabel(stage: DeviceStage): string {
  switch (stage) {
    case 'seen':
      return 'Goruldu';
    case 'connecting':
      return 'Baglaniyor';
    case 'connected':
      return 'Baglandi';
    case 'disconnected':
      return 'Ayrildi';
    case 'data':
      return 'Veri alindi';
    case 'timeout':
      return 'Zaman asimi';
    case 'error':
      return 'Hata';
  }
}

function deviceDirectionLabel(direction: DeviceDirection): string {
  switch (direction) {
    case 'scan':
      return 'tarama';
    case 'client':
      return 'istemci';
    case 'server':
      return 'sunucu';
    case 'data':
      return 'veri';
  }
}

function parseDeviceEvent(event: MeshLogEvent): Omit<MeshPeerDevice, 'lastSeen'> | null {
  const addressPattern = '([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})';
  const discovered = event.message.match(new RegExp(`BLE device discovered ${addressPattern} rssi=(-?\\d+)`));
  if (discovered) {
    return {
      address: discovered[1].toUpperCase(),
      direction: 'scan',
      lastEvent: event.message,
      rssi: Number(discovered[2]),
      stage: 'seen',
    };
  }

  const patterns: Array<{
    direction: DeviceDirection;
    pattern: RegExp;
    stage: DeviceStage;
  }> = [
    { pattern: new RegExp(`Connecting to ${addressPattern}`), stage: 'connecting', direction: 'client' },
    { pattern: new RegExp(`Connected to ${addressPattern}`), stage: 'connected', direction: 'client' },
    { pattern: new RegExp(`Disconnected from ${addressPattern}`), stage: 'disconnected', direction: 'client' },
    { pattern: new RegExp(`Peer sync timeout for ${addressPattern}`), stage: 'timeout', direction: 'client' },
    { pattern: new RegExp(`GATT server peer connected ${addressPattern}`), stage: 'connected', direction: 'server' },
    { pattern: new RegExp(`GATT server peer disconnected ${addressPattern}`), stage: 'disconnected', direction: 'server' },
    { pattern: new RegExp(`DATA accepted .* from ${addressPattern}`), stage: 'data', direction: 'data' },
    { pattern: new RegExp(`DATA (?:decode failed|rejected|expired) .* from ${addressPattern}`), stage: 'error', direction: 'data' },
    { pattern: new RegExp(`DATA duplicate .* from ${addressPattern}`), stage: 'data', direction: 'data' },
    { pattern: new RegExp(`Characteristic (?:read|write) .* (?:from|for) ${addressPattern}`), stage: 'connected', direction: 'client' },
  ];

  for (const item of patterns) {
    const match = event.message.match(item.pattern);
    if (match) {
      return {
        address: match[1].toUpperCase(),
        direction: item.direction,
        lastEvent: event.message,
        stage: item.stage,
      };
    }
  }

  return null;
}

function upsertDevice(
  current: MeshPeerDevice[],
  event: Omit<MeshPeerDevice, 'lastSeen'>,
  timestamp: number
): MeshPeerDevice[] {
  const existing = current.find((device) => device.address === event.address);
  const nextDevice: MeshPeerDevice = {
    ...existing,
    ...event,
    rssi: event.rssi ?? existing?.rssi,
    lastSeen: timestamp,
  };
  return [nextDevice, ...current.filter((device) => device.address !== event.address)].slice(0, 12);
}

export default function App() {
  const [nodeId, setNodeId] = useState<string | null>(null);
  const [status, setStatus] = useState<MeshStatus>(initialStatus);
  const [payload, setPayload] = useState('Acil Ağ demosundan merhaba');
  const [messageType, setMessageType] = useState<MeshMessageType>(1);
  const [statusFlag, setStatusFlag] = useState<MeshStatusFlag>(1);
  const [autoStart, setAutoStart] = useState(true);
  const [showDebug, setShowDebug] = useState(true);
  const [settingsVisible, setSettingsVisible] = useState(false);
  const [pendingAction, setPendingAction] = useState(false);
  const [messages, setMessages] = useState<MeshIncomingMessage[]>([]);
  const [logs, setLogs] = useState<MeshLogEvent[]>([]);
  const [lastMessage, setLastMessage] = useState<MeshIncomingMessage | null>(null);
  const [devices, setDevices] = useState<MeshPeerDevice[]>([]);

  const selectedPolicy = MESSAGE_POLICIES[messageType];
  const activeDevice = useMemo(
    () =>
      devices.find((device) =>
        device.stage === 'connected' || device.stage === 'connecting' || device.stage === 'data'
      ),
    [devices]
  );
  const rawStatus = useMemo(() => JSON.stringify(status, null, 2), [status]);
  const rawMessage = useMemo(
    () => (lastMessage ? JSON.stringify(lastMessage, null, 2) : 'Henüz mesaj yok'),
    [lastMessage]
  );

  function appendLog(level: MeshLogEvent['level'], message: string): void {
    setLogs((current) => [
      {
        level,
        message,
        timestamp: Date.now(),
      },
      ...current,
    ].slice(0, 40));
  }

  useEffect(() => {
    void refreshStatus();
    void getOrCreateNodeId().then(setNodeId).catch(handleError);

    const removeMessageListener = addMessageListener((message) => {
      setLastMessage(message);
      setMessages((current) => mergeMessages(current, [message]));
    });
    const removeStatusListener = addStatusListener((nextStatus) => {
      setStatus(nextStatus);
      setNodeId(nextStatus.nodeId);
    });
    const removeLogListener = addLogListener((event) => {
      setLogs((current) => [event, ...current].slice(0, 40));
      const deviceEvent = parseDeviceEvent(event);
      if (deviceEvent) {
        setDevices((current) => upsertDevice(current, deviceEvent, event.timestamp));
      }
      if (
        event.message === 'Scanning started' ||
        event.message === 'Scanning stopped' ||
        event.message === 'Advertising started' ||
        event.message === 'Advertising stopped'
      ) {
        void refreshStatus();
      }
    });
    const statusRefreshTimer = setInterval(() => {
      void refreshStatus();
    }, 1500);

    if (autoStart) {
      void runAction('Otomatik alici baslatma', bootMesh);
    }

    return () => {
      clearInterval(statusRefreshTimer);
      removeMessageListener();
      removeStatusListener();
      removeLogListener();
    };
  }, []);

  async function refreshStatus(): Promise<void> {
    const [currentNodeId, currentStatus, storedMessages] = await Promise.all([
      getOrCreateNodeId(),
      getStatus(),
      getStoredMessages(),
    ]);
    setNodeId(currentNodeId);
    setStatus(currentStatus);
    if (storedMessages.length > 0) {
      setMessages((current) => mergeMessages(current, storedMessages));
      setLastMessage((current) => current ?? storedMessages[0]);
    }
  }

  function handleError(error: unknown): void {
    const message = error instanceof Error ? error.message : 'Bilinmeyen hata';
    appendLog('error', message);
  }

  async function requestPermissions(): Promise<boolean> {
    if (Platform.OS !== 'android') {
      appendLog('debug', 'İzin kontrolü atlandı: Android değil');
      return true;
    }
    const permissions = await getRequiredPermissions();
    appendLog('debug', `İstenen izinler: ${permissions.join(', ')}`);
    const missingPermissions: Permission[] = [];

    for (const permission of permissions as Permission[]) {
      const granted = await PermissionsAndroid.check(permission);
      if (!granted) {
        missingPermissions.push(permission);
      }
    }

    if (missingPermissions.length === 0) {
      appendLog('info', 'Gerekli izinler zaten verilmiş');
      return true;
    }

    appendLog('info', `Eksik izinler isteniyor: ${missingPermissions.join(', ')}`);
    const result = await PermissionsAndroid.requestMultiple(missingPermissions);
    const deniedPermissions = missingPermissions.filter(
      (permission) => result[permission] !== PermissionsAndroid.RESULTS.GRANTED
    );

    if (deniedPermissions.length > 0) {
      throw new Error(`Eksik izin: ${deniedPermissions.join(', ')}`);
    }

    appendLog('info', 'Gerekli izinler verildi');
    return true;
  }

  async function runAction(label: string, action: () => Promise<unknown>): Promise<void> {
    setPendingAction(true);
    appendLog('debug', `${label} başladı`);
    try {
      await action();
      await refreshStatus();
      appendLog('info', `${label} tamamlandı`);
    } catch (error) {
      handleError(error);
    } finally {
      setPendingAction(false);
    }
  }

  async function bootMesh(): Promise<void> {
    await requestPermissions();
    await setPowerMode(DEMO_POWER_MODE);
    appendLog('info', `setPowerMode(${DEMO_POWER_MODE}) cagrildi`);
    await start();
    appendLog('info', 'start() çağrıldı');
  }

  async function sendCurrentMessage(): Promise<void> {
    await requestPermissions();
    if (!status.isRunning) {
      await setPowerMode(DEMO_POWER_MODE);
      await start();
      appendLog('info', 'Mesaj öncesi start() çağrıldı');
    }
    const outgoing = await sendMessage({
      type: messageType,
      payload,
      flags: messageType === 3 ? statusFlag : 0,
    });
    appendLog('info', `sendMessage() tamamlandı: ${outgoing.messageId}`);
    setLastMessage(outgoing);
    setMessages((current) => mergeMessages(current, [outgoing]));
  }

  async function clearInventoryForDemo(): Promise<void> {
    await clearAllLocalStateForDebug();
    setMessages([]);
    setLastMessage(null);
    appendLog('info', 'Lokal envanter ve mesaj listesi temizlendi');
  }

  function applyStatusFlag(nextFlag: MeshStatusFlag): void {
    setStatusFlag(nextFlag);
    if (messageType === 3) {
      const nextPayload = STATUS_FLAGS.find((item) => item.value === nextFlag)?.payload;
      if (nextPayload) {
        setPayload(nextPayload);
      }
    }
  }

  function applyMessageType(nextType: MeshMessageType): void {
    setMessageType(nextType);
    if (nextType === 3) {
      const nextPayload = STATUS_FLAGS.find((item) => item.value === statusFlag)?.payload;
      if (nextPayload) {
        setPayload(nextPayload);
      }
    }
  }

  function toggleAutoStart(nextValue: boolean): void {
    setAutoStart(nextValue);
    if (nextValue && !status.isRunning) {
      void runAction('Auto-start', bootMesh);
    }
  }

  return (
    <SafeAreaView style={styles.safeArea}>
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <View style={styles.header}>
          <View style={styles.headerText}>
            <Text style={styles.title}>Acil Ağ demosu</Text>
            <Text style={styles.subtitle}>
              Sunucusuz BLE mesh yayın denemesi
            </Text>
          </View>
          <Pressable
            accessibilityRole="button"
            onPress={() => setSettingsVisible(true)}
            style={styles.iconButton}
          >
            <Text style={styles.iconButtonText}>Ayarlar</Text>
          </Pressable>
        </View>

        <View style={styles.statusStrip}>
          <Metric label="Aktif envanter" value={String(status.activeInventoryCount)} />
          <Metric label="Eş" value={String(status.nearbyPeerCount)} />
          <Metric label="Çalışma" value={status.isRunning ? 'Açık' : 'Kapalı'} />
          <Metric label="Tarama" value={status.isScanning ? 'Açık' : 'Kapalı'} />
          <Metric label="Yayın" value={status.isAdvertising ? 'Açık' : 'Kapalı'} />
        </View>
        <Pressable
          accessibilityRole="button"
          disabled={pendingAction}
          onPress={() => void runAction('Envanteri temizle', clearInventoryForDemo)}
          style={({ pressed }) => [
            styles.inventoryClearButton,
            pendingAction && styles.disabledButton,
            pressed && styles.pressedButton,
          ]}
        >
          <Text style={styles.inventoryClearButtonText}>Envanteri temizle</Text>
        </Pressable>

        <View style={styles.nodePanel}>
          <Text style={styles.sectionLabel}>Node</Text>
          <Text style={styles.nodeId}>{nodeId ?? status.nodeId ?? '-'}</Text>
          <Text style={styles.smallMeta}>
            Öncelikli mesaj: {status.hasPriorityMessage ? 'var' : 'yok'}
          </Text>
        </View>

        <View style={styles.section}>
          <View style={styles.sectionHeader}>
            <Text style={styles.sectionLabel}>Cihazlar</Text>
            <Text style={styles.smallMeta}>
              Aktif: {activeDevice ? activeDevice.address : '-'}
            </Text>
          </View>
          {devices.length === 0 ? (
            <Text style={styles.emptyText}>Henüz cihaz görülmedi.</Text>
          ) : (
            devices.map((device) => (
              <View key={device.address} style={styles.deviceCard}>
                <View style={styles.deviceTopRow}>
                  <Text style={styles.deviceAddress}>{device.address}</Text>
                  <Text style={styles.deviceBadge}>{deviceStageLabel(device.stage)}</Text>
                </View>
                <View style={styles.metaGrid}>
                  <Text style={styles.meta}>{deviceDirectionLabel(device.direction)}</Text>
                  {device.rssi == null ? null : <Text style={styles.meta}>RSSI {device.rssi}</Text>}
                  <Text style={styles.meta}>{formatMessageTime(device.lastSeen)}</Text>
                </View>
                <Text style={styles.deviceEvent} numberOfLines={2}>
                  {device.lastEvent}
                </Text>
              </View>
            ))
          )}
        </View>

        <View style={styles.composer}>
          <View style={styles.composerHeader}>
            <Text style={styles.sectionLabel}>Mesaj yayınla</Text>
            <Text style={styles.smallMeta}>
              {messageTypeLabel(messageType)} · max {selectedPolicy.maxPayloadBytes} byte
            </Text>
          </View>
          <TextInput
            multiline
            onChangeText={setPayload}
            placeholder="Mesaj yaz"
            placeholderTextColor="#7b8790"
            style={styles.input}
            value={payload}
          />
          <Pressable
            accessibilityRole="button"
            disabled={pendingAction || payload.trim().length === 0}
            onPress={() => void runAction('Mesaj yayınla', sendCurrentMessage)}
            style={({ pressed }) => [
              styles.primaryButton,
              (pendingAction || payload.trim().length === 0) && styles.disabledButton,
              pressed && styles.pressedButton,
            ]}
          >
            <Text style={styles.primaryButtonText}>
              {pendingAction ? 'İşleniyor' : 'Yayınla'}
            </Text>
          </Pressable>
        </View>

        <View style={styles.section}>
          <Text style={styles.sectionLabel}>Mesajlar</Text>
          {messages.length === 0 ? (
            <Text style={styles.emptyText}>Henüz alınan veya gönderilen mesaj yok.</Text>
          ) : (
            messages.map((message) => (
              <View key={message.messageId} style={styles.messageCard}>
                <View style={styles.messageHeader}>
                  <Text style={styles.messageTitle}>{summarizeMessage(message)}</Text>
                  <Text style={styles.messageTime}>{formatMessageTime(message.receivedAt)}</Text>
                </View>
                <Text style={styles.messageBody}>{message.payload || '(boş payload)'}</Text>
                <View style={styles.metaGrid}>
                  <Text style={styles.meta}>hop {message.hopCount}</Text>
                  <Text style={styles.meta}>type {message.type}</Text>
                  <Text style={styles.meta}>flags {message.flags}</Text>
                </View>
                <Text style={styles.messageId}>id {message.messageId}</Text>
                <Text style={styles.messageId}>origin {message.originNodeId}</Text>
              </View>
            ))
          )}
        </View>

        {showDebug ? (
          <View style={styles.section}>
            <Text style={styles.sectionLabel}>Debug / ham veri</Text>
            <RawBlock title="Son status" value={rawStatus} />
            <RawBlock title="Son mesaj" value={rawMessage} />
            <View style={styles.rawBlock}>
              <Text style={styles.rawTitle}>Loglar</Text>
              {logs.length === 0 ? (
                <Text style={styles.emptyText}>Log yok.</Text>
              ) : (
                logs.map((log, index) => (
                  <Text key={`${log.timestamp}-${index}`} style={styles.logLine}>
                    [{log.level}] {log.message}
                  </Text>
                ))
              )}
            </View>
          </View>
        ) : null}
      </ScrollView>

      <Modal
        animationType="slide"
        onRequestClose={() => setSettingsVisible(false)}
        transparent
        visible={settingsVisible}
      >
        <View style={styles.modalBackdrop}>
          <View style={styles.modalPanel}>
            <View style={styles.modalHeader}>
              <Text style={styles.modalTitle}>Ayarlar</Text>
              <Pressable onPress={() => setSettingsVisible(false)} style={styles.closeButton}>
                <Text style={styles.closeButtonText}>Kapat</Text>
              </Pressable>
            </View>

            <ScrollView contentContainerStyle={styles.modalContent}>
              <Text style={styles.sectionLabel}>Mesaj tipi</Text>
              <SegmentedControl
                items={MESSAGE_TYPES}
                selectedValue={messageType}
                onChange={applyMessageType}
              />

              {messageType === 3 ? (
                <>
                  <Text style={styles.sectionLabel}>Durum bayrağı</Text>
                  <SegmentedControl
                    items={STATUS_FLAGS}
                    selectedValue={statusFlag}
                    onChange={applyStatusFlag}
                  />
                </>
              ) : null}

              <View style={styles.switchRow}>
                <View>
                  <Text style={styles.switchTitle}>Auto-start</Text>
                  <Text style={styles.switchSubtitle}>Açınca izinleri ister ve ağı başlatır.</Text>
                </View>
                <Switch value={autoStart} onValueChange={toggleAutoStart} />
              </View>

              <View style={styles.switchRow}>
                <View>
                  <Text style={styles.switchTitle}>Debug paneli</Text>
                  <Text style={styles.switchSubtitle}>Ham status, mesaj JSON ve logları gösterir.</Text>
                </View>
                <Switch value={showDebug} onValueChange={setShowDebug} />
              </View>

              <View style={styles.policyPanel}>
                <Text style={styles.sectionLabel}>Read-only policy</Text>
                <PolicyRow label="TTL" value={formatPolicyTtl(selectedPolicy.ttlSeconds)} />
                <PolicyRow label="maxHop" value={String(selectedPolicy.maxHop)} />
                <PolicyRow label="fanoutLimit" value={String(selectedPolicy.fanoutLimit)} />
                <PolicyRow label="maxPayloadBytes" value={String(selectedPolicy.maxPayloadBytes)} />
              </View>

              <View style={styles.actionGrid}>
                <SecondaryButton
                  label="İzin iste"
                  onPress={() => void runAction('İzin iste', requestPermissions)}
                />
                <SecondaryButton
                  label="Ağı başlat"
                  onPress={() => void runAction('Ağı başlat', bootMesh)}
                />
                <SecondaryButton label="Durdur" onPress={() => void runAction('Durdur', stop)} />
                <SecondaryButton
                  label="Durum yenile"
                  onPress={() => void runAction('Durum yenile', refreshStatus)}
                />
                <SecondaryButton
                  label="Süresi dolanları temizle"
                  onPress={() => void runAction('Süresi dolanları temizle', clearExpired)}
                />
                <SecondaryButton
                  label="Envanteri temizle"
                  onPress={() => void runAction('Envanteri temizle', clearInventoryForDemo)}
                  tone="danger"
                />
              </View>
            </ScrollView>
          </View>
        </View>
      </Modal>
    </SafeAreaView>
  );
}

function Metric(props: { label: string; value: string }) {
  return (
    <View style={styles.metric}>
      <Text style={styles.metricValue}>{props.value}</Text>
      <Text style={styles.metricLabel}>{props.label}</Text>
    </View>
  );
}

function RawBlock(props: { title: string; value: string }) {
  return (
    <View style={styles.rawBlock}>
      <Text style={styles.rawTitle}>{props.title}</Text>
      <Text selectable style={styles.rawText}>
        {props.value}
      </Text>
    </View>
  );
}

function PolicyRow(props: { label: string; value: string }) {
  return (
    <View style={styles.policyRow}>
      <Text style={styles.policyLabel}>{props.label}</Text>
      <Text style={styles.policyValue}>{props.value}</Text>
    </View>
  );
}

function SecondaryButton(props: {
  label: string;
  onPress: () => void;
  tone?: 'default' | 'danger';
}) {
  return (
    <Pressable
      accessibilityRole="button"
      onPress={props.onPress}
      style={({ pressed }) => [
        styles.secondaryButton,
        props.tone === 'danger' && styles.dangerButton,
        pressed && styles.pressedButton,
      ]}
    >
      <Text style={styles.secondaryButtonText}>{props.label}</Text>
    </Pressable>
  );
}

function SegmentedControl<T extends number>(props: {
  items: Array<{ label: string; value: T }>;
  selectedValue: T;
  onChange: (value: T) => void;
}) {
  return (
    <View style={styles.segmented}>
      {props.items.map((item) => {
        const selected = item.value === props.selectedValue;
        return (
          <Pressable
            accessibilityRole="button"
            key={item.value}
            onPress={() => props.onChange(item.value)}
            style={[styles.segment, selected && styles.segmentSelected]}
          >
            <Text style={[styles.segmentText, selected && styles.segmentTextSelected]}>
              {item.label}
            </Text>
          </Pressable>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: '#eef2f1',
  },
  content: {
    padding: 16,
    gap: 16,
  },
  header: {
    alignItems: 'center',
    flexDirection: 'row',
    justifyContent: 'space-between',
    gap: 12,
  },
  headerText: {
    flex: 1,
    gap: 4,
  },
  title: {
    color: '#16211f',
    fontSize: 28,
    fontWeight: '800',
  },
  subtitle: {
    color: '#5f6d68',
    fontSize: 14,
  },
  iconButton: {
    backgroundColor: '#1d635b',
    borderRadius: 8,
    paddingHorizontal: 14,
    paddingVertical: 10,
  },
  iconButtonText: {
    color: '#ffffff',
    fontWeight: '700',
  },
  statusStrip: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
  },
  metric: {
    backgroundColor: '#ffffff',
    borderColor: '#d2dcda',
    borderRadius: 8,
    borderWidth: 1,
    flexGrow: 1,
    minWidth: 132,
    padding: 12,
  },
  metricValue: {
    color: '#183532',
    fontSize: 21,
    fontWeight: '800',
  },
  metricLabel: {
    color: '#64736f',
    fontSize: 12,
    marginTop: 2,
  },
  nodePanel: {
    backgroundColor: '#ffffff',
    borderColor: '#d2dcda',
    borderRadius: 8,
    borderWidth: 1,
    gap: 6,
    padding: 14,
  },
  section: {
    gap: 10,
  },
  sectionHeader: {
    alignItems: 'center',
    flexDirection: 'row',
    gap: 12,
    justifyContent: 'space-between',
  },
  sectionLabel: {
    color: '#263734',
    fontSize: 15,
    fontWeight: '800',
  },
  nodeId: {
    color: '#40514d',
    fontFamily: Platform.select({ ios: 'Menlo', android: 'monospace', default: 'monospace' }),
    fontSize: 12,
  },
  smallMeta: {
    color: '#6b7975',
    fontSize: 12,
  },
  composer: {
    backgroundColor: '#ffffff',
    borderColor: '#d2dcda',
    borderRadius: 8,
    borderWidth: 1,
    gap: 12,
    padding: 14,
  },
  composerHeader: {
    alignItems: 'center',
    flexDirection: 'row',
    justifyContent: 'space-between',
    gap: 12,
  },
  input: {
    backgroundColor: '#f8faf9',
    borderColor: '#bfcbc8',
    borderRadius: 8,
    borderWidth: 1,
    color: '#16211f',
    minHeight: 86,
    paddingHorizontal: 12,
    paddingVertical: 10,
    textAlignVertical: 'top',
  },
  primaryButton: {
    alignItems: 'center',
    backgroundColor: '#d94336',
    borderRadius: 8,
    paddingVertical: 13,
  },
  primaryButtonText: {
    color: '#ffffff',
    fontSize: 16,
    fontWeight: '800',
  },
  disabledButton: {
    opacity: 0.55,
  },
  pressedButton: {
    opacity: 0.82,
  },
  inventoryClearButton: {
    alignItems: 'center',
    backgroundColor: '#9f392f',
    borderRadius: 8,
    paddingVertical: 11,
  },
  inventoryClearButtonText: {
    color: '#ffffff',
    fontWeight: '800',
  },
  emptyText: {
    color: '#667570',
    fontSize: 13,
  },
  deviceCard: {
    backgroundColor: '#ffffff',
    borderColor: '#d2dcda',
    borderRadius: 8,
    borderWidth: 1,
    gap: 8,
    padding: 12,
  },
  deviceTopRow: {
    alignItems: 'center',
    flexDirection: 'row',
    gap: 10,
    justifyContent: 'space-between',
  },
  deviceAddress: {
    color: '#16211f',
    flexShrink: 1,
    fontFamily: Platform.select({ ios: 'Menlo', android: 'monospace', default: 'monospace' }),
    fontSize: 14,
    fontWeight: '800',
  },
  deviceBadge: {
    backgroundColor: '#dcefeb',
    borderRadius: 6,
    color: '#1d635b',
    fontSize: 12,
    fontWeight: '800',
    paddingHorizontal: 8,
    paddingVertical: 4,
  },
  deviceEvent: {
    color: '#667570',
    fontFamily: Platform.select({ ios: 'Menlo', android: 'monospace', default: 'monospace' }),
    fontSize: 11,
    lineHeight: 15,
  },
  messageCard: {
    backgroundColor: '#ffffff',
    borderColor: '#d2dcda',
    borderRadius: 8,
    borderWidth: 1,
    gap: 8,
    padding: 12,
  },
  messageHeader: {
    alignItems: 'center',
    flexDirection: 'row',
    justifyContent: 'space-between',
    gap: 10,
  },
  messageTitle: {
    color: '#16211f',
    fontSize: 16,
    fontWeight: '800',
  },
  messageTime: {
    color: '#6b7975',
    fontSize: 12,
  },
  messageBody: {
    color: '#263734',
    fontSize: 15,
    lineHeight: 21,
  },
  metaGrid: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
  },
  meta: {
    backgroundColor: '#edf3f1',
    borderRadius: 6,
    color: '#40514d',
    fontSize: 12,
    paddingHorizontal: 8,
    paddingVertical: 4,
  },
  messageId: {
    color: '#72807b',
    fontFamily: Platform.select({ ios: 'Menlo', android: 'monospace', default: 'monospace' }),
    fontSize: 11,
  },
  rawBlock: {
    backgroundColor: '#17211f',
    borderRadius: 8,
    gap: 8,
    padding: 12,
  },
  rawTitle: {
    color: '#d7e7e2',
    fontSize: 13,
    fontWeight: '800',
  },
  rawText: {
    color: '#edf7f4',
    fontFamily: Platform.select({ ios: 'Menlo', android: 'monospace', default: 'monospace' }),
    fontSize: 11,
    lineHeight: 16,
  },
  logLine: {
    color: '#edf7f4',
    fontFamily: Platform.select({ ios: 'Menlo', android: 'monospace', default: 'monospace' }),
    fontSize: 11,
    lineHeight: 16,
  },
  modalBackdrop: {
    backgroundColor: 'rgba(10, 18, 16, 0.45)',
    flex: 1,
    justifyContent: 'flex-end',
  },
  modalPanel: {
    backgroundColor: '#f8fbfa',
    borderTopLeftRadius: 16,
    borderTopRightRadius: 16,
    maxHeight: '88%',
    paddingTop: 14,
  },
  modalHeader: {
    alignItems: 'center',
    flexDirection: 'row',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
    paddingBottom: 10,
  },
  modalTitle: {
    color: '#16211f',
    fontSize: 22,
    fontWeight: '800',
  },
  closeButton: {
    backgroundColor: '#e5ecea',
    borderRadius: 8,
    paddingHorizontal: 12,
    paddingVertical: 8,
  },
  closeButtonText: {
    color: '#263734',
    fontWeight: '700',
  },
  modalContent: {
    gap: 14,
    padding: 16,
    paddingBottom: 32,
  },
  segmented: {
    backgroundColor: '#e5ecea',
    borderRadius: 8,
    flexDirection: 'row',
    gap: 4,
    padding: 4,
  },
  segment: {
    alignItems: 'center',
    borderRadius: 6,
    flex: 1,
    minHeight: 38,
    justifyContent: 'center',
    paddingHorizontal: 8,
  },
  segmentSelected: {
    backgroundColor: '#ffffff',
  },
  segmentText: {
    color: '#52615d',
    fontSize: 13,
    fontWeight: '700',
    textAlign: 'center',
  },
  segmentTextSelected: {
    color: '#183532',
  },
  switchRow: {
    alignItems: 'center',
    backgroundColor: '#ffffff',
    borderColor: '#d2dcda',
    borderRadius: 8,
    borderWidth: 1,
    flexDirection: 'row',
    justifyContent: 'space-between',
    gap: 12,
    padding: 12,
  },
  switchTitle: {
    color: '#263734',
    fontSize: 15,
    fontWeight: '800',
  },
  switchSubtitle: {
    color: '#6b7975',
    flexShrink: 1,
    fontSize: 12,
    marginTop: 2,
    maxWidth: 240,
  },
  policyPanel: {
    backgroundColor: '#ffffff',
    borderColor: '#d2dcda',
    borderRadius: 8,
    borderWidth: 1,
    gap: 8,
    padding: 12,
  },
  policyRow: {
    alignItems: 'center',
    flexDirection: 'row',
    justifyContent: 'space-between',
  },
  policyLabel: {
    color: '#64736f',
    fontSize: 13,
  },
  policyValue: {
    color: '#263734',
    fontSize: 13,
    fontWeight: '800',
  },
  actionGrid: {
    gap: 8,
  },
  secondaryButton: {
    alignItems: 'center',
    backgroundColor: '#1d635b',
    borderRadius: 8,
    paddingVertical: 12,
  },
  dangerButton: {
    backgroundColor: '#9f392f',
  },
  secondaryButtonText: {
    color: '#ffffff',
    fontWeight: '800',
  },
});
