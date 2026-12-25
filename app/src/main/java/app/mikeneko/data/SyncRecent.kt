package app.mikeneko.data

import org.json.JSONObject

/**
 * Ce que l'appli vient d'envoyer au compte (4.7.0). YouTube met un moment à le montrer : relu trop tôt, un morceau
 * qu'on vient d'ajouter semblait retiré du compte (il disparaissait d'ici), et un morceau retiré revenait. Pendant
 * [TTL_MS], c'est l'envoi qui fait foi, sauf si une lecture l'a déjà confirmé.
 */
internal class SyncRecent(json: String?, private val now: Long) {
    /** Clé → heure de l'envoi, négative pour un retrait. */
    private val marks = HashMap<String, Long>()

    init {
        runCatching {
            val o = JSONObject(json ?: "{}")
            o.keys().forEach { k -> o.getLong(k).let { if (now - kotlin.math.abs(it) in 0 until TTL_MS) marks[k] = it } }
        }
    }

    fun added(keys: Collection<String>) = keys.forEach { marks[it] = now }
    fun removed(keys: Collection<String>) = keys.forEach { marks[it] = -now }
    fun isAdded(key: String) = (marks[key] ?: 0L) > 0L
    fun isRemoved(key: String) = (marks[key] ?: 0L) < 0L

    /** Une lecture du compte : ce qu'elle confirme n'a plus besoin d'être retenu. */
    fun confirm(remote: Set<String>) {
        marks.entries.removeAll { (key, at) -> (at > 0) == (key in remote) }
    }

    fun json(): String = JSONObject(marks as Map<*, *>).toString()

    /**
     * Ce que le compte a vraiment, d'après une lecture ([read]) : sans les retraits qui viennent de partir, et avec
     * ce qui y manque sans avoir été retiré : un ajout qui vient de partir, un morceau devenu indisponible ([hidden] :
     * sa ligne est là, sans titre), ou n'importe lequel si la liste n'a pas été lue jusqu'au bout.
     */
    fun settle(read: Set<String>, base: Set<String>?, local: Set<String>, hidden: Set<String> = emptySet(), complete: Boolean = true): Set<String> {
        val out = LinkedHashSet<String>()
        read.filterTo(out) { !isRemoved(it) || it in local }
        base?.forEach { if (it !in read && !isRemoved(it) && (isAdded(it) || it in hidden || (!complete && it in local))) out += it }
        return out
    }

    companion object {
        const val TTL_MS = 2 * 60_000L
    }
}
