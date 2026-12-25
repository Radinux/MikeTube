package app.mikeneko.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Les mises à jour, depuis les releases GitHub du dépôt public de l'appli (4.0.0 : Radinux/MikeTune ou
 * Radinux/MikeTube ; de 2.6.7 à 3.11, Radinux/Mikeneko ; avant, les APK étaient sur Radinux/Mikeneko-releases,
 * archivé). Aucun jeton dans l'APK.
 *
 * Au lancement et au retour dans l'appli (toutes les 4 h au plus), on demande la dernière release. Plus récente que la
 * version installée : son APK se télécharge en fond, puis s'installe **sans appui** (Android 12+,
 * l'appli se met à jour elle-même, même clé de signature) quand on quitte l'appli et que rien ne
 * joue (l'installation ferme l'appli). Il faut seulement avoir autorisé une fois Mikeneko à installer
 * des applis (« sources inconnues ») ; avant Android 12, Android demande une confirmation.
 */
object AppUpdates {
    /**
     * 4.0.0 : chaque appli a son dépôt (Radinux/MikeTune, Radinux/MikeTube ; Radinux/Mikeneko est archivé,
     * sa dernière release est MikeTune 4.0.0 pour les Mikeneko installés). Ses releases, les plus récentes
     * d'abord ; seules comptent celles dont le tag (« v4.0.1 ») et l'APK (« MikeTune-4.0.1.apk ») sont les siens.
     */
    internal val TUNE = Channel(repo = "Radinux/MikeTune", tags = listOf("v"), apks = listOf("MikeTune"))
    internal val TUBE = Channel(repo = "Radinux/MikeTube", tags = listOf("v"), apks = listOf("MikeTube"))
    /** Les releases de cette appli. */
    private val MINE = if (app.mikeneko.BuildConfig.MUSIC) TUNE else TUBE
    private val RELEASES = "https://api.github.com/repos/${MINE.repo}/releases?per_page=30"

    internal class Channel(val repo: String, val tags: List<String>, val apks: List<String>)
    /** Une vérification toutes les 4 h au plus (une par jour avant 2.12.0). */
    const val CHECK_EVERY_MS = 4 * 60 * 60_000L
    private const val OPENING_EVERY_MS = 10 * 60_000L

