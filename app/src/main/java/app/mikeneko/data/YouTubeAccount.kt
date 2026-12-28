package app.mikeneko.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.mikeneko.settings.AppLocale
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Le compte YouTube (4.3.0), facultatif : on se connecte dans une WebView (la vraie page de connexion de
 * Google), l'appli garde les cookies du compte et signe ses appels InnerTube avec (`SAPISIDHASH`, comme le
 * site). Ils servent à la synchro ([AccountSync]) et aux recommandations du compte ; la lecture des vidéos et
 * de la musique se charge sans le compte ; l'historique part, vidéos ([AccountHistory]) et morceaux ([AccountListens]).
 *
 * Les cookies sont chiffrés par une clé du Keystore d'Android (qui ne quitte pas le téléphone) : ni la
 * sauvegarde, ni la synchro, ni le coffre GitHub ne les emportent. Ceux de la WebView sont effacés sitôt lus.
 * Ce que YouTube renvoie en `Set-Cookie` les remplace, comme dans un navigateur.
 */
object YouTubeAccount {
    /** [banner] : celle de la chaîne du compte (null : pas de chaîne, pas de bannière, ou pas encore lue). */
    data class Account(val name: String, val handle: String?, val avatar: String?, val banner: String? = null)

    sealed interface State {
        data object Out : State
        data class In(val account: Account) : State
    }

    private val _state = MutableStateFlow<State>(State.Out)
    val state: StateFlow<State> = _state.asStateFlow()

    val signedIn: Boolean get() = _state.value is State.In

    /** La page de connexion ; [music] : elle revient sur YouTube Music (MikeTune), sinon sur YouTube. */
    fun signInUrl(music: Boolean): String =
        "https://accounts.google.com/ServiceLogin?service=youtube&passive=true&continue=" +
            java.net.URLEncoder.encode(if (music) "https://music.youtube.com/" else "https://www.youtube.com/", "UTF-8")

    private const val PREFS = "compte_youtube"
    private const val WEB_VERSION = "2.20251201.01.00"
    private const val MUSIC_VERSION = "1.20241127.01.00"
    private val JSON = "application/json".toMediaType()

    @Volatile private var cookies: Map<String, String> = emptyMap()
    private var prefs: android.content.SharedPreferences? = null

