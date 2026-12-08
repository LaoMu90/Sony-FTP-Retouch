package com.example.network

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.provider.Settings
import com.example.model.NetworkStatus
import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {

    private val HOTSPOT_INTERFACE_PREFIXES = listOf(
        "ap",
        "swlan",
        "softap",
        "wlan1",
        "rndis",
    )

    private val WIFI_INTERFACE_PREFIXES = listOf(
        "wlan",
        "eth",
    )

    /**
     * Quét toàn bộ NetworkInterface để tìm chính xác IPv4 của giao diện Hotspot (ap0, swlan0, wlan1, wlan0)
     * và xác định trạng thái Mobile Hotspot tương thích Android 10+.
     */
    fun inspectNetworkStatus(context: Context): NetworkStatus {
        val candidates = mutableListOf<Triple<Int, String, String>>() // priority, ifaceName, ip
        val allInterfaces = mutableListOf<Pair<String, String>>()

        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                val addresses = iface.inetAddresses?.toList().orEmpty()
                for (addr in addresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        allInterfaces.add(iface.name to ip)
                        val priority = scoreInterface(name, ip)
                        candidates.add(Triple(priority, iface.name, ip))
                    }
                }
            }
        }

        val wifiApReflectionActive = isWifiApEnabledViaReflection(context)
        val bestCandidate = candidates.maxByOrNull { it.first }

        if (bestCandidate != null) {
            val (priority, ifaceName, ip) = bestCandidate
            val hotspotLikely = wifiApReflectionActive || priority >= 80
            return NetworkStatus(
                ipAddress = ip,
                interfaceName = ifaceName,
                isHotspotLikelyActive = hotspotLikely,
                isUsingFallbackIp = false,
                allInterfaces = allInterfaces,
            )
        }

        return NetworkStatus(
            ipAddress = "192.168.43.1",
            interfaceName = "mặc định (Hotspot)",
            isHotspotLikelyActive = wifiApReflectionActive,
            isUsingFallbackIp = true,
            allInterfaces = allInterfaces,
        )
    }

    private fun scoreInterface(ifaceName: String, ip: String): Int {
        var score = 10
        val isHotspotIface = HOTSPOT_INTERFACE_PREFIXES.any { ifaceName.startsWith(it) }
        val isWifiIface = WIFI_INTERFACE_PREFIXES.any { ifaceName.startsWith(it) }

        if (isHotspotIface) {
            score += 90
        } else if (isWifiIface) {
            score += 50
        }

        // Standard Android Mobile Hotspot / Tethering IP ranges & gateway suffix (.1)
        when {
            ip.startsWith("192.168.43.") -> score += 50
            ip.startsWith("192.168.137.") -> score += 45
            ip.startsWith("192.168.") && ip.endsWith(".1") -> score += 40
            ip.startsWith("172.20.") || ip.startsWith("10.0.") -> score += 25
            ip.startsWith("192.168.") -> score += 20
        }

        // De-prioritize cellular carrier interfaces (rmnet / ccmni / pdp)
        if (ifaceName.startsWith("rmnet") || ifaceName.startsWith("ccmni") || ifaceName.startsWith("pdp")) {
            score -= 60
        }
        return score
    }

    /**
     * Thử đọc trạng thái Wifi AP trên các thiết bị cho phép, hoàn toàn an toàn trên Android 10+.
     */
    private fun isWifiApEnabledViaReflection(context: Context): Boolean {
        return runCatching {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return false
            val method = wifiManager.javaClass.getDeclaredMethod("isWifiApEnabled")
            method.isAccessible = true
            (method.invoke(wifiManager) as? Boolean) == true
        }.getOrDefault(false)
    }

    /**
     * Mở thẳng màn hình cài đặt Điểm phát sóng Wi-Fi (Mobile Hotspot) của hệ thống với chuỗi fallback an toàn.
     */
    fun openHotspotSettings(context: Context): Boolean {
        val candidateIntents = listOf(
            Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = ComponentName(
                    "com.android.settings",
                    "com.android.settings.TetherSettings",
                )
            },
            Intent("android.settings.TETHER_SETTINGS"),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_WIFI_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )

        for (intent in candidateIntents) {
            val started = runCatching {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (started) return true
        }
        return false
    }
}
