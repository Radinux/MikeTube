package app.mikeneko.player

// Jumeaux Linux de ce qui écoute le son sur Android (spectre, battements, volume stable) : rien à écouter encore.

object AudioSpectrum {
    const val BANDS = 40
    @Volatile var listening = false
    fun watch(who: Any, on: Boolean) { listening = on }
    @Volatile var sampleRate = 48_000
    @Volatile var written = 0L
    @Volatile var epoch = 0
    fun bandsAt(end: Long, out: FloatArray, steps: Float = 1f, dry: Boolean = false) = out.fill(0f)
}

object BeatDetector {
    @Volatile var tempo = 0f
    fun take(playhead: Long): Float = 0f
}

object StableVolume {
    val supported: Boolean get() = false
}