    /** Au lancement : relit le compte gardé (déchiffré ; une clé perdue = déconnecté). */
    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        val sealed = p.getString("cookies", null) ?: return
        val jar = runCatching { parseCookies(Vault.open(sealed)) }.getOrNull()
        if (jar == null || sapisid(jar) == null) {
            p.edit().clear().apply()
            return
        }
        cookies = jar
        NearbySync.setAccount(p.getString("id", null))
        _state.value = State.In(Account(p.getString("nom", null).orEmpty(), p.getString("pseudo", null), p.getString("avatar", null)?.let(AccountParser::largePhoto), p.getString("banniere", null)))
    }

    /**
     * La WebView est arrivée sur YouTube connectée : [cookieHeader] (ceux de youtube.com) deviennent le compte de
     * l'appli, si YouTube reconnaît bien quelqu'un. Renvoie false sinon (rien n'est gardé).
     */
    suspend fun completeSignIn(context: Context, cookieHeader: String): Boolean = withContext(Dispatchers.IO) {
        val jar = parseCookies(cookieHeader)
        if (sapisid(jar) == null) return@withContext false
        cookies = jar
        val account = runCatching { AccountParser.account(call("account/account_menu", JSONObject())) }.getOrNull()
        if (account == null) {
            cookies = emptyMap()
            return@withContext false
        }
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        save()
        prefs?.edit()?.putString("nom", account.name)?.putString("pseudo", account.handle)?.putString("avatar", account.avatar)?.apply()
        bannerAt = 0L
        _state.value = State.In(account)
        true
    }

    /** La bannière est relue toutes les heures (deux pages à charger) ; la photo et le nom, à chaque synchro complète. */
    private const val BANNER_MS = 60 * 60_000L
    @Volatile private var bannerAt = 0L

    /**
     * Le nom, la photo et la bannière du compte, relus (4.9.0) : avant, ils restaient ceux du jour de la connexion. Ce qui
     * n'a pas pu être lu ne change pas.
     */
    internal suspend fun refreshProfile() {
        val before = (_state.value as? State.In)?.account ?: return
        val read = AccountParser.account(call("account/account_menu", JSONObject())) ?: return
        val handle = read.handle ?: before.handle
        val now = android.os.SystemClock.elapsedRealtime()
        var banner = before.banner.takeIf { handle == before.handle }
        if (handle != null && (bannerAt == 0L || now - bannerAt > BANNER_MS || handle != before.handle)) {
            runCatching { YouTubeRepository.channel("https://www.youtube.com/" + if (handle.startsWith("@")) handle else "@$handle").banner }.onSuccess {
                banner = it
                bannerAt = now
            }
        }
        val account = Account(read.name, handle, read.avatar ?: before.avatar, banner)
        // Déconnecté, ou un autre compte, pendant la lecture : rien à écrire
        if (account == before || !_state.compareAndSet(State.In(before), State.In(account))) return
        prefs?.edit()?.putString("nom", account.name)?.putString("pseudo", account.handle)?.putString("avatar", account.avatar)?.putString("banniere", banner)?.apply()
    }

    /** Déconnexion : les cookies, l'état de la synchro et ceux de la WebView sont effacés. */
    fun signOut(context: Context) {
        NearbySync.setAccount(null)
        cookies = emptyMap()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        AccountSync.forget(context)
        runCatching { android.webkit.CookieManager.getInstance().removeAllCookies(null) }
        _state.value = State.Out
    }

    /** Le compte a été refusé par YouTube (déconnecté ailleurs, mot de passe changé…). */
    private fun expired() {
        NearbySync.setAccount(null)
        cookies = emptyMap()
        prefs?.edit()?.clear()?.apply()
        _state.value = State.Out
    }

    class NotSignedIn : IllegalStateException("YouTube : pas de compte")

    /**
     * Un appel InnerTube signé avec le compte. [music] : YouTube Music (`WEB_REMIX`), sinon YouTube (`WEB`).
     * [query] : des paramètres de plus dans l'adresse (les suites des pages de YouTube Music).
     */
    internal suspend fun call(endpoint: String, body: JSONObject, music: Boolean = false, query: String = ""): JSONObject {
        // Une lecture ratée (réseau qui saute, YouTube occupé) est refaite, deux fois au plus (4.7.0). Pas une
        // modification : elle a pu passer quand même.
        val read = endpoint == "browse" || endpoint == "player" || endpoint == "playlist/get_add_to_playlist"
        var tries = 0
        while (true) {
            try {
                val answer = once(endpoint, body, music, query)
                // Un changement est passé : les autres appareils du réseau sont prévenus
                if (!read && endpoint !in QUIET) NearbySync.changed(NearbySync.LISTS)
                return answer
            } catch (e: Refused) {
                // Un seul refus ne déconnecte plus (4.7.0) : les cookies ont pu changer entre-temps
                if (tries++ >= 1) {
                    expired()
                    throw NotSignedIn()
                }
            } catch (e: IOException) {
                if (!read || tries++ >= 2) throw e
            }
            delay(600L * tries)
        }
    }

    /** Ce qui ne change rien sur le compte. */
    private val QUIET = setOf("next", "search", "account/account_menu")

    /** 401 : YouTube ne reconnaît pas le compte. */
    private class Refused : IllegalStateException()

    private suspend fun once(endpoint: String, body: JSONObject, music: Boolean, query: String): JSONObject = withContext(Dispatchers.IO) {
        val jar = cookies
        val sapisid = sapisid(jar) ?: throw NotSignedIn()
        val origin = if (music) "https://music.youtube.com" else "https://www.youtube.com"
        val client = JSONObject()
            .put("clientName", if (music) "WEB_REMIX" else "WEB")
            .put("clientVersion", if (music) MUSIC_VERSION else WEB_VERSION)
            .put("hl", AppLocale.language())
            .put("gl", AppLocale.region())
        body.put("context", JSONObject().put("client", client))
        val request = Request.Builder()
            .url("$origin/youtubei/v1/$endpoint?prettyPrint=false$query")
            .post(body.toString().toRequestBody(JSON))
            .header("Cookie", jar.entries.joinToString("; ") { "${it.key}=${it.value}" })
            .header("Authorization", authorization(sapisid, origin, System.currentTimeMillis() / 1000))
            .header("X-Goog-AuthUser", "0")
            .header("X-Origin", origin)
            .header("Origin", origin)
            .header("Referer", "$origin/")
            .header("User-Agent", NewPipeDownloader.USER_AGENT)
            .header("X-YouTube-Client-Name", if (music) "67" else "1")
            .header("X-YouTube-Client-Version", if (music) MUSIC_VERSION else WEB_VERSION)
            .build()
        NewPipeDownloader.client.newCall(request).execute().use { response ->
            refresh(response.headers("Set-Cookie"))
            if (response.code == 401) throw Refused()
            if (response.code == 429 || response.code >= 500) throw IOException("YouTube : ${response.code}")
            check(response.isSuccessful) { "YouTube : ${response.code}" }
            JSONObject(response.body!!.string()).also(::identify)
        }
    }

    /** L'identifiant du compte, dit par YouTube dans ses réponses : le même sur tous les appareils ([NearbySync]). */
    private fun identify(answer: JSONObject) {
        val id = answer.optJSONObject("responseContext")?.optJSONObject("mainAppWebResponseContext")?.optString("datasyncId").orEmpty()
        val p = prefs ?: return
        if (id.isEmpty() || cookies.isEmpty() || p.getString("id", null) == id) return
        p.edit().putString("id", id).apply()
        NearbySync.setAccount(id)
    }

    /** Une adresse de suivi du lecteur (« cette vidéo est regardée »), appelée avec le compte. */
    internal suspend fun ping(url: HttpUrl, music: Boolean = false) = withContext(Dispatchers.IO) {
        check(url.isHttps && url.host.endsWith(".youtube.com")) { "pas YouTube" }
        val jar = cookies
        val sapisid = sapisid(jar) ?: throw NotSignedIn()
        val origin = if (music) "https://music.youtube.com" else "https://www.youtube.com"
        val request = Request.Builder().url(url)
            .header("Cookie", jar.entries.joinToString("; ") { "${it.key}=${it.value}" })
            .header("Authorization", authorization(sapisid, origin, System.currentTimeMillis() / 1000))
            .header("X-Goog-AuthUser", "0")
            .header("Origin", origin)
            .header("Referer", "$origin/")
            .header("User-Agent", NewPipeDownloader.USER_AGENT)
            .build()
        NewPipeDownloader.client.newCall(request).execute().use { response ->
            if (response.code == 429 || response.code >= 500) throw IOException("YouTube : ${response.code}")
            check(response.isSuccessful) { "YouTube : ${response.code}" }
            NearbySync.changed(NearbySync.HISTORY)
        }
    }

    /** Les cookies renouvelés par YouTube remplacent les anciens (comme un navigateur). */
    @Synchronized private fun refresh(setCookies: List<String>) {
        if (setCookies.isEmpty() || cookies.isEmpty()) return
        val next = HashMap(cookies)
        var changed = false
        setCookies.forEach { header ->
            val pair = header.substringBefore(';')
            val name = pair.substringBefore('=').trim()
            val value = pair.substringAfter('=', "").trim()
            if (name.isEmpty() || name !in next) return@forEach // seulement ceux du compte, pas les cookies de suivi
            if (value.isEmpty() || header.contains("Max-Age=0", ignoreCase = true)) return@forEach
            if (next[name] != value) {
                next[name] = value
                changed = true
            }
        }
        if (changed) {
            cookies = next
            save()
        }
    }

    private fun save() {
        val header = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        prefs?.edit()?.putString("cookies", Vault.seal(header))?.apply()
    }

    // ---- la signature, comme le site de YouTube

    internal fun parseCookies(header: String): Map<String, String> =
        header.split(';').mapNotNull { part ->
            val name = part.substringBefore('=').trim()
            val value = part.substringAfter('=', "").trim()
            if (name.isEmpty() || value.isEmpty()) null else name to value
        }.toMap(LinkedHashMap())

    internal fun sapisid(jar: Map<String, String>): String? = jar["SAPISID"] ?: jar["__Secure-3PAPISID"]

    /** `SAPISIDHASH <horodatage>_<sha1("horodatage SAPISID origine")>`. */
    internal fun authorization(sapisid: String, origin: String, seconds: Long): String {
        val digest = MessageDigest.getInstance("SHA-1").digest("$seconds $sapisid $origin".toByteArray())
        return "SAPISIDHASH ${seconds}_" + digest.joinToString("") { "%02x".format(it) }
    }

    /** Le coffre des cookies : AES-GCM, la clé dans le Keystore d'Android. */
    private object Vault {
        private const val ALIAS = "mikeneko_compte_youtube"

        private fun key(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            return generator.generateKey()
        }

        fun seal(text: String): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val out = cipher.iv + cipher.doFinal(text.toByteArray())
            return Base64.encodeToString(out, Base64.NO_WRAP)
        }

        fun open(sealed: String): String {
            val bytes = Base64.decode(sealed, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            return String(cipher.doFinal(bytes, 12, bytes.size - 12))
        }
    }
}

