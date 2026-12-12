package android.net

/** Le réseau : un ordinateur est considéré connecté, sans limite de données. */
class Network internal constructor()

class NetworkCapabilities internal constructor() {
    fun hasCapability(capability: Int) = true
    fun hasTransport(transport: Int) = transport == TRANSPORT_WIFI || transport == TRANSPORT_ETHERNET
    companion object {
        const val NET_CAPABILITY_INTERNET = 12
        const val NET_CAPABILITY_VALIDATED = 16
        const val NET_CAPABILITY_NOT_METERED = 11
        const val TRANSPORT_CELLULAR = 0
        const val TRANSPORT_WIFI = 1
        const val TRANSPORT_ETHERNET = 3
    }
}

class LinkProperties internal constructor() {
    val linkAddresses: List<Any> = emptyList()
}

class ConnectivityManager internal constructor() {
    private val network = Network()
    val activeNetwork: Network? get() = network
    val isActiveNetworkMetered: Boolean get() = false
    fun getNetworkCapabilities(network: Network?): NetworkCapabilities? = NetworkCapabilities()
    fun getLinkProperties(network: Network?): LinkProperties? = null
    fun registerDefaultNetworkCallback(callback: NetworkCallback) = Unit
    fun unregisterNetworkCallback(callback: NetworkCallback) = Unit
    open class NetworkCallback {
        open fun onAvailable(network: Network) {}
        open fun onLost(network: Network) {}
    }
    companion object { val instance = ConnectivityManager() }
}
