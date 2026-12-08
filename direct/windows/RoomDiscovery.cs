using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;

internal sealed record DiscoveredRoom(string Name, IPAddress Address, byte[] Key)
{
    internal const int Port = 42820;
    public override string ToString() => $"{Name}  ·  {Address}";

    internal static async Task<DiscoveredRoom[]> Find(IPAddress? host = null)
    {
        using var client = new UdpClient(AddressFamily.InterNetwork) { EnableBroadcast = true };
        var request = new byte[20];
        "MTQ1"u8.CopyTo(request);
        RandomNumberGenerator.Fill(request.AsSpan(4));
        var destinations = host is null ? BroadcastAddresses() : new HashSet<IPAddress> { host };
        foreach (var address in destinations)
        {
            try { await client.SendAsync(request, new IPEndPoint(address, Port)); }
            catch (SocketException) when (host is null) { }
        }

        using var deadline = new CancellationTokenSource(TimeSpan.FromMilliseconds(750));
        var rooms = new Dictionary<IPAddress, DiscoveredRoom>();
        var nameEncoding = new UTF8Encoding(encoderShouldEmitUTF8Identifier: false, throwOnInvalidBytes: true);
        try
        {
            while (true)
            {
                var packet = await client.ReceiveAsync(deadline.Token);
                byte[] bytes = packet.Buffer;
                var source = packet.RemoteEndPoint;
                if (source.Port != Port || (host is not null && !host.Equals(source.Address)) ||
                    bytes.Length is < 53 or > 148 || !bytes.AsSpan(0, 4).SequenceEqual("MTR1"u8) ||
                    !bytes.AsSpan(4, 16).SequenceEqual(request.AsSpan(4))) continue;
                string name;
                try { name = nameEncoding.GetString(bytes, 52, bytes.Length - 52).Trim(); }
                catch (DecoderFallbackException) { continue; }
                if (name.Length == 0 || name.Any(char.IsControl)) continue;
                rooms[source.Address] = new DiscoveredRoom(name, source.Address, bytes[20..52]);
                if (host is not null) break;
            }
        }
        catch (OperationCanceledException) when (deadline.IsCancellationRequested) { }

        return rooms.Values.OrderBy(room => room.Name).ThenBy(room => room.Address.ToString()).ToArray();
    }

    private static HashSet<IPAddress> BroadcastAddresses()
    {
        var addresses = new HashSet<IPAddress> { IPAddress.Broadcast };
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (adapter.OperationalStatus != OperationalStatus.Up ||
                adapter.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
            foreach (var network in adapter.GetIPProperties().UnicastAddresses)
            {
                if (network.Address.AddressFamily != AddressFamily.InterNetwork ||
                    network.IPv4Mask is not { } mask || mask.Equals(IPAddress.Any)) continue;
                byte[] broadcast = network.Address.GetAddressBytes();
                byte[] octets = mask.GetAddressBytes();
                for (int i = 0; i < broadcast.Length; i++) broadcast[i] |= (byte)~octets[i];
                addresses.Add(new IPAddress(broadcast));
            }
        }
        return addresses;
    }
}