/**
 * La lecture des réponses de YouTube pour le compte (à part, pour les tests JVM). YouTube mélange les anciens
 * « renderers » (`playlistVideoRenderer`, `videoRenderer`, `channelRenderer`) et les nouveaux modèles
 * (`lockupViewModel`, fin 2025) : on cherche les uns et les autres partout dans l'arbre.
 */
internal object AccountParser {
    private val CLOCK = Regex("^\\d{1,2}(:\\d{2}){1,2}$")

    fun account(root: JSONObject): YouTubeAccount.Account? {
        val header = find(root, "activeAccountHeaderRenderer").firstOrNull() ?: return null
        val name = text(header.optJSONObject("accountName")) ?: return null
        val handle = text(header.optJSONObject("channelHandle"))
        val avatar = header.optJSONObject("accountPhoto")?.optJSONArray("thumbnails")?.let { it.optJSONObject(it.length() - 1) }?.optString("url")?.ifEmpty { null }
        return YouTubeAccount.Account(name, handle, avatar?.let(::largePhoto))
    }

    /** La photo du compte en 512 px (« …=s88-c-k… » : elle était floue en grand). */
    fun largePhoto(url: String): String = url.replace(Regex("=s\\d+(?=-|$)"), "=s512")

    /** Les vidéos d'une page (playlist, accueil), dans l'ordre, sans shorts ni directs en double. */
    fun videos(root: JSONObject): List<VideoItem> {
        val out = ArrayList<VideoItem>()
        walk(root) { key, o ->
            when (key) {
                "lockupViewModel" -> lockupVideo(o)?.let(out::add)
                "playlistVideoRenderer", "videoRenderer", "gridVideoRenderer", "compactVideoRenderer" -> rendererVideo(o)?.let(out::add)
                else -> return@walk true
            }
            false
        }
        return out.distinctBy { it.url }
    }

