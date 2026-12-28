package app.mikeneko.data

import android.content.Context

/**
 * Le recalage des paroles synchronisées, par morceau (2.24.0), en ms ajoutées aux temps des lignes :
 * sur LRCLIB, une même version mal calée est parfois recopiée sur toutes les autres (vu : 13 s de
 * retard). Gardé sur l'appareil ; ceux qui copient sa lecture prennent le sien (4.14.1, voir NearbyPlay).
 */
object LyricsOffsets {
    private const val PREFS = "paroles_decalage"
    const val LIMIT = 120_000L
    /** Monte à chaque changement, d'où qu'il vienne. */
    val changes = kotlinx.coroutines.flow.MutableStateFlow(0)

    fun get(context: Context, track: String): Long = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(track, 0L)

    fun set(context: Context, track: String, ms: Long) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (ms == 0L) edit.remove(track) else edit.putLong(track, ms.coerceIn(-LIMIT, LIMIT))
        edit.apply()
        changes.value++
    }
}
