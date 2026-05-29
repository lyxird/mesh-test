using System.Collections.Concurrent;
using System.Text;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Advertisement;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Storage.Streams;

var options = CliOptions.Parse(args);
Console.WriteLine("PC Mesh Helper - central mode");
Console.WriteLine($"Service: {MeshUuids.Service}");
Console.WriteLine($"Max messages: {(options.MaxMessages.HasValue ? options.MaxMessages.Value.ToString() : "all")}");

var address = options.Address;
if (address == null)
{
    address = await Scanner.FindFirstMeshDeviceAsync(options.ScanSeconds);
}

if (address == null)
{
    Console.WriteLine("No mesh advertiser found. Android app must be running and advertising active inventory.");
    return 2;
}

Console.WriteLine($"Target: {BluetoothAddress.Format(address.Value)}");
using var client = await MeshCentralClient.ConnectAsync(address.Value);
if (client == null)
{
    Console.WriteLine("Could not connect or discover required GATT service.");
    return 3;
}

var result = await client.SyncAsync(options.MaxMessages);
Console.WriteLine();
Console.WriteLine("Summary");
Console.WriteLine($"Inventory IDs: {result.InventoryCount}");
Console.WriteLine($"Requested: {result.RequestedCount}");
Console.WriteLine($"Accepted DATA: {result.AcceptedMessages.Count}");

foreach (var message in result.AcceptedMessages)
{
    Console.WriteLine(
        $"- {message.MessageId} type={message.MessageType} flags={message.Flags} frameHop={message.HopCount} receivedHop={message.ReceivedHopCount} payload=\"{message.PayloadText}\"");
}

return result.AcceptedMessages.Count > 0 ? 0 : 4;

internal sealed record CliOptions(ulong? Address, int? MaxMessages, int ScanSeconds)
{
    public static CliOptions Parse(string[] args)
    {
        ulong? address = null;
        int? maxMessages = null;
        var scanSeconds = 45;

        for (var i = 0; i < args.Length; i++)
        {
            switch (args[i])
            {
                case "--address" when i + 1 < args.Length:
                    address = BluetoothAddress.Parse(args[++i]);
                    break;
                case "--max" when i + 1 < args.Length && int.TryParse(args[++i], out var max):
                    maxMessages = Math.Max(max, 1);
                    break;
                case "--scan-seconds" when i + 1 < args.Length && int.TryParse(args[++i], out var seconds):
                    scanSeconds = Math.Clamp(seconds, 5, 300);
                    break;
            }
        }

        return new CliOptions(address, maxMessages, scanSeconds);
    }
}

internal static class Scanner
{
    public static async Task<ulong?> FindFirstMeshDeviceAsync(int scanSeconds)
    {
        var seen = new ConcurrentDictionary<ulong, byte>();
        var tcs = new TaskCompletionSource<ulong>(TaskCreationOptions.RunContinuationsAsynchronously);
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(scanSeconds));
        using var registration = timeout.Token.Register(() => tcs.TrySetCanceled(timeout.Token));

        var watcher = new BluetoothLEAdvertisementWatcher
        {
            ScanningMode = BluetoothLEScanningMode.Active
        };

        watcher.Received += (_, eventArgs) =>
        {
            if (!eventArgs.Advertisement.ServiceUuids.Contains(MeshUuids.Service))
            {
                return;
            }

            if (seen.TryAdd(eventArgs.BluetoothAddress, 0))
            {
                Console.WriteLine(
                    $"Discovered {BluetoothAddress.Format(eventArgs.BluetoothAddress)} RSSI={eventArgs.RawSignalStrengthInDBm}");
            }

            tcs.TrySetResult(eventArgs.BluetoothAddress);
        };

        watcher.Stopped += (_, eventArgs) =>
        {
            if (eventArgs.Error != BluetoothError.Success)
            {
                Console.WriteLine($"Watcher stopped: {eventArgs.Error}");
            }
        };

        Console.WriteLine($"Scanning for {scanSeconds}s...");
        watcher.Start();
        try
        {
            return await tcs.Task;
        }
        catch (TaskCanceledException)
        {
            return null;
        }
        finally
        {
            watcher.Stop();
        }
    }
}

internal sealed class MeshCentralClient : IDisposable
{
    private static readonly byte[] PcNodeId = [0x50, 0x43, 0x4D, 0x45, 0x53, 0x48, 0x30, 0x31];

