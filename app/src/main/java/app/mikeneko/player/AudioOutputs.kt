package app.mikeneko.player

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Où sort le son du téléphone (4.4.0, le bouton « Appareils » du lecteur musique) : le haut-parleur, un
 * casque branché ou un appareil Bluetooth. Lu avec [AudioManager] (le nom des appareils sans permission
 * Bluetooth). Une appli ne peut pas connecter elle-même un appareil Bluetooth : [openSwitcher] ouvre le
 * sélecteur de sortie du système (Android 14+), sinon les réglages Bluetooth.
 */
object AudioOutputs {
    enum class Kind { Speaker, Wired, Bluetooth }
    data class Output(val kind: Kind, val name: String)

    private val _current = MutableStateFlow(Output(Kind.Speaker, ""))
    val current: StateFlow<Output> = _current.asStateFlow()

    private var watching = false

    /** Suit les branchements (une fois pour toute l'appli). */
    fun watch(context: Context) {
        if (watching) return
        watching = true
        val audio = context.applicationContext.getSystemService(AudioManager::class.java) ?: return
        refresh(audio)
        audio.registerAudioDeviceCallback(
            object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = refresh(audio)
                override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = refresh(audio)
            },
            null,
        )
    }

    private fun refresh(audio: AudioManager) {
        val devices = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
        val bluetooth = devices.firstOrNull { it.type in BLUETOOTH }
        val wired = devices.firstOrNull { it.type in WIRED }
        _current.value = when {
            bluetooth != null -> Output(Kind.Bluetooth, bluetooth.productName?.toString().orEmpty())
            wired != null -> Output(Kind.Wired, wired.productName?.toString().orEmpty())
            else -> Output(Kind.Speaker, "")
        }
    }

    /** Le sélecteur de sortie du système (Bluetooth, haut-parleur…), sinon les réglages Bluetooth. */
    fun openSwitcher(context: Context) {
        if (Build.VERSION.SDK_INT >= 34) {
            val shown = runCatching { android.media.MediaRouter2.getInstance(context).showSystemOutputSwitcher() }.getOrDefault(false)
            if (shown) return
        }
        openBluetoothSettings(context)
    }

    fun openBluetoothSettings(context: Context) {
        runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private val BLUETOOTH = buildSet {
        add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        if (Build.VERSION.SDK_INT >= 28) add(AudioDeviceInfo.TYPE_HEARING_AID)
        if (Build.VERSION.SDK_INT >= 31) {
            add(AudioDeviceInfo.TYPE_BLE_HEADSET)
            add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
        }
        if (Build.VERSION.SDK_INT >= 33) add(AudioDeviceInfo.TYPE_BLE_BROADCAST)
    }
    private val WIRED = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
}
