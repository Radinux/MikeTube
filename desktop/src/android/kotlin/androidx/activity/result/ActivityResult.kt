package androidx.activity.result

import android.net.Uri

/** Ce qu'on lance pour obtenir un résultat (fichier choisi…). */
abstract class ActivityResultLauncher<I> {
    abstract fun launch(input: I)
}

class PickVisualMediaRequest(val type: androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.VisualMediaType = androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)

/** Sur Linux, chaque contrat ouvre le sélecteur de fichiers du bureau (ou accorde la permission). */
interface DesktopContract<I, O> {
    fun run(input: I): O
}

internal fun pickFile(title: String, save: Boolean = false, suggested: String? = null, extensions: List<String> = emptyList()): Uri? {
    val dialog = java.awt.FileDialog(null as java.awt.Frame?, title, if (save) java.awt.FileDialog.SAVE else java.awt.FileDialog.LOAD)
    if (suggested != null) dialog.file = suggested
    if (extensions.isNotEmpty()) dialog.setFilenameFilter { _, name -> extensions.any { name.lowercase().endsWith(it) } }
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return Uri.fromFile(java.io.File(dialog.directory, name))
}