    private readonly BluetoothLEDevice device;
    private readonly GattDeviceService service;
    private readonly GattCharacteristic? inv;
    private readonly GattCharacteristic? invPage;
    private readonly GattCharacteristic? req;
    private readonly GattCharacteristic? reqBatch;
    private readonly GattCharacteristic data;
    private readonly GattCharacteristic ack;

    private MeshCentralClient(
        BluetoothLEDevice device,
        GattDeviceService service,
        GattCharacteristic? inv,
        GattCharacteristic? invPage,
        GattCharacteristic? req,
        GattCharacteristic? reqBatch,
        GattCharacteristic data,
        GattCharacteristic ack)
    {
        this.device = device;
        this.service = service;
        this.inv = inv;
        this.invPage = invPage;
        this.req = req;
        this.reqBatch = reqBatch;
        this.data = data;
        this.ack = ack;
    }

    public static async Task<MeshCentralClient?> ConnectAsync(ulong address)
    {
        Console.WriteLine("Connecting...");
        var device = await BluetoothLEDevice.FromBluetoothAddressAsync(address);
        if (device == null)
        {
            Console.WriteLine("BluetoothLEDevice.FromBluetoothAddressAsync returned null.");
            return null;
        }

        Console.WriteLine($"Device: {device.Name} [{BluetoothAddress.Format(address)}]");

        var serviceResult = await device.GetGattServicesForUuidAsync(MeshUuids.Service, BluetoothCacheMode.Uncached);
        if (serviceResult.Status != GattCommunicationStatus.Success || serviceResult.Services.Count == 0)
        {
            Console.WriteLine($"Service discovery failed: {serviceResult.Status} protocol={serviceResult.ProtocolError}");
            device.Dispose();
            return null;
        }

        var service = serviceResult.Services[0];
        var inv = await GetCharacteristicAsync(service, MeshUuids.Inv, required: false);
        var invPage = await GetCharacteristicAsync(service, MeshUuids.InvPage, required: false);
        var req = await GetCharacteristicAsync(service, MeshUuids.Req, required: false);
        var reqBatch = await GetCharacteristicAsync(service, MeshUuids.ReqBatch, required: false);
        var data = await GetCharacteristicAsync(service, MeshUuids.Data, required: true);
        var ack = await GetCharacteristicAsync(service, MeshUuids.Ack, required: true);

        if ((inv == null && invPage == null) || data == null || ack == null || (req == null && reqBatch == null))
        {
            Console.WriteLine("Required characteristic set is incomplete.");
            service.Dispose();
            device.Dispose();
            return null;
        }

        Console.WriteLine("GATT service ready.");
        return new MeshCentralClient(device, service, inv, invPage, req, reqBatch, data, ack);
    }

    public async Task<SyncResult> SyncAsync(int? maxMessages)
    {
        var inventory = await ReadInventoryAsync();
        Console.WriteLine($"Inventory IDs: {inventory.Count}");
        foreach (var item in inventory)
        {
            Console.WriteLine($"- INV {item.MessageId} type={item.MessageType} createdAt={item.CreatedAt}");
        }

        var ordered = inventory
            .OrderBy(item => item.MessageType == 2 ? 0 : item.MessageType == 3 ? 1 : 2)
            .ThenBy(item => item.CreatedAt);
        var selected = (maxMessages.HasValue ? ordered.Take(maxMessages.Value) : ordered)
            .Select(item => item.MessageId)
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToList();

        if (selected.Count == 0)
        {
            return new SyncResult(inventory.Count, 0, []);
        }

        var accepted = new List<DataFrame>();
        foreach (var batch in ChunkMessageIds(selected))
        {
            await RequestMessagesAsync(batch);
            foreach (var messageId in batch)
            {
                var frameBytes = await ReadFrameAsync(data, "DATA");
                var frame = MeshFrames.DecodeData(frameBytes);
                Console.WriteLine(
                    $"DATA {frame.MessageId} type={frame.MessageType} flags={frame.Flags} frameHop={frame.HopCount} receivedHop={frame.ReceivedHopCount} bytes={frame.Payload.Length}");

                accepted.Add(frame);
                await WriteAsync(ack, MeshFrames.EncodeAck(AckResult.New, frame.MessageId, PcNodeId), "ACK");
            }
        }

        return new SyncResult(inventory.Count, selected.Count, accepted);
    }

