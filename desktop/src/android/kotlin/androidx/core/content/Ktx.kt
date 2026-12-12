package androidx.core.content

import android.content.SharedPreferences

inline fun SharedPreferences.edit(commit: Boolean = false, action: SharedPreferences.Editor.() -> Unit) {
    val editor = edit()
    action(editor)
    if (commit) editor.commit() else editor.apply()
}

object ContextCompat {
    fun checkSelfPermission(context: android.content.Context, permission: String) = android.content.pm.PackageManager.PERMISSION_GRANTED
}
