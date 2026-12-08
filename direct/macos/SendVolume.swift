struct SendVolume {
    private var previous: Float

    init(gain: Float = 1) { previous = gain }

    // Fade system volume changes over one stereo Opus frame, outside the capture callback.
    mutating func apply(to pcm: inout [Float], gain next: Float) {
        if previous == 1 && next == 1 { return }
        let step = (next - previous) / Float(pcm.count / 2)
        for offset in stride(from: 0, to: pcm.count, by: 2) {
            let level = previous + step * Float(offset / 2 + 1)
            pcm[offset] *= level
            pcm[offset + 1] *= level
        }
        previous = next
    }
}