    private IReadOnlyList<IReadOnlyList<string>> ChunkMessageIds(IReadOnlyList<string> messageIds)
    {
        if (reqBatch == null)
        {
            return messageIds.Select(id => (IReadOnlyList<string>)new List<string> { id }).ToList();
        }

        return messageIds.Chunk(6).Select(chunk => (IReadOnlyList<string>)chunk.ToList()).ToList();
    }

    private async Task<List<InventoryItem>> ReadInventoryAsync()
    {
        if (invPage != null)
        {
            try
            {
                var frame = await ReadFrameAsync(invPage, "INV_PAGE");
                var page = MeshFrames.DecodeInventoryPage(frame);
                Console.WriteLine(
                    $"INV_PAGE cursor={page.Cursor} next={page.NextCursor} hasMore={page.HasMore} items={page.Items.Count}");
                return page.Items;
            }
            catch (Exception ex)
            {
                Console.WriteLine($"INV_PAGE failed, falling back to INV: {ex.Message}");
            }
        }

        if (inv == null)
        {
            return [];
        }

        var invFrame = await ReadFrameAsync(inv, "INV");
        var ids = MeshFrames.DecodeInv(invFrame);
        return ids.Select(id => new InventoryItem(1, 0, id)).ToList();
    }

    private async Task RequestMessagesAsync(IReadOnlyList<string> messageIds)
    {
        if (reqBatch != null)
        {
            await WriteAsync(reqBatch, MeshFrames.EncodeReqBatch(messageIds), "REQ_BATCH");
            Console.WriteLine($"Requested batch: {messageIds.Count}");
            return;
        }

        if (req == null)
        {
            throw new InvalidOperationException("No REQ or REQ_BATCH characteristic.");
        }

        await WriteAsync(req, MeshFrames.EncodeReq(messageIds[0]), "REQ");
        Console.WriteLine($"Requested single: {messageIds[0]}");
    }

    private static async Task<GattCharacteristic?> GetCharacteristicAsync(
        GattDeviceService service,
        Guid uuid,
        bool required)
    {
        var result = await service.GetCharacteristicsForUuidAsync(uuid, BluetoothCacheMode.Uncached);
        if (result.Status == GattCommunicationStatus.Success && result.Characteristics.Count > 0)
        {
            Console.WriteLine($"Characteristic ready: {uuid}");
            return result.Characteristics[0];
        }

        Console.WriteLine($"{(required ? "Missing required" : "Missing optional")} characteristic: {uuid} status={result.Status}");
        return null;
    }

    private static async Task<byte[]> ReadFrameAsync(GattCharacteristic characteristic, string label)
    {
        var buffer = new List<byte>();
        int? expectedLength = null;

        for (var attempt = 1; attempt <= 40; attempt++)
        {
            var result = await characteristic.ReadValueAsync(BluetoothCacheMode.Uncached);
            if (result.Status != GattCommunicationStatus.Success)
            {
                throw new InvalidOperationException($"{label} read failed: {result.Status} protocol={result.ProtocolError}");
            }

            var chunk = BufferBytes.ToArray(result.Value);
            Console.WriteLine($"{label} read chunk {attempt}: {chunk.Length} bytes");
            if (chunk.Length == 0)
            {
                break;
            }

            buffer.AddRange(chunk);
            expectedLength ??= MeshFrames.TryExpectedLength(buffer);
            if (expectedLength != null && buffer.Count >= expectedLength.Value)
            {
                return buffer.Take(expectedLength.Value).ToArray();
            }

            await Task.Delay(80);
        }

        throw new InvalidOperationException($"{label} frame incomplete: received={buffer.Count} expected={expectedLength}");
    }

    private static async Task WriteAsync(GattCharacteristic characteristic, byte[] bytes, string label)
    {
        var result = await characteristic.WriteValueWithResultAsync(
            BufferBytes.FromArray(bytes),
            GattWriteOption.WriteWithResponse);
        Console.WriteLine($"{label} write: {bytes.Length} bytes status={result.Status} protocol={result.ProtocolError}");
        if (result.Status != GattCommunicationStatus.Success)
        {
            throw new InvalidOperationException($"{label} write failed: {result.Status}");
        }
    }

    public void Dispose()
    {
        service.Dispose();
        device.Dispose();
    }
}

