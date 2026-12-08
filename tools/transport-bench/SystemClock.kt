package android.os

// Drive the unmodified Android Stream with the benchmark's playback clock.
object SystemClock {
    var now = 0L
    fun elapsedRealtime() = now
}
