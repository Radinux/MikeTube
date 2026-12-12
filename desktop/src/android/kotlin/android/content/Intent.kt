package android.content

import android.net.Uri

/** Une intention d'Android : sur Linux, seules l'ouverture d'un lien et le partage (copié) font quelque chose. */
open class Intent(var action: String? = null, var data: Uri? = null) {
    constructor(context: Context, cls: Class<*>) : this()
    val extras = HashMap<String, Any?>()
    private var mime: String? = null
    val type: String? get() = mime
    fun setType(type: String?): Intent = apply { mime = type }
    var flags: Int = 0
    val dataString: String? get() = data?.toString()

    fun putExtra(name: String, value: String?): Intent = apply { extras[name] = value }
    fun putExtra(name: String, value: Int): Intent = apply { extras[name] = value }
    fun putExtra(name: String, value: Boolean): Intent = apply { extras[name] = value }
    fun putExtra(name: String, value: Long): Intent = apply { extras[name] = value }
    fun putExtra(name: String, value: Any?): Intent = apply { extras[name] = value }
    fun getStringExtra(name: String): String? = extras[name] as? String
    fun getBooleanExtra(name: String, def: Boolean): Boolean = extras[name] as? Boolean ?: def
    fun addFlags(f: Int): Intent = apply { flags = flags or f }
    fun setDataAndType(uri: Uri?, mime: String?): Intent = apply { data = uri; this.mime = mime }
    fun setPackage(name: String?): Intent = this

    companion object {
        const val ACTION_VIEW = "android.intent.action.VIEW"
        const val ACTION_SEND = "android.intent.action.SEND"
        const val ACTION_CHOOSER = "android.intent.action.CHOOSER"
        const val EXTRA_TEXT = "android.intent.extra.TEXT"
        const val EXTRA_SUBJECT = "android.intent.extra.SUBJECT"
        const val EXTRA_INTENT = "android.intent.extra.INTENT"
        const val FLAG_ACTIVITY_NEW_TASK = 0x10000000
        const val FLAG_GRANT_READ_URI_PERMISSION = 1
        const val FLAG_IMMUTABLE = 0x04000000
        const val FLAG_MUTABLE = 0x02000000
        const val FLAG_UPDATE_CURRENT = 0x08000000
        fun createChooser(target: Intent, title: CharSequence?): Intent = target
    }
}
