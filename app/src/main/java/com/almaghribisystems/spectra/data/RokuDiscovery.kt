package com.almaghribisystems.spectra.data

import android.content.Context
import android.net.wifi.WifiManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL

/**
 * Broad UPnP/SSDP discovery. Discovery is deliberately separate from control:
 * a device being visible does not imply that its vendor exposes a usable remote API.
 */
class RokuDiscovery(private val context: Context) {
    suspend fun scan(timeoutMs: Int = 5500): List<TvDevice> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, TvDevice>()
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val multicast = wifi.createMulticastLock("spectra-ssdp-discovery").apply { setReferenceCounted(false) }
        multicast.acquire()
        try {
            DatagramSocket(null).use { socket ->
                socket.reuseAddress = true
                socket.soTimeout = 400
                socket.bind(InetSocketAddress(0))
                val query = ("M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\nST: ssdp:all\r\n\r\n").toByteArray()
                socket.send(DatagramPacket(query, query.size, InetAddress.getByName("239.255.255.250"), 1900))
                val until = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < until) {
                    try {
                        val buffer = ByteArray(8192)
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val response = String(packet.data, 0, packet.length)
                        val location = Regex("(?im)^LOCATION:\\s*(https?://[^\\s]+)").find(response)
                            ?.groupValues?.getOrNull(1)
                        val host = location?.let { runCatching { URL(it).host }.getOrNull() }
                            ?: packet.address.hostAddress ?: continue
                        val description = location?.let(::readDescription).orEmpty()
                        val fingerprint = (response + " " + description).lowercase()
                        val server = Regex("(?im)^SERVER:\\s*(.+)$").find(response)?.groupValues?.get(1).orEmpty()
                        val manufacturer = tag(description, "manufacturer")
                        val model = tag(description, "modelName")
                        val friendly = tag(description, "friendlyName")
                        val brand = when {
                            fingerprint.contains("roku") -> "Roku"
                            fingerprint.contains("samsung") || manufacturer.contains("samsung", true) -> "Samsung"
                            fingerprint.contains("webos") || fingerprint.contains("lg electronics") || manufacturer.contains("lg", true) -> "LG"
                            fingerprint.contains("chromecast") || fingerprint.contains("google cast") -> "Google Cast"
                            fingerprint.contains("android tv") || fingerprint.contains("androidtvremote2") -> "Google TV"
                            fingerprint.contains("amazon") || fingerprint.contains("fire tv") -> "Fire TV"
                            else -> "Unknown"
                        }
                        val port = when (brand) {
                            "Roku" -> 8060
                            "Samsung" -> 8001
                            "LG" -> 3000
                            "Google TV", "Fire TV" -> 8008
                            else -> location?.let { runCatching { URL(it).port }.getOrDefault(-1) }?.takeIf { it > 0 } ?: 0
                        }
                        val label = friendly.ifBlank { model.ifBlank { "$brand device" } }
                        val device = TvDevice(label, host, port, brand, model.takeIf { it.isNotBlank() }, false, brand in setOf("Samsung", "LG", "Google TV"))
                        found["$host:$brand"] = device
                    } catch (_: java.net.SocketTimeoutException) {
                    }
                }
            }
            discoverMdns(found)
        } finally {
            if (multicast.isHeld) multicast.release()
        }
        found.values.toList()
    }


    private fun discoverMdns(found: MutableMap<String, TvDevice>) {
        val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
        val types = listOf("_webos-second-screen._tcp.", "_samsungmsf._tcp.", "_googlecast._tcp.", "_androidtvremote2._tcp.", "_airplay._tcp.")
        val latch = CountDownLatch(types.size)
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        types.forEach { type ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    runCatching {
                        nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                            override fun onServiceResolved(info: NsdServiceInfo) {
                                val host = info.host?.hostAddress ?: return
                                val brand = when {
                                    info.serviceType.contains("webos") -> "LG"
                                    info.serviceType.contains("samsung") -> "Samsung"
                                    info.serviceType.contains("googlecast") -> "Google Cast"
                                    info.serviceType.contains("androidtv") -> "Google TV"
                                    info.serviceType.contains("airplay") -> "AirPlay receiver"
                                    else -> "Unknown"
                                }
                                synchronized(found) {
                                    found["$host:$brand"] = TvDevice(info.serviceName, host, info.port, brand, isTv = brand in setOf("Samsung", "LG", "Google TV"))
                                }
                            }
                        })
                    }
                }
                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                override fun onDiscoveryStopped(serviceType: String) { latch.countDown() }
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    runCatching { nsd.stopServiceDiscovery(this) }
                    latch.countDown()
                }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    runCatching { nsd.stopServiceDiscovery(this) }
                    latch.countDown()
                }
            }
            listeners += listener
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
                .onFailure { latch.countDown() }
        }
        latch.await(2500, TimeUnit.MILLISECONDS)
        listeners.forEach { listener -> runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    private fun readDescription(location: String): String = runCatching {
        val target = URL(location)
        require(target.protocol == "http" || target.protocol == "https") { "Unsupported discovery URL scheme." }
        require(target.host.matches(Regex("^[0-9a-fA-F:.]+$"))) { "Discovery URL must use a numeric local address." }
        val address = InetAddress.getByName(target.host)
        require(address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress) {
            "Discovery URL points outside the local network."
        }
        val connection = target.openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 1200
        connection.readTimeout = 1200
        connection.requestMethod = "GET"
        try {
            check(connection.responseCode in 200..299) { "Device description request was rejected." }
            connection.inputStream.bufferedReader().use { it.readText().take(128_000) }
        } finally {
            connection.disconnect()
        }
    }.getOrDefault("")

    private fun tag(xml: String, name: String): String =
        Regex("<$name[^>]*>(.*?)</$name>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(xml)?.groupValues?.getOrNull(1)?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()
}
