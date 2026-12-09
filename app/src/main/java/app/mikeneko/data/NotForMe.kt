package app.mikeneko.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Les morceaux écartés d'un appui sur la croix du lecteur (4.3.2, « Pas pour moi ») : ils ne sont plus proposés
 * pendant [DAYS] jours (« Pour toi », les mix, les radios et la lecture automatique), puis reviennent. Gardés
 * sur le téléphone (morceau → fin de l'écart).
 */
object NotForMe {
    const val DAYS = 30
    private const val PREFS = "pas_pour_moi"
    private const val MS = DAYS * 86_400_000L

    private val until = HashMap<String, Long>()
    private var prefs: android.content.SharedPreferences? = null

    private val _version = MutableStateFlow(0)
    /** Change à chaque morceau écarté ou rendu : les propositions sont recalculées. */
    val version: StateFlow<Int> = _version.asStateFlow()

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        val now = System.currentTimeMillis()
        synchronized(until) {
            p.all.forEach { (key, value) -> (value as? Long)?.takeIf { it > now }?.let { until[key] = it } }
        }
        // Les écarts finis partent
        val expired = p.all.filter { (it.value as? Long ?: 0L) <= now }.keys
        if (expired.isNotEmpty()) p.edit().apply { expired.forEach(::remove) }.apply()
    }

    /** Écarte [url] pour [DAYS] jours. */
    fun hide(url: String) {
        val key = trackKey(url)
        val end = System.currentTimeMillis() + MS
        synchronized(until) { until[key] = end }
        prefs?.edit()?.putLong(key, end)?.apply()
        _version.value++
    }

    /** Rend [url] (de nouveau proposé). */
    fun show(url: String) {
        val key = trackKey(url)
        synchronized(until) { until.remove(key) }
        prefs?.edit()?.remove(key)?.apply()
        _version.value++
    }

    fun hidden(url: String): Boolean {
        val end = synchronized(until) { until[trackKey(url)] } ?: return false
        return end > System.currentTimeMillis()
    }

    /** Sans les morceaux écartés. */
    fun <T> List<T>.withoutHidden(url: (T) -> String): List<T> = if (until.isEmpty()) this else filterNot { hidden(url(it)) }
}
