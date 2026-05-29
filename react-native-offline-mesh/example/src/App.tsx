import { useEffect, useState } from 'react';
import {
  PermissionsAndroid,
  Platform,
  Pressable,
  SafeAreaView,
  ScrollView,
  StyleSheet,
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
  getStatus,
  sendNormalMessage,
  sendPriorityMessage,
  sendStatusMessage,
  setPowerMode,
  start,
  stop,
  type MeshIncomingMessage,
  type MeshLogEvent,
  type MeshPowerMode,
  type MeshStatus,
} from '@offline-mesh/react-native';

const initialStatus: MeshStatus = {
  isRunning: false,
  isScanning: false,
  isAdvertising: false,
  nodeId: null,
  activeInventoryCount: 0,
  hasPriorityMessage: false,
  powerMode: 'balanced',
  nearbyPeerCount: 0,
};

function messageTitle(message: MeshIncomingMessage): string {
  if (message.type === 1) {
    return 'Normal Mesaj';
  }
  if (message.type === 2) {
    return 'Öncelikli Mesaj';
  }
  if (message.flags === 1) {
    return 'Güvendeyim';
  }
  if (message.flags === 2) {
    return 'Yardım Edebilirim';
  }
  return 'Tıbbi Yardım Gerekli';
}

function powerModeLabel(mode: MeshPowerMode): string {
  if (mode === 'lowPower') {
    return 'Düşük Güç';
  }
  if (mode === 'lowLatency') {
    return 'Hızlı Tarama';
  }
  return 'Dengeli';
}

export default function App() {
  const [nodeId, setNodeId] = useState<string | null>(null);
  const [status, setStatus] = useState<MeshStatus>(initialStatus);
  const [normalPayload, setNormalPayload] = useState('Merhaba mesh');
  const [priorityPayload, setPriorityPayload] = useState('Acil yardım gerekiyor');
  const [messages, setMessages] = useState<MeshIncomingMessage[]>([]);
  const [logs, setLogs] = useState<MeshLogEvent[]>([]);

  useEffect(() => {
    void refreshStatus();
    void getOrCreateNodeId().then(setNodeId).catch(handleError);

    const removeMessageListener = addMessageListener((message) => {
      upsertMessage(message);
    });
    const removeStatusListener = addStatusListener(setStatus);
    const removeLogListener = addLogListener((event) => {
      setLogs((current) => [event, ...current].slice(0, 30));
    });

    return () => {
      removeMessageListener();
      removeStatusListener();
      removeLogListener();
    };
  }, []);

  async function refreshStatus(): Promise<void> {
    const [currentNodeId, currentStatus] = await Promise.all([getOrCreateNodeId(), getStatus()]);
    setNodeId(currentNodeId);
    setStatus(currentStatus);
  }

  function handleError(error: unknown): void {
    const message = error instanceof Error ? error.message : 'Bilinmeyen hata';
    setLogs((current) => [
      {
        level: 'error' as const,
        message,
        timestamp: Date.now(),
      },
      ...current,
    ].slice(0, 30));
  }

  async function askPermissions(): Promise<void> {
    try {
      if (Platform.OS !== 'android') {
        return;
      }
      const permissions = await getRequiredPermissions();
      await PermissionsAndroid.requestMultiple(permissions as Permission[]);
      await refreshStatus();
    } catch (error) {
      handleError(error);
    }
  }

  async function runAction(action: () => Promise<unknown>): Promise<void> {
    try {
      const result = await action();
      if (isMeshIncomingMessage(result)) {
        upsertMessage(result);
      }
      await refreshStatus();
    } catch (error) {
      handleError(error);
    }
  }

  function upsertMessage(message: MeshIncomingMessage): void {
    setMessages((current) => [message, ...current.filter((item) => item.messageId !== message.messageId)]);
  }

  function isMeshIncomingMessage(value: unknown): value is MeshIncomingMessage {
    return (
      typeof value === 'object' &&
      value !== null &&
      'messageId' in value &&
      'originNodeId' in value &&
      'payload' in value
    );
  }

  return (
    <SafeAreaView style={styles.safeArea}>
      <ScrollView contentContainerStyle={styles.content}>
        <Text style={styles.title}>Offline Mesh Example</Text>

        <View style={styles.statusCard}>
          <Text style={styles.cardTitle}>Node</Text>
          <Text style={styles.code}>{nodeId ?? '-'}</Text>
          <Text style={styles.statusLine}>Çalışıyor: {status.isRunning ? 'Evet' : 'Hayır'}</Text>
          <Text style={styles.statusLine}>Tarama: {status.isScanning ? 'Açık' : 'Kapalı'}</Text>
          <Text style={styles.statusLine}>Yayın: {status.isAdvertising ? 'Açık' : 'Kapalı'}</Text>
          <Text style={styles.statusLine}>Aktif Envanter: {status.activeInventoryCount}</Text>
          <Text style={styles.statusLine}>Yakındaki Cihaz: {status.nearbyPeerCount}</Text>
          <Text style={styles.statusLine}>Öncelikli Mesaj Var: {status.hasPriorityMessage ? 'Evet' : 'Hayır'}</Text>
          <Text style={styles.statusLine}>Güç Modu: {powerModeLabel(status.powerMode)}</Text>
        </View>

        <View style={styles.inputGroup}>
          <TextInput
            value={normalPayload}
            onChangeText={setNormalPayload}
            placeholder="Normal mesaj"
            style={styles.input}
          />
          <TextInput
            value={priorityPayload}
            onChangeText={setPriorityPayload}
            placeholder="Öncelikli mesaj"
            style={styles.input}
          />
        </View>

        <View style={styles.buttonGrid}>
          <ActionButton label="İzinleri İste" onPress={() => void askPermissions()} />
          <ActionButton label="Ağı Başlat" onPress={() => void runAction(() => start())} />
          <ActionButton label="Durdur" onPress={() => void runAction(() => stop())} />
          <ActionButton label="Düşük Güç Modu" onPress={() => void runAction(() => setPowerMode('lowPower'))} />
          <ActionButton label="Dengeli Mod" onPress={() => void runAction(() => setPowerMode('balanced'))} />
          <ActionButton label="Hızlı Tarama Modu" onPress={() => void runAction(() => setPowerMode('lowLatency'))} />
          <ActionButton
            label="Normal Mesaj Gönder"
            onPress={() => void runAction(() => sendNormalMessage(normalPayload))}
          />
          <ActionButton
            label="Öncelikli Mesaj Gönder"
            onPress={() => void runAction(() => sendPriorityMessage(priorityPayload))}
          />
          <ActionButton
            label="Güvendeyim"
            onPress={() => void runAction(() => sendStatusMessage(1, 'Güvendeyim'))}
          />
          <ActionButton
            label="Yardım Edebilirim"
            onPress={() => void runAction(() => sendStatusMessage(2, 'Yardım Edebilirim'))}
          />
          <ActionButton
            label="Tıbbi Yardım Gerekli"
            onPress={() => void runAction(() => sendStatusMessage(3, 'Tıbbi Yardım Gerekli'))}
          />
          <ActionButton
            label="Süresi Dolanları Temizle"
            onPress={() => void runAction(() => clearExpired())}
          />
          <ActionButton
            label="Debug Temizle"
            onPress={() => void runAction(() => clearAllLocalStateForDebug())}
          />
        </View>

        <View style={styles.section}>
          <Text style={styles.cardTitle}>Mesajlar</Text>
          {messages.map((message) => (
            <View key={message.messageId} style={styles.messageCard}>
              <Text style={styles.messageTitle}>{messageTitle(message)}</Text>
              <Text style={styles.messageBody}>{message.payload || '(boş payload)'}</Text>
              <Text style={styles.meta}>ID: {message.messageId}</Text>
              <Text style={styles.meta}>Origin: {message.originNodeId}</Text>
            </View>
          ))}
        </View>

        <View style={styles.section}>
          <Text style={styles.cardTitle}>Loglar</Text>
          {logs.map((log, index) => (
            <Text key={`${log.timestamp}-${index}`} style={styles.logLine}>
              [{log.level}] {log.message}
            </Text>
          ))}
        </View>
      </ScrollView>
    </SafeAreaView>
  );
}