    /** [profileUrl] : le profil de compilation de l'APK (« .dm », même nom), s'il est publié avec lui (voir [install]). */
    data class Release(val version: String, val notes: String, val page: String, val apkUrl: String, val profileUrl: String? = null)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val version: String) : State
        data class Downloading(val release: Release, val progress: Float) : State
        /** Téléchargée : s'installe en quittant l'appli (ou tout de suite depuis les réglages). */
        data class Ready(val release: Release, val file: File) : State
        data object Installing : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    fun installedVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

    /** [a] est plus récente que [b] (« 2.1.0 » contre « 2.0.4 », chiffre par chiffre). */
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun prefs(context: Context) = context.getSharedPreferences("mises_a_jour", Context.MODE_PRIVATE)

    /** Au lancement et au retour dans l'appli : une vérification toutes les 4 h au plus. */
    fun checkIfDue(context: Context) {
        val app = context.applicationContext
        val last = prefs(app).getLong("derniere", 0L)
        if (System.currentTimeMillis() - last < CHECK_EVERY_MS) return
        check(app)
    }

    /** À l'ouverture sur TV : à chaque fois (10 min au moins entre deux), la mise à jour s'y fait tout de suite (TvUpdate). */
    fun checkAtOpening(context: Context) {
        val app = context.applicationContext
        if (_state.value is State.Ready || System.currentTimeMillis() - prefs(app).getLong("derniere", 0L) in 0 until OPENING_EVERY_MS) return
        check(app)
    }

    /** Combien de fois l'installation de cette version a été lancée à l'ouverture (elle est toujours là : sans succès). */
    fun tries(context: Context, version: String): Int =
        prefs(context).let { if (it.getString("essai_version", null) == version) it.getInt("essais", 0) else 0 }

    fun noteTry(context: Context, version: String) {
        val count = tries(context, version) + 1
        prefs(context).edit().putString("essai_version", version).putInt("essais", count).commit() // (l'appli va être fermée)
    }

    /** Vérifie maintenant (et télécharge si une version plus récente existe). */
    fun check(context: Context) {
        val app = context.applicationContext
        val busy = _state.value
        if (busy is State.Checking || busy is State.Downloading || busy is State.Installing) return
        _state.value = State.Checking
        scope.launch {
            val result = runCatching {
                prefs(app).edit().putLong("derniere", System.currentTimeMillis()).apply()
                latest()
            }
            val release = result.getOrElse {
                _state.value = State.Failed(it.message ?: it.javaClass.simpleName)
                return@launch
            }
            val installed = installedVersion(app)
            if (release == null || !newer(release.version, installed)) {
                _state.value = State.UpToDate(installed)
                return@launch
            }
            download(app, release)
        }
    }

    /**
     * La release la plus récente de cette appli (null : aucune). Aussi pour la vérification en fond
     * (Notifier). Parmi les releases publiées (pas les brouillons ni les préversions), celles dont le tag
     * et l'APK sont les siens, puis la plus haute version.
     */
    internal fun latest(): Release? {
        val request = Request.Builder().url(RELEASES).header("Accept", "application/vnd.github+json").header("User-Agent", "Mikeneko").build()
        http.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            check(response.isSuccessful) { "GitHub : ${response.code}" }
            val list = JSONArray(response.body!!.string())
            return (0 until list.length()).mapNotNull { i -> releaseFrom(list.getJSONObject(i)) }
                .reduceOrNull { best, r -> if (newer(r.version, best.version)) r else best }
        }
    }

    /** Les appareils 32 bits seulement (les TV, 4.2.0) : leur APK s'appelle « MikeTube-4.2.0-armeabi-v7a.apk ». */
    private val ONLY_32_BIT: Boolean by lazy { runCatching { android.os.Build.SUPPORTED_64_BIT_ABIS.isEmpty() }.getOrDefault(false) }
    internal const val ARM32 = "armeabi-v7a"

    /**
     * Une release de cette appli (son tag, son APK), ou null. L'APK 32 bits (« -armeabi-v7a ») n'est pris que
     * par les appareils 32 bits, qui n'ont pas de mise à jour si la release n'en a pas.
     */
    internal fun releaseFrom(json: JSONObject, channel: Channel = MINE, only32: Boolean = ONLY_32_BIT): Release? {
        if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
        val tag = json.optString("tag_name")
        val prefix = channel.tags.firstOrNull { tag.startsWith(it) && tag.getOrNull(it.length)?.isDigit() == true } ?: return null
        val assets = json.optJSONArray("assets")
        val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
            .filter { a -> a.optString("name").let { n -> n.endsWith(".apk") && channel.apks.any { n.startsWith(it) } } }
            .firstOrNull { it.optString("name").contains(ARM32) == only32 } ?: return null
        return Release(
            version = tag.removePrefix(prefix),
            notes = json.optString("body"),
            page = json.optString("html_url"),
            apkUrl = apk.getString("browser_download_url"),
            profileUrl = apk.optString("name").removeSuffix(".apk").let { name ->
                (0 until assets!!.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name") == "$name.dm" }
            }?.optString("browser_download_url"),
        )
    }

    private fun download(context: Context, release: Release) {
        val dir = File(context.cacheDir, "mises_a_jour").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // les anciennes
        val file = File(dir, "Mikeneko-${release.version}.apk")
        runCatching {
            _state.value = State.Downloading(release, 0f)
            val request = Request.Builder().url(release.apkUrl).header("User-Agent", "Mikeneko").build()
            http.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "GitHub : ${response.code}" }
                val body = response.body!!
                val total = body.contentLength().takeIf { it > 0 }
                body.byteStream().use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            if (total != null) _state.value = State.Downloading(release, done.toFloat() / total)
                        }
                    }
                }
            }
        }.onSuccess {
            downloadProfile(context, release, file)
            _state.value = State.Ready(release, file)
            Notifier.updateReady(context, release.version) // si l'appli est quittée avant de la voir
        }.onFailure {
            file.delete()
            _state.value = State.Failed(it.message ?: it.javaClass.simpleName)
        }
    }

    /**
     * Le profil à côté de l'APK (quelques Ko, Android 12+). Sans lui la mise à jour s'installe quand même : elle est
     * seulement plus lente les premières heures. Pas s'il a déjà fait échouer l'installation de cette version.
     */
    private fun downloadProfile(context: Context, release: Release, apk: File) {
        val url = release.profileUrl ?: return
        if (Build.VERSION.SDK_INT < 31 || prefs(context).getString("sans_profil", null) == release.version) return
        val file = profileOf(apk)
        runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", "Mikeneko").build()).execute().use { response ->
                check(response.isSuccessful) { "GitHub : ${response.code}" }
                file.writeBytes(response.body!!.bytes())
            }
        }.onFailure { file.delete() }
    }

    private fun profileOf(apk: File) = File(apk.path.removeSuffix(".apk") + ".dm")

    /** Mikeneko a le droit d'installer des applis (réglage Android « sources inconnues »). */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** En quittant l'appli : la mise à jour prête s'installe, si on a le droit et que rien ne joue. */
    fun installIfReady(context: Context, playing: Boolean) {
        val ready = _state.value as? State.Ready ?: return
        if (playing || !canInstall(context)) return
        install(context, ready.file)
    }

    /**
     * Installe l'APK téléchargé (sans appui sur Android 12+ : c'est une mise à jour de l'appli elle-même). Avec son
     * profil (4.8.0 / 4.5.0), Android compile l'appli dès l'installation ; sinon il attend d'être inactif, la nuit en
     * général, et d'ici là elle rame (très visible sur TV).
     */
    fun install(context: Context, file: File) {
        val app = context.applicationContext
        _state.value = State.Installing
        scope.launch {
            runCatching {
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName)
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("mikeneko.apk", 0, file.length()).use { output ->
                        file.inputStream().use { it.copyTo(output) }
                        session.fsync(output)
                    }
                    // Le même nom que l'APK, en .dm : c'est ainsi qu'Android le reconnaît
                    val profile = profileOf(file)
                    if (profile.exists()) {
                        session.openWrite("mikeneko.dm", 0, profile.length()).use { output ->
                            profile.inputStream().use { it.copyTo(output) }
                            session.fsync(output)
                        }
                        trying = file.name.removePrefix("Mikeneko-").removeSuffix(".apk")
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val result = PendingIntent.getBroadcast(app, id, Intent(app, UpdateReceiver::class.java), flags)
                    session.commit(result.intentSender)
                }
            }.onFailure { _state.value = State.Failed(it.message ?: it.javaClass.simpleName) }
        }
    }

    /** La version en cours d'installation avec son profil. */
    @Volatile private var trying: String? = null

    internal fun failed(context: Context, message: String) {
        // Peut-être à cause du profil : la prochaine fois, sans lui
        trying?.let { prefs(context).edit().putString("sans_profil", it).apply() }
        trying = null
        _state.value = State.Failed(message)
    }
}

/** La réponse d'Android à l'installation : une confirmation à montrer (avant Android 12), ou une erreur. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // l'appli est remplacée (et fermée) par la nouvelle version
            else -> AppUpdates.failed(context, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "installation refusée")
        }
    }
}
