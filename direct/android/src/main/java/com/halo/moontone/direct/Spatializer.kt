package com.halo.moontone.direct

internal class NativeSpatializer : AutoCloseable {
    private var handle = create()
    private var wasSpatialized = false

    private external fun create(): Long
    private external fun process(
        handle: Long,
        input: ShortArray,
        output: FloatArray,
        dirX: Float,
        dirY: Float,
        dirZ: Float,
        spatialBlend: Float,
        gain: Float
    ): Boolean
    private external fun reset(handle: Long)
    private external fun destroy(handle: Long)

    fun isAvailable(): Boolean = handle != 0L

    fun mix(sum: FloatArray, input: ShortArray, scratch: FloatArray, gain: Float, position: SpatialPosition) {
        val params = position.toBinauralParams()
        if (params == null || handle == 0L) {
            if (wasSpatialized && handle != 0L) {
                reset(handle)
                wasSpatialized = false
            }
            StereoMix.add(sum, input, gain, 0f)
            return
        }
        val ok = process(
            handle = handle,
            input = input,
            output = scratch,
            dirX = params.dirX,
            dirY = params.dirY,
            dirZ = params.dirZ,
            spatialBlend = params.spatialBlend,
            gain = gain * params.distanceGain
        )
        if (ok) {
            wasSpatialized = true
            for (i in sum.indices) sum[i] += scratch[i]
        } else {
            StereoMix.add(sum, input, gain, 0f)
        }
    }

    override fun close() {
        val current = handle
        handle = 0L
        if (current != 0L) destroy(current)
    }

    companion object {
        init {
            System.loadLibrary("phonon")
            System.loadLibrary("direct-decoder")
        }
    }
}
