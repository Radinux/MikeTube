package app.mikeneko.data

import android.content.Context

/** Pas de compte YouTube dans cette version pour ordinateur. */
object AccountSync {
    suspend fun freshen(context: Context, localId: String) = Unit
    fun forget(context: Context) = Unit
    fun linked(context: Context, music: Boolean): Set<String> = emptySet()
}
