import AudioRing
import AudioToolbox
import AVFoundation
import CoreAudio
import Foundation

struct AudioFailure: LocalizedError {
    let errorDescription: String?
    init(_ message: String) { errorDescription = message }
}

private func check(_ status: OSStatus, _ operation: String) throws {
    if status != noErr { throw AudioFailure("\(operation) failed (OSStatus \(status))") }
}

enum CaptureSource: Int {
    case muteLocal, keepLocal

    static func defaultOutput() -> AudioObjectID? {
        var property = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var device = AudioObjectID(kAudioObjectUnknown)
        var size = UInt32(MemoryLayout<AudioObjectID>.size)
        let status = AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject), &property, 0, nil, &size, &device
        )
        return status == noErr && device != kAudioObjectUnknown ? device : nil
    }
}

struct SystemOutputVolume {
    func readGain() -> Float? {
        guard let device = CaptureSource.defaultOutput() else { return nil }
        if let muted = read(device: device, selector: kAudioDevicePropertyMute, initial: UInt32(0)), muted != 0 {
            return 0
        }
        guard let selector = volumeSelector(for: device),
              let level = read(device: device, selector: selector, initial: Float32(1)),
              level.isFinite else { return nil }
        return min(max(level, 0), 1)
    }

    func setPercent(_ percent: Int) throws {
        guard let device = CaptureSource.defaultOutput(),
              let selector = volumeSelector(for: device) else { return }
        let level = Float32(min(max(percent, 0), 100)) / 100
        try write(device: device, selector: selector, value: level)
        if level > 0,
           let muted = read(device: device, selector: kAudioDevicePropertyMute, initial: UInt32(0)),
           muted != 0 {
            try write(device: device, selector: kAudioDevicePropertyMute, value: UInt32(0))
        }
    }

    private func volumeSelector(for device: AudioObjectID) -> AudioObjectPropertySelector? {
        var virtualMain = Self.address(kAudioHardwareServiceDeviceProperty_VirtualMainVolume)
        if AudioObjectHasProperty(device, &virtualMain) {
            return kAudioHardwareServiceDeviceProperty_VirtualMainVolume
        }
        var scalar = Self.address(kAudioDevicePropertyVolumeScalar)
        if AudioObjectHasProperty(device, &scalar) {
            return kAudioDevicePropertyVolumeScalar
        }
        return nil
    }

    private func read<T>(device: AudioObjectID, selector: AudioObjectPropertySelector, initial: T) -> T? {
        var property = Self.address(selector)
        var value = initial
        var size = UInt32(MemoryLayout<T>.size)
        let result = withUnsafeMutableBytes(of: &value) { bytes in
            AudioObjectGetPropertyData(device, &property, 0, nil, &size, bytes.baseAddress!)
        }
        return result == noErr && size == UInt32(MemoryLayout<T>.size) ? value : nil
    }

    private func write<T>(device: AudioObjectID, selector: AudioObjectPropertySelector, value: T) throws {
        var property = Self.address(selector)
        try withUnsafeBytes(of: value) { bytes in
            try check(
                AudioObjectSetPropertyData(device, &property, 0, nil, UInt32(bytes.count), bytes.baseAddress!),
                "设置系统音量"
            )
        }
    }

    private static func address(_ selector: AudioObjectPropertySelector) -> AudioObjectPropertyAddress {
        AudioObjectPropertyAddress(
            mSelector: selector,
            mScope: kAudioObjectPropertyScopeOutput,
            mElement: kAudioObjectPropertyElementMain
        )
    }
}

final class SystemTap {
    private var tap = AudioObjectID(kAudioObjectUnknown)
    private var device = AudioObjectID(kAudioObjectUnknown)
    private var io: AudioDeviceIOProcID?
    private var started = false
    private var pcm: OpaquePointer?
    private(set) var sampleRate = 0.0
    private(set) var outputVolume: SystemOutputVolume?

    func start(source: CaptureSource = .muteLocal) throws {
        var property = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyTranslatePIDToProcessObject,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var pid = getpid()
        var process = AudioObjectID(kAudioObjectUnknown)
        var size = UInt32(MemoryLayout<AudioObjectID>.size)
        let processStatus = AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject), &property,
            UInt32(MemoryLayout<pid_t>.size), &pid, &size, &process
        )
        if processStatus != kAudioHardwareBadObjectError { try check(processStatus, "Resolve own audio process") }
        // A sender that hasn't registered an audio process yet has no output to exclude.
        let excluded = process == kAudioObjectUnknown ? [] : [process]

        let description = CATapDescription(stereoGlobalTapButExcludeProcesses: excluded)
        description.name = "MoonTone Direct"
        description.isPrivate = true
        switch source {
        case .muteLocal:
            description.muteBehavior = .mutedWhenTapped
            outputVolume = SystemOutputVolume()
        case .keepLocal:
            description.muteBehavior = .unmuted
            outputVolume = nil
        }
        try check(AudioHardwareCreateProcessTap(description, &tap), "Create system audio tap")

        property.mSelector = kAudioTapPropertyFormat
        var format = AudioStreamBasicDescription()
        size = UInt32(MemoryLayout<AudioStreamBasicDescription>.size)
        try check(AudioObjectGetPropertyData(tap, &property, 0, nil, &size, &format), "Read tap format")
        guard format.mFormatID == kAudioFormatLinearPCM,
              format.mFormatFlags & kAudioFormatFlagIsFloat != 0,
              format.mBitsPerChannel == 32, format.mChannelsPerFrame == 2, format.mSampleRate > 0 else {
            throw AudioFailure("Core Audio tap did not provide stereo Float32 PCM")
        }
        sampleRate = format.mSampleRate
        let aggregate: [String: Any] = [
            kAudioAggregateDeviceNameKey: "MoonTone Direct Input",
            kAudioAggregateDeviceUIDKey: UUID().uuidString,
            kAudioAggregateDeviceIsPrivateKey: true,
            kAudioAggregateDeviceTapAutoStartKey: true,
            kAudioAggregateDeviceTapListKey: [[
                kAudioSubTapUIDKey: description.uuid.uuidString,
                kAudioSubTapDriftCompensationKey: true
            ]]
        ]
        try check(AudioHardwareCreateAggregateDevice(aggregate as CFDictionary, &device), "Create capture device")
        guard let pcm = capture_ring_create() else { throw AudioFailure("Cannot allocate capture buffer") }
        self.pcm = pcm
        try check(
            AudioDeviceCreateIOProcID(device, capture_ring_io_proc, UnsafeMutableRawPointer(pcm), &io),
            "Register capture callback"
        )
        try check(AudioDeviceStart(device, io), "Start system audio capture")
        started = true
    }

    func read(into buffer: AVAudioPCMBuffer) -> Bool {
        guard let pcm, let output = buffer.floatChannelData?[0] else { return false }
        let frames = capture_ring_read(pcm, output, buffer.frameCapacity)
        if frames == 0 { return false }
        buffer.frameLength = frames
        return true
    }

    deinit {
        if started { AudioDeviceStop(device, io) }
        if let io { AudioDeviceDestroyIOProcID(device, io) }
        if let pcm { capture_ring_destroy(pcm) }
        if device != kAudioObjectUnknown { AudioHardwareDestroyAggregateDevice(device) }
        if tap != kAudioObjectUnknown { AudioHardwareDestroyProcessTap(tap) }
    }
}
