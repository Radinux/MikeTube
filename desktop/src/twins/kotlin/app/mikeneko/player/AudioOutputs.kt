package app.mikeneko.player

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Jumeau Linux : la sortie audio est celle du bureau (réglages son du système). */
object AudioOutputs {
    enum class Kind { Speaker, Wired, Bluetooth }
    data class Output(val kind: Kind, val name: String)
    val current: StateFlow<Output> = MutableStateFlow(Output(Kind.Speaker, "Linux"))
    fun watch(context: Context) = Unit
    fun openSwitcher(context: Context) = Unit
    fun openBluetoothSettings(context: Context) = Unit
}