internal static class MeshUuids
{
    public static readonly Guid Service = Guid.Parse("7e570001-3c3a-4a8f-9f1d-111111111111");
    public static readonly Guid Inv = Guid.Parse("7e570002-3c3a-4a8f-9f1d-111111111111");
    public static readonly Guid Req = Guid.Parse("7e570003-3c3a-4a8f-9f1d-111111111111");
    public static readonly Guid Data = Guid.Parse("7e570004-3c3a-4a8f-9f1d-111111111111");
    public static readonly Guid Ack = Guid.Parse("7e570005-3c3a-4a8f-9f1d-111111111111");
    public static readonly Guid InvPage = Guid.Parse("7e570006-3c3a-4a8f-9f1d-111111111111");
    public static readonly Guid ReqBatch = Guid.Parse("7e570007-3c3a-4a8f-9f1d-111111111111");
}

internal static class MeshFrames
{
    private static readonly byte[] Magic = [0x41, 0x41, 0x47, 0x31];
    private const byte Version = 1;

    public static InventoryPage DecodeInventoryPage(byte[] bytes)
    {
        RequirePrefix(bytes, 5);
        if (bytes.Length < 12)
        {
            throw new InvalidOperationException("Invalid INV_PAGE length.");
        }

        var count = bytes[11];
        if (bytes.Length != 12 + count * 21)
        {
            throw new InvalidOperationException($"Invalid INV_PAGE length: {bytes.Length}");
        }

        var items = new List<InventoryItem>();
        for (var index = 0; index < count; index++)
        {
            var start = 12 + index * 21;
            var type = bytes[start];
            var createdAt = ReadUInt32(bytes, start + 1);
            var messageId = BytesToUuid(bytes.AsSpan(start + 5, 16));
            items.Add(new InventoryItem(type, createdAt, messageId));
        }

        return new InventoryPage(
            Cursor: ReadUInt16(bytes, 6),
            NextCursor: ReadUInt16(bytes, 8),
            HasMore: bytes[10] == 1,
            Items: items
        );
    }

    public static List<string> DecodeInv(byte[] bytes)
    {
        RequirePrefix(bytes, 1);
        if (bytes.Length < 7)
        {
            throw new InvalidOperationException("Invalid INV length.");
        }

        var count = bytes[6];
        if (bytes.Length != 7 + count * 16)
        {
            throw new InvalidOperationException($"Invalid INV length: {bytes.Length}");
        }

        var ids = new List<string>();
        for (var index = 0; index < count; index++)
        {
            ids.Add(BytesToUuid(bytes.AsSpan(7 + index * 16, 16)));
        }
        return ids;
    }

    public static DataFrame DecodeData(byte[] bytes)
    {
        RequirePrefix(bytes, 3);
        if (bytes.Length < 39)
        {
            throw new InvalidOperationException("Invalid DATA length.");
        }

        var payloadLength = ReadUInt16(bytes, 37);
        if (bytes.Length != 39 + payloadLength)
        {
            throw new InvalidOperationException($"Invalid DATA payload length: bytes={bytes.Length} payload={payloadLength}");
        }

        var payload = bytes.AsSpan(39, payloadLength).ToArray();
        return new DataFrame(
            MessageType: bytes[6],
            Flags: bytes[7],
            HopCount: bytes[8],
            CreatedAt: ReadUInt32(bytes, 9),
            MessageId: BytesToUuid(bytes.AsSpan(13, 16)),
            OriginNodeIdHex: Convert.ToHexString(bytes.AsSpan(29, 8)).ToLowerInvariant(),
            Payload: payload,
            PayloadText: Encoding.UTF8.GetString(payload)
        );
    }

    public static byte[] EncodeReq(string messageId)
    {
        var bytes = new List<byte>(22);
        bytes.AddRange(Magic);
        bytes.Add(Version);
        bytes.Add(2);
        bytes.AddRange(UuidToBytes(messageId));
        return bytes.ToArray();
    }

    public static byte[] EncodeReqBatch(IReadOnlyList<string> messageIds)
    {
        var bounded = messageIds.Take(6).ToList();
        var bytes = new List<byte>(7 + bounded.Count * 16);
        bytes.AddRange(Magic);
        bytes.Add(Version);
        bytes.Add(6);
        bytes.Add((byte)bounded.Count);
        foreach (var id in bounded)
        {
            bytes.AddRange(UuidToBytes(id));
        }
        return bytes.ToArray();
    }

