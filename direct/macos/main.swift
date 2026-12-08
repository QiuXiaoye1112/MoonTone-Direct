import AppKit
import AVFoundation
import Darwin
import Foundation

func runSender(host: String, key: Data, source captureSource: CaptureSource = .muteLocal, stop: DispatchSemaphore,
               onReady: (Double) -> Void, onFirstFrame: () -> Void) throws {
    try sendAudio(host: host, key: key, source: captureSource, stop: stop, onReady: onReady, onFirstFrame: onFirstFrame)
}

private func sendAudio(host: String, key: Data, source captureSource: CaptureSource, stop: DispatchSemaphore,
                       onReady: (Double) throws -> Void, onFirstFrame: () -> Void) throws {
    let activity = ProcessInfo.processInfo.beginActivity(options: .userInitiatedAllowingIdleSystemSleep,
        reason: "Sending live audio to MoonTone Direct")
    defer { ProcessInfo.processInfo.endActivity(activity) }
    let sender = try PacketSender(key: key, host: host, port: 42820)
    let tap = SystemTap()
    try tap.start(source: captureSource)

    guard let source = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: tap.sampleRate,
                                     channels: 2, interleaved: true),
          let target = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: 48000,
                                     channels: 2, interleaved: true),
          let input = AVAudioPCMBuffer(pcmFormat: source, frameCapacity: 1024),
          let output = AVAudioPCMBuffer(pcmFormat: target,
              frameCapacity: AVAudioFrameCount(ceil(1024 * 48000 / tap.sampleRate)) + 64) else {
        throw AudioFailure("Cannot allocate resampling buffers")
    }
    let converter = tap.sampleRate == 48000 ? nil : AVAudioConverter(from: source, to: target)
    if tap.sampleRate != 48000 && converter == nil {
        throw AudioFailure("Cannot resample tap format")
    }
    converter?.primeMethod = .none
    var frame = [Float](repeating: 0, count: 960)
    var systemGain = tap.outputVolume?.readGain() ?? 1
    var volume = SendVolume(gain: systemGain)
    var used = 0
    var packets = 0

    let deviceName = Host.current().localizedName ?? "Mac"
    try sender.announce(deviceName)
    defer { sender.leave() }
    let announcedAt = DispatchTime.now()
    var nextAnnouncement = announcedAt + .seconds(1)
    var confirmationDeadline = announcedAt + .seconds(6)
    var nextControlRead = announcedAt
    var nextVolumeReport = announcedAt
    var lastVolumeRequest: UInt64 = 0
    var joined = false
    while stop.wait(timeout: .now() + .milliseconds(2)) == .timedOut {
        let now = DispatchTime.now()
        if now >= nextControlRead {
            let controls = sender.receiveControls(after: lastVolumeRequest)
            if controls.confirmed {
                confirmationDeadline = now + .seconds(6)
                if !joined {
                    if stop.wait(timeout: .now()) == .success { break }
                    try onReady(tap.sampleRate)
                    joined = true
                }
            }
            if joined, let outputVolume = tap.outputVolume {
                if let request = controls.volume {
                    // A failed setter still acknowledges the request and reports the actual system value.
                    try? outputVolume.setPercent(request.percent)
                    lastVolumeRequest = request.id
                }
                systemGain = outputVolume.readGain() ?? systemGain
                if now >= nextVolumeReport || controls.volume != nil {
                    try sender.reportVolume(Int((systemGain * 100).rounded()), acknowledging: lastVolumeRequest)
                    nextVolumeReport = now + .milliseconds(250)
                }
            }
            nextControlRead = now + .milliseconds(50)
        }
        if now >= nextAnnouncement {
            if now >= confirmationDeadline {
                throw AudioFailure(joined ? "与音频组的连接已断开。" : "加入超时，请确认手机上的音频组仍处于开启状态。")
            }
            try sender.announce(deviceName)
            nextAnnouncement = now + .seconds(1)
        }
        if !tap.read(into: input) || !joined { continue }
        let buffer: AVAudioPCMBuffer
        if let converter {
            var suppliedInput = false
            var error: NSError?
            let status = converter.convert(to: output, error: &error) { _, state in
                state.pointee = suppliedInput ? .noDataNow : .haveData
                if suppliedInput { return nil }
                suppliedInput = true
                return input
            }
            if status == .error { throw AudioFailure(error?.localizedDescription ?? "Resampling failed") }
            buffer = output
        } else {
            buffer = input
        }
        guard let samples = buffer.floatChannelData?[0] else { throw AudioFailure("Missing PCM samples") }
        for i in 0..<(Int(buffer.frameLength) * 2) {
            frame[used] = samples[i]
            used += 1
            if used == frame.count {
                volume.apply(to: &frame, gain: systemGain)
                try frame.withUnsafeBufferPointer { try sender.send($0.baseAddress!) }
                packets += 1
                if packets == 1 { onFirstFrame() }
                used = 0
            }
        }
    }
    print("Capture stopped after encoding \(packets) packets.")
}

private func runCLI() throws {
    let args = CommandLine.arguments
    let keepLocal = args.count == 3 && args[2] == "--keep-local"
    guard args.count == 2 || keepLocal else { throw AudioFailure("Usage: MoonToneDirect --list | RECEIVER_IP [--keep-local]") }
    if args[1] == "--list" {
        for room in try DiscoveredRoom.find() { print(room.label) }
        return
    }
    guard let room = try DiscoveredRoom.find(host: args[1]).first else {
        throw AudioFailure("该地址没有开启的音频组。")
    }
    let stop = DispatchSemaphore(value: 0)
    let signalSources = [SIGINT, SIGTERM].map { number in
        signal(number, SIG_IGN)
        let source = DispatchSource.makeSignalSource(signal: number, queue: .global())
        source.setEventHandler { stop.signal() }
        source.resume()
        return source
    }
    defer { signalSources.forEach { $0.cancel() } }
    try runSender(host: room.host, key: room.key, source: keepLocal ? .keepLocal : .muteLocal, stop: stop, onReady: { rate in
        print("Joined audio group at \(args[1]):42820. System tap ready at \(Int(rate)) Hz. Ctrl-C to stop.")
        fflush(stdout)
    }, onFirstFrame: {
        print("First captured Opus frame sent.")
        fflush(stdout)
    })
}

if CommandLine.arguments.count == 1 {
    let app = NSApplication.shared
    let delegate = GroupWindow()
    app.delegate = delegate
    app.setActivationPolicy(.regular)
    app.run()
} else {
    do { try runCLI() }
    catch {
        fputs("MoonTone Direct: \(error.localizedDescription)\n", stderr)
        exit(1)
    }
}
