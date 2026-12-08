using System.Buffers.Binary;
using System.Security.Cryptography;

internal sealed class PacketProtector : IDisposable
{
    private readonly AesGcm aes;
    private readonly byte[] header = new byte[24];
    private readonly byte[] nonce = new byte[12];
    private ulong sequence;
    private ulong controlSequence;
    private ulong volumeSequence;
    private uint? confirmedSequence;

    public PacketProtector(byte[] roomKey, byte[] session)
    {
        session.CopyTo(header, 4);
        byte[] key = HKDF.DeriveKey(HashAlgorithmName.SHA256, roomKey, 32, session,
            "MoonTone Direct v1"u8.ToArray());
        try { aes = new AesGcm(key, 16); }
        finally { CryptographicOperations.ZeroMemory(key); }
    }

    public int Seal(ReadOnlySpan<byte> opus, Span<byte> output) =>
        Seal(opus, sequence++, "MTD1"u8, 0, output);

    public int SealControl(ReadOnlySpan<byte> payload, Span<byte> output) =>
        Seal(payload, controlSequence++, "MTC1"u8, 1, output);

    public int SealVolume(int percent, uint acknowledged, Span<byte> output)
    {
        Span<byte> message = stackalloc byte[5];
        message[0] = (byte)percent;
        BinaryPrimitives.WriteUInt32BigEndian(message[1..], acknowledged);
        return Seal(message, volumeSequence++, "MTV1"u8, 3, output);
    }

    public VolumeRequest? ReadVolumeRequest(ReadOnlySpan<byte> packet, uint lastRequest)
    {
        Span<byte> message = stackalloc byte[5];
        if (!MatchesReply(packet, "MTW1"u8, message.Length)) return null;

        uint counter = BinaryPrimitives.ReadUInt32BigEndian(packet[20..24]);
        if (counter >= volumeSequence || volumeSequence - counter > 8 || !OpenReply(packet, 4, message))
            return null;

        uint id = BinaryPrimitives.ReadUInt32BigEndian(message[1..]);
        return message[0] <= 100 && id > lastRequest ? new VolumeRequest(id, message[0]) : null;
    }

    public readonly record struct VolumeRequest(uint Id, int Percent);

    public bool Confirm(ReadOnlySpan<byte> packet)
    {
        Span<byte> message = stackalloc byte[1];
        if (!MatchesReply(packet, "MTA1"u8, message.Length)) return false;

        uint counter = BinaryPrimitives.ReadUInt32BigEndian(packet[20..24]);
        if (counter >= controlSequence || controlSequence - counter > 6 || counter <= confirmedSequence)
            return false;

        if (!OpenReply(packet, 2, message) || message[0] != 3) return false;
        confirmedSequence = counter;
        return true;
    }

    private bool MatchesReply(ReadOnlySpan<byte> packet, ReadOnlySpan<byte> magic, int messageLength) =>
        packet.Length == 40 + messageLength && packet[..4].SequenceEqual(magic) &&
        packet.Slice(4, 16).SequenceEqual(header.AsSpan(4, 16));

    private bool OpenReply(ReadOnlySpan<byte> packet, byte direction, Span<byte> message)
    {
        nonce[0] = direction;
        packet[20..24].CopyTo(nonce.AsSpan(8));
        int tagOffset = 24 + message.Length;
        try { aes.Decrypt(nonce, packet[24..tagOffset], packet[tagOffset..], message, packet[..24]); }
        catch (CryptographicException) { return false; }
        return true;
    }

    private int Seal(ReadOnlySpan<byte> payload, ulong counter, ReadOnlySpan<byte> magic, byte direction, Span<byte> output)
    {
        if (counter > uint.MaxValue) throw new InvalidOperationException("Session ended, restart the sender");
        magic.CopyTo(header);
        nonce[0] = direction;
        BinaryPrimitives.WriteUInt32BigEndian(header.AsSpan(20), (uint)counter);
        header.CopyTo(output);
        header.AsSpan(20, 4).CopyTo(nonce.AsSpan(8));
        aes.Encrypt(nonce, payload, output.Slice(24, payload.Length), output.Slice(24 + payload.Length, 16), header);
        return 40 + payload.Length;
    }

    public void Dispose() => aes.Dispose();
}
