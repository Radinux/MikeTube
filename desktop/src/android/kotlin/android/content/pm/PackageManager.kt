package android.content.pm

object PackageManager {
    const val PERMISSION_GRANTED = 0
    const val PERMISSION_DENIED = -1
    fun canRequestPackageInstalls() = false
    fun hasSystemFeature(name: String) = false
    fun getPackageInfo(name: String, flags: Int) = PackageInfo()

    /** La version installée : celle de MikeTune pour Linux, installée à la première ouverture. */
    class PackageInfo {
        @JvmField val versionName: String = app.mikeneko.BuildConfig.VERSION_NAME
        @JvmField val firstInstallTime: Long = app.mikeneko.desktop.Desktop.installedAt
        @JvmField val lastUpdateTime: Long = app.mikeneko.desktop.Desktop.installedAt
        val longVersionCode: Long get() = 0
    }
}
