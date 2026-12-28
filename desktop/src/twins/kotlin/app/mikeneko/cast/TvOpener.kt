package app.mikeneko.cast

import android.content.Context
import java.io.Closeable

/** Jumeau Linux : pas de cast depuis cette version, donc pas de TV à ouvrir. */
object TvOpener {
    enum class Result { Opened, NeedsCode, Unreachable }
    suspend fun open(context: Context, device: CastDevice) = Result.Unreachable
    suspend fun askCode(context: Context, device: CastDevice): TvRemoteLink.Pairing? = null
    suspend fun pair(context: Context, device: CastDevice, pairing: TvRemoteLink.Pairing, code: String) = false
}

object TvRemoteLink {
    class Pairing : Closeable { override fun close() = Unit }
}
