package android.net.wifi

class WifiManager {
    class WifiInfo {
        val ipAddress: Int = 0
        val linkSpeed: Int = 0
        val ssid: String? = null
    }
    val connectionInfo: WifiInfo get() = WifiInfo()
    val isWifiEnabled: Boolean get() = true
}