    /** Un jour de l'historique : son titre, ses vidéos (ni shorts ni directs) et la part regardée de chacune (0…1). */
    class Day(val title: String, val videos: List<VideoItem>, val watched: Map<String, Float>)

    /** Les jours d'une page de l'historique (`FEhistory`), le plus récent d'abord. */
    fun history(root: JSONObject): List<Day> = find(root, "itemSectionRenderer").map { section ->
        val watched = HashMap<String, Float>()
        find(section, "lockupViewModel").forEach { card ->
            val id = card.optString("contentId").ifEmpty { null } ?: return@forEach
            find(card, "thumbnailOverlayProgressBarViewModel").firstOrNull()?.optInt("startPercent", 0)?.takeIf { it > 0 }?.let { watched[id] = it / 100f }
        }
        find(section, "videoRenderer").forEach { card ->
            val id = card.optString("videoId").ifEmpty { null } ?: return@forEach
            find(card, "thumbnailOverlayResumePlaybackRenderer").firstOrNull()?.optInt("percentDurationWatched", 0)?.takeIf { it > 0 }?.let { watched[id] = it / 100f }
        }
        val title = section.optJSONObject("header")?.optJSONObject("itemSectionHeaderRenderer")?.optJSONObject("title")
        Day(text(title).orEmpty(), videos(section), watched)
    }

