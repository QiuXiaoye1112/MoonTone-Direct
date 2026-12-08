using System.Buffers.Binary;
using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Runtime.Versioning;
using System.Security.Cryptography;
using System.Threading.Channels;
using System.Text;
using Concentus;
using Concentus.Enums;
using NAudio.CoreAudioApi;
using NAudio.Wave;

internal static class Program
{
    private const uint AttachParentProcess = uint.MaxValue;

    [DllImport("kernel32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool AttachConsole(uint processId);

    [STAThread]
    private static int Main(string[] args)
    {
        if (args.Length != 0) AttachConsole(AttachParentProcess);
        if (!OperatingSystem.IsWindowsVersionAtLeast(10, 0, 20348))
        {
            if (args.Length == 0)
                MessageBox.Show("MoonTone Direct 需要 Windows 11 或更高版本。",
                    "MoonTone Direct", MessageBoxButtons.OK, MessageBoxIcon.Error);
            else Console.Error.WriteLine("MoonTone Direct requires Windows 11 (build 20348) or later.");
            return 1;
        }
        if (args.Length == 0)
        {
            ApplicationConfiguration.Initialize();
            Application.Run(new GroupWindow());
            return 0;
        }
        if (args.Length == 1 && args[0] == "--install-driver")
        {
            try
            {
                bool rebootNeeded = VirtualAudioDriver.InstallSilentAsync().GetAwaiter().GetResult();
                return rebootNeeded ? 3010 : 0;
            }
            catch (Exception e)
            {
                Console.Error.WriteLine($"MoonTone Direct: {e.Message}");
                return 1;
            }
        }
        if (args.Length == 1 && args[0] == "--uninstall-driver")
        {
            try
            {
                VirtualAudioDriver.UninstallSilentAsync().GetAwaiter().GetResult();
                return 0;
            }
            catch (Exception e)
            {
                Console.Error.WriteLine($"MoonTone Direct: {e.Message}");
                return 1;
            }
        }
        if (args.Length == 1 && args[0] == "--uninstall-app")
        {
            try
            {
                VirtualAudioDriver.UninstallAppAsync().GetAwaiter().GetResult();
                return 0;
            }
            catch (Exception e)
            {
                Console.Error.WriteLine($"MoonTone Direct: {e.Message}");
                return 1;
            }
        }

        bool keepLocal = args.Length == 2 && args[1] == "--keep-local";
        if (args.Length != 1 && !keepLocal)
        {
            Console.Error.WriteLine("Usage: MoonToneDirect --list | --install-driver | --uninstall-driver | --uninstall-app | RECEIVER_IP [--keep-local]");
            return 1;
        }

        try
        {
            if (args.Length == 1 && args[0] == "--list")
            {
                foreach (var found in DiscoveredRoom.Find().GetAwaiter().GetResult()) Console.WriteLine(found);
                return 0;
            }
            if (!IPAddress.TryParse(args[0], out var receiver) || receiver.AddressFamily != AddressFamily.InterNetwork)
                throw new ArgumentException("请输入有效的 IPv4 地址。");
            string? virtualEndpoint = keepLocal ? null : VirtualAudioDriver.FindRenderEndpoint();
            var room = DiscoveredRoom.Find(receiver).GetAwaiter().GetResult().FirstOrDefault()
                ?? throw new InvalidOperationException("该地址没有开启的音频组。");
            using var stopping = new CancellationTokenSource();
            ConsoleCancelEventHandler cancel = (_, e) => { e.Cancel = true; stopping.Cancel(); };
            Console.CancelKeyPress += cancel;
            try { Run(room.Address, room.Key, virtualEndpoint, stopping.Token, Console.WriteLine).GetAwaiter().GetResult(); }
            finally { Console.CancelKeyPress -= cancel; }
            return 0;
        }
        catch (Exception e)
        {
            Console.Error.WriteLine($"MoonTone Direct: {e.Message}");
            return 1;
        }
    }

    [SupportedOSPlatform("windows10.0.20348")]
    internal static async Task Run(IPAddress receiver, byte[] roomKey, string? virtualEndpointId,
        CancellationToken cancellation, Action<string> status)
    {
        using var socket = new Socket(receiver.AddressFamily, SocketType.Dgram, ProtocolType.Udp);
        socket.Connect(receiver, DiscoveredRoom.Port);
        socket.Blocking = false;
        using var protector = new PacketProtector(roomKey, RandomNumberGenerator.GetBytes(16));
        using var encoder = OpusCodecFactory.CreateEncoder(48000, 2, OpusApplication.OPUS_APPLICATION_AUDIO);
        encoder.Bitrate = 320000;
        encoder.SignalType = OpusSignal.OPUS_SIGNAL_MUSIC;
        encoder.Complexity = 10;

        using var output = virtualEndpointId is null ? null : new VirtualAudioDriver.Session(virtualEndpointId);
        using var devices = virtualEndpointId is null ? null : new MMDeviceEnumerator();
        using var virtualDevice = devices?.GetDevice(virtualEndpointId!);
        var endpointVolume = virtualDevice?.AudioEndpointVolume;
        var sendVolume = endpointVolume is not null ? new SendVolume() : null;

        var format = new WaveFormat(48000, 16, 2);
        var builder = new WasapiRecorderBuilder().WithFormat(format);
        if (virtualDevice is not null) builder.WithDevice(virtualDevice).WithLoopbackCapture();
        else builder.WithProcessLoopback((uint)Environment.ProcessId, ProcessLoopbackMode.ExcludeTargetProcessTree);
        using var recorder = await builder.BuildAsync();

        var frames = Channel.CreateBounded<short[]>(new BoundedChannelOptions(12)
        {
            SingleReader = true,
            SingleWriter = true,
            FullMode = BoundedChannelFullMode.DropOldest
        });
        short[] pcm = new short[960];
        int offset = 0;
        recorder.DataAvailable += (bytes, flags, _, _) =>
        {
            bool silent = (flags & AudioClientBufferFlags.Silent) != 0;
            for (int i = 0; i + 1 < bytes.Length; i += 2)
            {
                pcm[offset++] = silent ? (short)0 : BinaryPrimitives.ReadInt16LittleEndian(bytes.Slice(i, 2));
                if (offset != pcm.Length) continue;
                frames.Writer.TryWrite(pcm);
                pcm = new short[960];
                offset = 0;
            }
        };
        recorder.RecordingStopped += (_, e) => frames.Writer.TryComplete(e.Exception);

        using var controls = new PeriodicTimer(TimeSpan.FromMilliseconds(250));
        var deviceName = Encoding.UTF8.GetBytes(Environment.MachineName);
        var announcement = new byte[deviceName.Length + 1];
        announcement[0] = 1;
        deviceName.CopyTo(announcement, 1);
        var packet = new byte[1200];
        var opus = new byte[1160];
        int SealAnnouncement() => protector.SealControl(announcement, packet);
        uint lastVolumeRequest = 0;
        bool volumeInitialized = false;
        float previousGain = 1;
        bool announced = false;
        bool joined = false;
        bool captureStarted = false;
        try
        {
            cancellation.ThrowIfCancellationRequested();
            recorder.StartRecording();
            captureStarted = true;
            SendPacket(socket, packet, SealAnnouncement());
            announced = true;
            long lastConfirmation = Stopwatch.GetTimestamp();
            long lastAnnouncement = lastConfirmation;
            var ready = frames.Reader.WaitToReadAsync(cancellation).AsTask();
            var tick = controls.WaitForNextTickAsync(cancellation).AsTask();
            while (!cancellation.IsCancellationRequested)
            {
                await Task.WhenAny(ready, tick);
                if (tick.IsCompleted)
                {
                    if (!await tick) break;
                    var (confirmed, request) = ReceiveControls(socket, protector, lastVolumeRequest);
                    if (confirmed)
                    {
                        lastConfirmation = Stopwatch.GetTimestamp();
                        if (!joined)
                        {
                            cancellation.ThrowIfCancellationRequested();
                            output?.Activate();
                            joined = true;
                            status("已连接");
                        }
                    }
                    else if (Stopwatch.GetElapsedTime(lastConfirmation) >= TimeSpan.FromSeconds(6))
                    {
                        throw new InvalidOperationException(joined
                            ? "与音频组的连接已断开。" : "加入超时，请确认手机上的音频组仍处于开启状态。");
                    }
                    if (Stopwatch.GetElapsedTime(lastAnnouncement) >= TimeSpan.FromSeconds(1))
                    {
                        SendPacket(socket, packet, SealAnnouncement());
                        lastAnnouncement = Stopwatch.GetTimestamp();
                    }
                    if (joined && endpointVolume is not null && sendVolume is not null)
                    {
                        if (request is { } change)
                        {
                            endpointVolume.MasterVolumeLevelScalar = Math.Clamp(change.Percent, 0, 100) / 100f;
                            if (change.Percent > 0 && endpointVolume.Mute) endpointVolume.Mute = false;
                            lastVolumeRequest = change.Id;
                        }
                        int percent = endpointVolume.Mute ? 0 : (int)MathF.Round(100 * endpointVolume.MasterVolumeLevelScalar);
                        sendVolume.Percent = percent;
                        if (!volumeInitialized) previousGain = sendVolume.Gain;
                        volumeInitialized = true;
                        SendPacket(socket, packet, protector.SealVolume(percent, lastVolumeRequest, packet));
                    }
                    tick = controls.WaitForNextTickAsync(cancellation).AsTask();
                }
                if (ready.IsCompleted)
                {
                    if (!await ready) break;
                    if (frames.Reader.TryRead(out var frame) && joined)
                    {
                        if (sendVolume is not null) previousGain = sendVolume.Apply(frame, previousGain);
                        int length = encoder.Encode(frame, 480, opus, opus.Length);
                        if (length <= 0) throw new InvalidOperationException($"Opus encode failed ({length})");
                        int size = protector.Seal(opus.AsSpan(0, length), packet);
                        SendPacket(socket, packet, size);
                    }
                    ready = frames.Reader.WaitToReadAsync(cancellation).AsTask();
                }
            }
        }
        catch (OperationCanceledException) when (cancellation.IsCancellationRequested)
        {
        }
        finally
        {
            try
            {
                if (announced)
                {
                    int size = protector.SealControl([2], packet);
                    for (int i = 0; i < 3; i++) SendPacket(socket, packet, size);
                }
            }
            finally
            {
                if (captureStarted) recorder.StopRecording();
            }
        }
    }

    private static (bool Confirmed, PacketProtector.VolumeRequest? Request) ReceiveControls(
        Socket socket, PacketProtector protector, uint lastRequest)
    {
        Span<byte> packet = stackalloc byte[46];
        bool confirmed = false;
        PacketProtector.VolumeRequest? volume = null;
        while (true)
        {
            try
            {
                int received = socket.Receive(packet);
                if (received <= 0) break;
                var datagram = packet[..received];
                if (protector.Confirm(datagram)) confirmed = true;
                else if (protector.ReadVolumeRequest(datagram, lastRequest) is { } request &&
                         (volume is null || request.Id > volume.Value.Id))
                {
                    volume = request;
                }
            }
            catch (SocketException e) when (e.SocketErrorCode == SocketError.WouldBlock)
            {
                break;
            }
            catch (SocketException)
            {
                break;
            }
        }
        return (confirmed, volume);
    }

    private static void SendPacket(Socket socket, byte[] packet, int size)
    {
        try { socket.Send(packet, 0, size, SocketFlags.None); }
        catch (SocketException e) when (e.SocketErrorCode is SocketError.WouldBlock or SocketError.MessageSize) { }
    }
}
