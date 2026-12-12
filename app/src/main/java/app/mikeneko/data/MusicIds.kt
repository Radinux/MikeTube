package app.mikeneko.data

// Les outils de la musique sans rien d'Android (sortis de Music.kt pour la version Linux, desktop/) :
// identifiants des adresses YouTube, noms d'artiste, comparaison de titres.

/** Un album ou une playlist trouvé sur YouTube Music. */
data class MusicCollection(
    val url: String,
    val title: String,
    val artist: String,
    val thumbnail: String?,
    val count: Long = -1,
    /** L'album sur YouTube Music (`MPREb_…`, 4.0.0) : sa page, sans confusion de titre. */
    val albumId: String? = null,
    /** L'artiste sur YouTube Music (`UC…`). */
    val artistId: String? = null,
)

internal val VIDEO_ID = Regex("[?&]v=([\\w-]{11})|youtu\\.be/([\\w-]{11})|/shorts/([\\w-]{11})")
internal val LIST_ID = Regex("[?&]list=([\\w-]+)")

/** L'identifiant (11 caractères) d'une vidéo YouTube, ou null (fichier local…). */
fun videoIdOf(url: String): String? = VIDEO_ID.find(url)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

/** Deux adresses désignent le même morceau (music.youtube.com, paramètres en plus…). */
fun sameTrack(a: String?, b: String?): Boolean {
    if (a == null || b == null) return false
    if (a == b) return true
    val id = videoIdOf(a) ?: return false
    return id == videoIdOf(b)
}

/** L'identifiant d'une playlist (list=…), ou null. */
internal fun playlistIdOf(url: String): String? = LIST_ID.find(url)?.groupValues?.get(1)

/** Pour comparer des noms sans tenir compte des majuscules, des accents ni de la ponctuation. */
internal fun folded(text: String): String =
    java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()

/**
 * Le nom d'artiste tel qu'il doit s'afficher : sans « - Topic » (chaînes automatiques de YouTube) ni
 * « VEVO » (4.0.0, « ArtisteVEVO » → « Artiste » ; « TaylorSwiftVEVO » → « Taylor Swift »).
 */
fun cleanArtist(name: String): String {
    var n = name.trim().replace(TOPIC, "").trim()
    if (n.length > 4 && n.endsWith("VEVO")) {
        n = n.removeSuffix("VEVO").trim()
        // Un nom collé (« TaylorSwift ») : les mots reviennent à chaque majuscule après une minuscule
        if (' ' !in n) n = n.replace(CAMEL, "$1 $2")
    }
    return n.ifEmpty { name.trim() }
}

private val TOPIC = Regex("\\s+[-–—]\\s+(Topic|Thema|Tema|Sujet|Tópico|Argomento|Onderwerp|Temat)$", RegexOption.IGNORE_CASE)
private val CAMEL = Regex("(\\p{Ll})(\\p{Lu})")
