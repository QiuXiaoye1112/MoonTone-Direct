import COpus
import CryptoKit
import Darwin
import Foundation

final class PacketSender {
    struct VolumeRequest {
        let id: UInt64
        let percent: Int
    }

    private let session: Data
    private let sessionKey: SymmetricKey
    private var sequence: UInt64 = 0
    private var controlSequence: UInt64 = 0
    private var confirmedSequence: UInt64?
    private var volumeSequence: UInt64 = 0
    private var encoder: OpaquePointer
    private var opus = [UInt8](repeating: 0, count: 1160)
    private var socketFD: Int32 = -1

    init(key: Data, host: String, port: UInt16) throws {
        let salt = Data((0..<16).map { _ in UInt8.random(in: .min ... .max) })
        sessionKey = HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: key),
            salt: salt, info: Data("MoonTone Direct v1".utf8), outputByteCount: 32)
        session = salt
        var status: Int32 = 0
        guard let encoder = opus_encoder_create(48000, 2, OPUS_APPLICATION_AUDIO, &status) else {
            throw AudioFailure("Create Opus encoder (\(status))")
        }
        self.encoder = encoder
        do {
            guard moontone_set_bitrate(encoder, 320000) == OPUS_OK else {
                throw AudioFailure("Set Opus bitrate")
            }
            _ = moontone_set_signal_music(encoder)
            _ = moontone_set_complexity(encoder, 10)
            socketFD = try Self.connect(host, port)
        } catch {
            opus_encoder_destroy(encoder)
            throw error
        }
    }

    func send(_ pcm: UnsafePointer<Float>) throws {
        let length = opus_encode_float(encoder, pcm, 480, &opus, Int32(opus.count))
        guard length > 0 else { throw AudioFailure("Opus encode failed (\(length))") }
        let packet = try seal(Data(opus.prefix(Int(length))), control: false, sequence: sequence)
        sequence += 1
        try sendPacket(packet)
    }

    func announce(_ name: String) throws {
        var payload = Data([1])
        for char in name {
            let bytes = Data(String(char).utf8)
            if payload.count + bytes.count > 97 { break }
            payload.append(bytes)
        }
        if payload.count == 1 { payload.append(contentsOf: "Mac".utf8) }
        let packet = try seal(payload, control: true, sequence: controlSequence)
        controlSequence += 1
        try sendPacket(packet)
    }

    func leave() {
        guard let packet = try? seal(Data([2]), control: true, sequence: controlSequence) else { return }
        controlSequence += 1
        for _ in 0..<3 { try? sendPacket(packet) }
    }

    func reportVolume(_ percent: Int, acknowledging request: UInt64) throws {
        let payload = Data([UInt8(percent)]) + counterBytes(request)
        let packet = try seal(payload, type: "MTV1", direction: 3, sequence: volumeSequence)
        volumeSequence += 1
        try sendPacket(packet)
    }

    func receiveControls(after lastRequest: UInt64) -> (confirmed: Bool, volume: VolumeRequest?) {
        var received = [UInt8](repeating: 0, count: 46)
        var confirmed = false
        var volume: VolumeRequest?
        for _ in 0..<16 {
            let size = received.withUnsafeMutableBytes { Darwin.recv(socketFD, $0.baseAddress, $0.count, 0) }
            if size < 0 { break }
            guard size == 41 || size == 45, received[4..<20].elementsEqual(session) else { continue }
            let sequence = counter(received[20..<24])
            if size == 41, received.prefix(4).elementsEqual("MTA1".utf8),
               sequence < controlSequence, controlSequence - sequence <= 6,
               confirmedSequence.map({ sequence > $0 }) ?? true,
               openReply(received, size: size, direction: 2) == Data([3]) {
                confirmedSequence = sequence
                confirmed = true
            } else if size == 45, received.prefix(4).elementsEqual("MTW1".utf8),
                      sequence < volumeSequence, volumeSequence - sequence <= 8,
                      let payload = openReply(received, size: size, direction: 4),
                      let percent = payload.first, percent <= 100 {
                let id = counter(payload.dropFirst())
                if id > (volume?.id ?? lastRequest) { volume = VolumeRequest(id: id, percent: Int(percent)) }
            }
        }
        return (confirmed, volume)
    }

    private func openReply(_ received: [UInt8], size: Int, direction: UInt8) -> Data? {
        let nonceBytes = Data([direction, 0, 0, 0, 0, 0, 0, 0]) + Data(received[20..<24])
        guard let nonce = try? AES.GCM.Nonce(data: nonceBytes),
              let sealed = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: Data(received[24..<(size - 16)]),
                                                  tag: Data(received[(size - 16)..<size])) else { return nil }
        return try? AES.GCM.open(sealed, using: sessionKey, authenticating: Data(received.prefix(24)))
    }

    private func seal(_ payload: Data, control: Bool, sequence: UInt64) throws -> Data {
        try seal(payload, type: control ? "MTC1" : "MTD1", direction: control ? 1 : 0, sequence: sequence)
    }

    private func seal(_ payload: Data, type: String, direction: UInt8, sequence: UInt64) throws -> Data {
        guard sequence <= UInt32.max else { throw AudioFailure("Session ended, restart the sender") }
        let counter = counterBytes(sequence)
        let aad = Data(type.utf8) + session + counter
        let nonce = try AES.GCM.Nonce(data: Data([direction, 0, 0, 0, 0, 0, 0, 0]) + counter)
        let sealed = try AES.GCM.seal(payload, using: sessionKey, nonce: nonce, authenticating: aad)
        return aad + sealed.ciphertext + sealed.tag
    }

    private func counter(_ bytes: some Sequence<UInt8>) -> UInt64 {
        bytes.reduce(0) { ($0 << 8) | UInt64($1) }
    }

    private func counterBytes(_ counter: UInt64) -> Data {
        withUnsafeBytes(of: UInt32(counter).bigEndian) { Data($0) }
    }

    private func sendPacket(_ packet: Data) throws {
        let sent = packet.withUnsafeBytes { Darwin.send(socketFD, $0.baseAddress, $0.count, 0) }
        if sent < 0 && errno != EAGAIN && errno != ENOBUFS && errno != ECONNREFUSED {
            throw AudioFailure("UDP send failed (errno \(errno))")
        }
    }

    private static func connect(_ host: String, _ port: UInt16) throws -> Int32 {
        var hints = addrinfo()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_DGRAM
        hints.ai_protocol = IPPROTO_UDP
        var result: UnsafeMutablePointer<addrinfo>?
        let error = getaddrinfo(host, String(port), &hints, &result)
        guard error == 0, let result else { throw AudioFailure("Cannot resolve receiver address") }
        defer { freeaddrinfo(result) }
        var entry: UnsafeMutablePointer<addrinfo>? = result
        while let address = entry?.pointee {
            let fd = socket(address.ai_family, address.ai_socktype, address.ai_protocol)
            if fd >= 0 {
                if Darwin.connect(fd, address.ai_addr, address.ai_addrlen) == 0 &&
                    fcntl(fd, F_SETFL, O_NONBLOCK) == 0 { return fd }
                close(fd)
            }
            entry = address.ai_next
        }
        throw AudioFailure("Cannot open UDP connection to receiver")
    }

    deinit {
        opus_encoder_destroy(encoder)
        if socketFD >= 0 { close(socketFD) }
    }
}