    public static byte[] EncodeAck(AckResult result, string messageId, byte[] receiverNodeId)
    {
        if (receiverNodeId.Length != 8)
        {
            throw new ArgumentException("receiverNodeId must be 8 bytes.", nameof(receiverNodeId));
        }

        var bytes = new List<byte>(31);
        bytes.AddRange(Magic);
        bytes.Add(Version);
        bytes.Add(4);
        bytes.Add((byte)result);
        bytes.AddRange(UuidToBytes(messageId));
        bytes.AddRange(receiverNodeId);
        return bytes.ToArray();
    }

    public static int? TryExpectedLength(IReadOnlyList<byte> bytes)
    {
        if (bytes.Count < 6 || !HasMagic(bytes))
        {
            return null;
        }

        return bytes[5] switch
        {
            1 when bytes.Count >= 7 => 7 + bytes[6] * 16,
            2 => 22,
            3 when bytes.Count >= 39 => 39 + ReadUInt16(bytes, 37),
            4 => 31,
            5 when bytes.Count >= 12 => 12 + bytes[11] * 21,
            6 when bytes.Count >= 7 => 7 + bytes[6] * 16,
            _ => null
        };
    }

    private static void RequirePrefix(byte[] bytes, byte frameType)
    {
        if (bytes.Length < 6)
        {
            throw new InvalidOperationException("Frame too short.");
        }

        if (!bytes.AsSpan(0, 4).SequenceEqual(Magic))
        {
            throw new InvalidOperationException("Invalid magic.");
        }

        if (bytes[4] != Version || bytes[5] != frameType)
        {
            throw new InvalidOperationException($"Invalid frame header: version={bytes[4]} type={bytes[5]}");
        }
    }

    private static bool HasMagic(IReadOnlyList<byte> bytes) =>
        bytes.Count >= 4 && bytes[0] == Magic[0] && bytes[1] == Magic[1] && bytes[2] == Magic[2] && bytes[3] == Magic[3];

    private static ushort ReadUInt16(IReadOnlyList<byte> bytes, int offset) =>
        (ushort)((bytes[offset] << 8) | bytes[offset + 1]);

    private static uint ReadUInt32(IReadOnlyList<byte> bytes, int offset) =>
        ((uint)bytes[offset] << 24) |
        ((uint)bytes[offset + 1] << 16) |
        ((uint)bytes[offset + 2] << 8) |
        bytes[offset + 3];

    private static string BytesToUuid(ReadOnlySpan<byte> bytes)
    {
        var hex = Convert.ToHexString(bytes).ToLowerInvariant();
        return $"{hex[..8]}-{hex[8..12]}-{hex[12..16]}-{hex[16..20]}-{hex[20..32]}";
    }

    private static byte[] UuidToBytes(string uuid) => Convert.FromHexString(uuid.Replace("-", ""));
}

internal static class BufferBytes
{
    public static byte[] ToArray(IBuffer buffer)
    {
        var bytes = new byte[buffer.Length];
        using var reader = DataReader.FromBuffer(buffer);
        reader.ReadBytes(bytes);
        return bytes;
    }

    public static IBuffer FromArray(byte[] bytes)
    {
        var writer = new DataWriter();
        writer.WriteBytes(bytes);
        return writer.DetachBuffer();
    }
}

internal static class BluetoothAddress
{
    public static ulong Parse(string value)
    {
        var normalized = value.Replace(":", "").Replace("-", "").Trim();
        if (normalized.Length != 12)
        {
            throw new ArgumentException("Bluetooth address must be 12 hex characters.", nameof(value));
        }
        return Convert.ToUInt64(normalized, 16);
    }

    public static string Format(ulong value) =>
        string.Join(
            ":",
            Enumerable.Range(0, 6)
                .Select(index => ((value >> ((5 - index) * 8)) & 0xFF).ToString("X2")));
}

internal enum AckResult
{
    New = 1,
    Duplicate = 2,
    Expired = 3,
    Rejected = 4
}

internal sealed record InventoryPage(int Cursor, int NextCursor, bool HasMore, List<InventoryItem> Items);
internal sealed record InventoryItem(int MessageType, uint CreatedAt, string MessageId);
internal sealed record DataFrame(
    int MessageType,
    int Flags,
    int HopCount,
    uint CreatedAt,
    string MessageId,
    string OriginNodeIdHex,
    byte[] Payload,
    string PayloadText)
{
    public int ReceivedHopCount => Math.Min(HopCount + 1, 255);
}
internal sealed record SyncResult(int InventoryCount, int RequestedCount, List<DataFrame> AcceptedMessages);