function ActionButton(props: { label: string; onPress: () => void }) {
  return (
    <Pressable onPress={props.onPress} style={styles.button}>
      <Text style={styles.buttonText}>{props.label}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: '#f3efe7',
  },
  content: {
    padding: 16,
    gap: 16,
  },
  title: {
    fontSize: 28,
    fontWeight: '700',
    color: '#1d2b36',
  },
  statusCard: {
    backgroundColor: '#fffaf2',
    borderRadius: 16,
    padding: 16,
    gap: 8,
    borderWidth: 1,
    borderColor: '#decfb9',
  },
  cardTitle: {
    fontSize: 18,
    fontWeight: '700',
    color: '#3a4a57',
  },
  code: {
    fontSize: 12,
    color: '#5b6972',
  },
  statusLine: {
    fontSize: 15,
    color: '#27343d',
  },
  inputGroup: {
    gap: 12,
  },
  input: {
    borderWidth: 1,
    borderColor: '#c7b69d',
    borderRadius: 12,
    backgroundColor: '#ffffff',
    paddingHorizontal: 12,
    paddingVertical: 10,
  },
  buttonGrid: {
    gap: 10,
  },
  button: {
    backgroundColor: '#1f6f78',
    paddingHorizontal: 14,
    paddingVertical: 12,
    borderRadius: 12,
  },
  buttonText: {
    color: '#ffffff',
    fontWeight: '600',
  },
  section: {
    gap: 10,
  },
  messageCard: {
    backgroundColor: '#ffffff',
    borderRadius: 12,
    padding: 12,
    borderWidth: 1,
    borderColor: '#d9cdb7',
    gap: 6,
  },
  messageTitle: {
    fontSize: 16,
    fontWeight: '700',
    color: '#1d2b36',
  },
  messageBody: {
    fontSize: 15,
    color: '#28343a',
  },
  meta: {
    fontSize: 11,
    color: '#697883',
  },
  logLine: {
    fontSize: 12,
    color: '#41505c',
  },
});
