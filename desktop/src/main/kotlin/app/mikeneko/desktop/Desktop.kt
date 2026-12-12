package app.mikeneko.desktop

import android.content.Intent
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow

/** Ce que l'appli attend du système (dossiers, messages, liens, retour), version Linux. */
object Desktop {
    private val home = System.getProperty("user.home")

    /** `~/.local/share/MikeTune` (miketune.data : un autre dossier, pour --snapshot). */
    val dataDir: File by lazy {
        (System.getProperty("miketune.data")?.let(::File)
            ?: File(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.local/share", "MikeTune")).apply { mkdirs() }
    }

    val cacheDir: File by lazy {
        File(System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.cache", "MikeTune").apply { mkdirs() }
    }

    /** Première ouverture de MikeTune sur ce PC (pour « Quoi de neuf » et le tuto). */
    val installedAt: Long by lazy {
        val mark = File(dataDir, "installe")
        if (!mark.exists()) mark.writeText(System.currentTimeMillis().toString())
        mark.readText().trim().toLongOrNull() ?: 0L
    }

    /** Redessiner toute l'interface (changement de langue) : la racine relit ce compteur. */
    val generation = MutableStateFlow(0)
    fun recreate() { generation.value++ }

    /** Le message en cours (Toast d'Android), montré par la racine puis vidé. */
    val toasts = MutableStateFlow<String?>(null)
    fun toast(text: String) { toasts.value = text }

    /** Un lien à ouvrir (ACTION_VIEW) : le navigateur ; un partage (ACTION_SEND) : copié dans le presse-papiers. */
    fun open(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString?.let { url -> runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) } }
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
            }
        }
    }

    /** Les BackHandler actifs, du plus ancien au plus récent : Échap déclenche le dernier qui est actif. */
    class BackEntry(val enabled: Boolean, val onBack: () -> Unit)
    val backStack = CopyOnWriteArrayList<BackEntry>()

    fun back(): Boolean {
        val entry = backStack.lastOrNull { it.enabled } ?: return false
        entry.onBack()
        return true
    }
}