    /** Les chaînes d'une page (les abonnements, `FEchannels`). */
    fun channels(root: JSONObject): List<Subscription> {
        val out = ArrayList<Subscription>()
        walk(root) { key, o ->
            when (key) {
                "channelRenderer", "gridChannelRenderer" -> {
                    val id = o.optString("channelId").ifEmpty { null }
                    val name = text(o.optJSONObject("title"))
                    if (id != null && name != null) out += Subscription(name, "https://www.youtube.com/channel/$id", id, thumb(o.optJSONObject("thumbnail")))
                }
                "lockupViewModel" -> {
                    if (o.optString("contentType") != "LOCKUP_CONTENT_TYPE_CHANNEL") return@walk true
                    val id = o.optString("contentId").ifEmpty { null }
                    val name = o.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")?.optJSONObject("title")?.optString("content")?.ifEmpty { null }
                    if (id != null && name != null) out += Subscription(name, "https://www.youtube.com/channel/$id", id, firstImage(o))
                }
                else -> return@walk true
            }
            false
        }
        return out.distinctBy { it.channelId }
    }

    /** Les playlists du compte (la fenêtre « Enregistrer dans… ») : identifiant → nom, sans « À regarder plus tard ». */
    fun ownPlaylists(root: JSONObject): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        walk(root) { key, o ->
            if (key != "playlistAddToOptionRenderer") return@walk true
            val id = o.optString("playlistId")
            val title = text(o.optJSONObject("title"))
            if (id.isNotEmpty() && id != "WL" && id != "LL" && title != null) out[id] = title
            false
        }
        return out
    }

    /**
     * La liste d'une page de playlist de YouTube Music, ou de sa suite (4.5.1) : elle seule. Sous les morceaux, la
     * page a aussi des suggestions, avec leur propre suite : lues avant comme des morceaux de la playlist.
     */
    fun shelf(root: JSONObject): JSONObject =
        listOf("musicPlaylistShelfRenderer", "musicPlaylistShelfContinuation", "appendContinuationItemsAction").firstNotNullOfOrNull { find(root, it).firstOrNull() } ?: JSONObject()

    /** La place de chaque vidéo d'une page de playlist (identifiant → `setVideoId`), pour pouvoir la déplacer. */
    fun places(root: JSONObject): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        walk(root) { key, o ->
            val id = when (key) {
                "musicResponsiveListItemRenderer" -> o.optJSONObject("playlistItemData")?.optString("videoId")
                "playlistVideoRenderer" -> o.optString("videoId")
                "lockupViewModel" -> o.optString("contentId")
                else -> return@walk true
            }
            val place = o.optJSONObject("playlistItemData")?.optString("playlistSetVideoId")?.ifEmpty { null } ?: placeIn(o)
            if (!id.isNullOrEmpty() && place != null) out.putIfAbsent(id, place)
            false
        }
        return out
    }

    /** Le premier `setVideoId` de l'arbre (dans une carte, il est au fond de son menu « Retirer de… »). */
    private fun placeIn(node: Any?): String? = when (node) {
        is JSONObject -> node.optString("setVideoId").ifEmpty { null } ?: node.keys().asSequence().firstNotNullOfOrNull { placeIn(node.opt(it)) }
        is JSONArray -> (0 until node.length()).firstNotNullOfOrNull { placeIn(node.opt(it)) }
        else -> null
    }

    /** La place donnée à chaque vidéo d'un ajout groupé (vide si YouTube ne dit pas laquelle est laquelle). */
    fun addedPlaces(root: JSONObject): Map<String, String> =
        find(root, "playlistEditVideoAddedResultData").mapNotNull { o ->
            val id = o.optString("videoId").ifEmpty { null } ?: return@mapNotNull null
            o.optString("setVideoId").ifEmpty { null }?.let { id to it }
        }.toMap()

    /** L'identifiant de la playlist que `playlist/create` vient de créer. */
    fun createdPlaylist(root: JSONObject): String? = root.optString("playlistId").ifEmpty { null }

    /**
     * La suite d'une page : le premier jeton, dans l'ordre de la page (celui de la liste ; un second, plus bas,
     * mène à d'autres étagères). `continuationCommand` (dans `continuationItemRenderer` ou, fin 2025,
     * `continuationItemViewModel`, où il en enveloppe un autre) ou l'ancien `nextContinuationData`.
     */
    fun continuation(root: JSONObject): String? {
        var token: String? = null
        walk(root) { key, o ->
            if (token != null) return@walk false
            when (key) {
                "continuationCommand" -> o.optString("token").ifEmpty { null }?.let { token = it }
                "nextContinuationData" -> o.optString("continuation").ifEmpty { null }?.let { token = it }
            }
            token == null
        }
        return token
    }

    private fun lockupVideo(o: JSONObject): VideoItem? {
        if (o.optString("contentType") != "LOCKUP_CONTENT_TYPE_VIDEO") return null
        val id = o.optString("contentId").ifEmpty { null } ?: return null
        val meta = o.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel") ?: return null
        val title = meta.optJSONObject("title")?.optString("content")?.ifEmpty { null } ?: return null
        val parts = meta.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
            ?.optJSONObject(0)?.optJSONArray("metadataParts")?.optJSONObject(0)?.optJSONObject("text")
        val channel = parts?.optString("content").orEmpty()
        val channelId = parts?.let { firstBrowseId(it) }
        var duration = -1L
        walk(o.optJSONObject("contentImage") ?: JSONObject()) { key, x ->
            if (key == "thumbnailBadgeViewModel") {
                val t = x.optString("text").trim()
                if (CLOCK.matches(t)) duration = YTMusicParser.seconds(t)
                return@walk false
            }
            true
        }
        return VideoItem(
            url = "https://www.youtube.com/watch?v=$id",
            title = title,
            channel = channel,
            thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
            durationSec = duration,
            channelId = channelId?.takeIf { it.startsWith("UC") },
        )
    }

    private fun rendererVideo(o: JSONObject): VideoItem? {
        val id = o.optString("videoId").ifEmpty { null } ?: return null
        val title = text(o.optJSONObject("title")) ?: return null
        val byline = o.optJSONObject("shortBylineText") ?: o.optJSONObject("ownerText") ?: o.optJSONObject("longBylineText")
        val duration = o.optString("lengthSeconds").toLongOrNull()
            ?: text(o.optJSONObject("lengthText"))?.takeIf { CLOCK.matches(it) }?.let(YTMusicParser::seconds)
            ?: -1L
        return VideoItem(
            url = "https://www.youtube.com/watch?v=$id",
            title = title,
            channel = text(byline).orEmpty(),
            thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
            durationSec = duration,
            channelId = byline?.let { firstBrowseId(it) }?.takeIf { it.startsWith("UC") },
        )
    }

    private fun firstBrowseId(o: JSONObject): String? {
        var id: String? = null
        walk(o) { key, x ->
            if (id == null && key == "browseEndpoint") id = x.optString("browseId").ifEmpty { null }
            id == null
        }
        return id
    }

    private fun firstImage(o: JSONObject): String? {
        var url: String? = null
        walk(o) { key, x ->
            if (url == null && key == "image") {
                url = x.optJSONArray("sources")?.let { it.optJSONObject(it.length() - 1) }?.optString("url")?.ifEmpty { null }
            }
            url == null
        }
        return url?.let { if (it.startsWith("//")) "https:$it" else it }
    }

    private fun thumb(o: JSONObject?): String? =
        o?.optJSONArray("thumbnails")?.let { it.optJSONObject(it.length() - 1) }?.optString("url")?.ifEmpty { null }
            ?.let { if (it.startsWith("//")) "https:$it" else it }

    /** `simpleText`, ou les `runs` mis bout à bout. */
    private fun text(o: JSONObject?): String? {
        if (o == null) return null
        o.optString("simpleText").ifEmpty { null }?.let { return it }
        o.optString("content").ifEmpty { null }?.let { return it }
        val runs = o.optJSONArray("runs") ?: return null
        return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }.ifEmpty { null }
    }

    /** Tous les objets [key] de l'arbre. */
    fun find(root: Any?, key: String): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        walk(root) { k, o ->
            if (k == key) {
                out += o
                false
            } else true
        }
        return out
    }

    /** Parcourt l'arbre ; [visit] (clé, objet) dit s'il faut descendre dans cet objet. */
    private fun walk(node: Any?, visit: (String, JSONObject) -> Boolean) {
        when (node) {
            is JSONObject -> node.keys().forEach { k ->
                when (val v = node.opt(k)) {
                    is JSONObject -> if (visit(k, v)) walk(v, visit)
                    is JSONArray -> walk(v, visit)
                }
            }
            is JSONArray -> for (i in 0 until node.length()) {
                when (val v = node.opt(i)) {
                    is JSONObject -> walk(v, visit)
                    is JSONArray -> walk(v, visit)
                }
            }
        }
    }
}

