package com.audiosync.app.discovery

import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkAddressResolver {

    /**
     * Resolves an active local LAN / Hotspot IPv4 address for offline hosting.
     * Prioritizes Wi-Fi and Hotspot interfaces (wlan, ap, swlan) over cellular/other links.
     */
    fun findLocalIpv4Address(): String? {
        val candidates = mutableListOf<Pair<Int, String>>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
            val name = iface.name.lowercase()
            val priority = when {
                name.startsWith("ap") || name.startsWith("swlan") -> 0
                name.startsWith("wlan") || name.contains("wifi") -> 1
                name.startsWith("eth") || name.startsWith("rndis") -> 2
                name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun") -> 9
                else -> 5
            }
            if (priority >= 9) continue

            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                    val host = addr.hostAddress ?: continue
                    candidates.add(priority to host)
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }
}
