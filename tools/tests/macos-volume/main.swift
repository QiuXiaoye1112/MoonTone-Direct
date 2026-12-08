var volume = SendVolume()
let original: [Float] = [0.75, -0.75, 0.75, -0.75]
var pcm = original
volume.apply(to: &pcm, gain: 1)
precondition(pcm == original)

volume.apply(to: &pcm, gain: 0.5)
precondition(pcm == [0.5625, -0.5625, 0.375, -0.375])

pcm = original
volume.apply(to: &pcm, gain: 0)
precondition(pcm == [0.1875, -0.1875, 0, 0])

pcm = original
volume.apply(to: &pcm, gain: 0)
precondition(pcm.allSatisfy { $0 == 0 })

volume = SendVolume(gain: 0.5)
pcm = original
volume.apply(to: &pcm, gain: 0.5)
precondition(pcm == [0.375, -0.375, 0.375, -0.375])
print("PASS Full volume, stereo ramp, mute and a single system output gain")
