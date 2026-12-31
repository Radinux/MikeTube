package app.mikeneko.player

/** Jumeau Linux : les préréglages audio (même liste que l'appli). Pas encore appliqués au son sur Linux. */
enum class AudioPreset(val id: String, val speed: Float) {
    Normal("normal", 1f),
    Slowed("slowed", 0.9f),
    UltraSlowed("ultra_slowed", 0.7f),
    SpedUp("sped_up", 1.18f),
    Nightcore("nightcore", 1.24f),
    Spatial("spatial", 1f),
    EightD("8d", 1f),
    BassBoost("bass_boost", 1f),
    DeepBass("deep_bass", 1f),
    XstrmBass("xstrm_bass", 1f),
    Crispy("crispy", 1f),
    VBalance("v_balance", 1f),
    Vocal("vocal", 1f),
    Warm("warm", 1f),
    Wide("wide", 1f),
    Muffled("muffled", 1f),
    OldRadio("old_radio", 1f),
    LoFi("lofi", 0.96f);

    companion object {
        fun of(id: String?): AudioPreset = if (id == "ultra_bass") DeepBass else entries.firstOrNull { it.id == id } ?: Normal
    }
}

object AudioEffects {
    @Volatile var preset: AudioPreset = AudioPreset.Normal
    @Volatile var musicPlaying: Boolean = false
}