/** Les recommandations du compte (4.3.0) : l'accueil de YouTube et celui de YouTube Music, connecté. */
object AccountHome {
    private const val PAGES = 3
    private val videos = TimedCache<List<VideoItem>>(10 * 60_000L)
    private val songs = TimedCache<List<VideoItem>>(30 * 60_000L)

    /** L'accueil de YouTube (`FEwhat_to_watch`) et ses deux pages suivantes ; [fresh] : relu. */
    suspend fun videos(fresh: Boolean = false): List<VideoItem> = videos.get("accueil", fresh) {
        val out = ArrayList<VideoItem>()
        var root = YouTubeAccount.call("browse", JSONObject().put("browseId", "FEwhat_to_watch"))
        repeat(PAGES) { page ->
            out += AccountParser.videos(root)
            if (page == PAGES - 1) return@repeat
            val token = AccountParser.continuation(root) ?: return@repeat
            root = YouTubeAccount.call("browse", JSONObject().put("continuation", token))
        }
        out.distinctBy { it.url }
    }

    /** Les morceaux de l'accueil de YouTube Music (les « sélections rapides » et les autres étagères de titres). */
    suspend fun songs(fresh: Boolean = false): List<VideoItem> = songs.get("accueil", fresh) {
        val root = YouTubeAccount.call("browse", JSONObject().put("browseId", "FEmusic_home"), music = true)
        AccountParser.find(root, "musicResponsiveListItemRenderer").mapNotNull { YTMusicParser.song(it) }.distinctBy { it.url }
    }
}
