package android.net.wifi

import com.nuvio.app.music.next.compat.HideFromSwift

@HideFromSwift
class WifiManager {
    class WifiInfo {
        val ipAddress: Int = 0
        val linkSpeed: Int = 0
        val ssid: String? = null
    }
    val connectionInfo: WifiInfo get() = WifiInfo()
    val isWifiEnabled: Boolean get() = true
}
