package app.mikeneko.data

/**
 * L'ordre d'une playlist, entre ici et le compte YouTube (4.5.0). YouTube met un ajout à la fin, l'appli en tête :
 * l'ordre de chaque côté se compare à celui que le compte avait à la dernière synchro (la base), et le côté qui a
 * changé gagne. Le même calcul que `linux/core/src/order.rs`.
 */
internal object SyncOrder {
    /**
     * L'ordre que les deux côtés doivent avoir. [local] et [remote] : les morceaux qu'ils ont maintenant ; [base] :
     * null si l'ordre n'a jamais été retenu (celui d'ici gagne) ; [fresh] : les ajouts faits sur le compte.
     */
    fun target(local: List<String>, remote: List<String>, base: List<String>?, fresh: Set<String>): List<String> {
        val there = newestFirst(remote, fresh)
        return if (base == null || changed(local, base)) merge(local, there) else merge(there, local)
    }

    /** Les morceaux que [list] et [base] ont en commun ne sont plus dans le même ordre. */
    fun changed(list: List<String>, base: List<String>): Boolean {
        val a = list.toHashSet()
        val b = base.toHashSet()
        return list.filter { it in b } != base.filter { it in a }
    }

    /** Ceux que YouTube a mis à la fin (du plus ancien au plus récent) passent en tête, le plus récent d'abord. */
    private fun newestFirst(remote: List<String>, fresh: Set<String>): List<String> {
        val added = remote.takeLastWhile { it in fresh }
        return if (added.size == remote.size) remote else added.reversed() + remote.dropLast(added.size)
    }

    /** [first], avec ce que seul [second] a : après le même morceau que dans [second] (en tête s'il est avant tous). */
    fun merge(first: List<String>, second: List<String>): List<String> {
        val known = first.toHashSet()
        val out = ArrayList<String>()
        val after = HashMap<String, MutableList<String>>()
        var anchor: String? = null
        for (key in second) {
            if (key in known) anchor = key else anchor?.let { after.getOrPut(it) { ArrayList() } += key } ?: out.add(key)
        }
        for (key in first) {
            out += key
            after.remove(key)?.let(out::addAll)
        }
        return out
    }

    /** Un déplacement : le morceau, et celui devant lequel il va (null : à la fin). */
    data class Move(val key: String, val before: String?)

    /** Le moins de déplacements possible de [now] à [wanted] (les mêmes morceaux), à faire dans cet ordre. */
    fun moves(now: List<String>, wanted: List<String>): List<Move> {
        val place = now.withIndex().associate { (i, k) -> k to i }
        val places = wanted.mapNotNull { place[it] }
        if (places.size != wanted.size || wanted.size != now.size) return emptyList()
        // La plus longue suite déjà dans l'ordre ne bouge pas
        val ends = ArrayList<Int>()
        val previous = IntArray(places.size) { -1 }
        for (i in places.indices) {
            val at = ends.binarySearch { places[it].compareTo(places[i]) }.let { if (it < 0) -it - 1 else it }
            if (at > 0) previous[i] = ends[at - 1]
            if (at == ends.size) ends += i else ends[at] = i
        }
        val still = HashSet<Int>()
        var i = ends.lastOrNull() ?: -1
        while (i >= 0) {
            still += i
            i = previous[i]
        }
        return wanted.indices.reversed().filter { it !in still }.map { Move(wanted[it], wanted.getOrNull(it + 1)) }
    }

    /** [list] une fois les déplacements faits. */
    fun moved(list: List<String>, moves: List<Move>): List<String> {
        val out = list.toMutableList()
        for ((key, before) in moves) {
            out.remove(key)
            val at = before?.let(out::indexOf)?.takeIf { it >= 0 } ?: out.size
            out.add(at, key)
        }
        return out
    }
}
