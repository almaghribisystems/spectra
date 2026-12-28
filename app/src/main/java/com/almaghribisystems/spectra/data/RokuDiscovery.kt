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
        var multicastAcquired = false
        try {
            multicast.acquire()
            multicastAcquired = true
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
                        val host = packet.address.hostAddress ?: continue
                        if (!DeviceRegistry.isLocalHost(host)) continue
                        val safeLocation = location?.takeIf { runCatching { URL(it).host.trim('[', ']') == host }.getOrDefault(false) }
                        val description = safeLocation?.let(::readDescription).orEmpty()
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
                            "Google TV" -> 6466
                            "Fire TV" -> 5555
                            else -> safeLocation?.let { runCatching { URL(it).port }.getOrDefault(-1) }?.takeIf { it > 0 } ?: 0
                        }
                        val label = friendly.ifBlank { model.ifBlank { "$brand device" } }
                        val device = TvDevice(label, host, port, brand, model.takeIf { it.isNotBlank() }, false, brand in setOf("Samsung", "LG", "Google TV", "Fire TV"))
                        found["$host:$brand"] = device
                    } catch (_: java.net.SocketTimeoutException) {
                    }
                }
            }
            discoverMdns(found)
        } finally {
            if (multicastAcquired && multicast.isHeld) runCatching { multicast.release() }
        }
        synchronized(found) { found.values.toList() }
    }


    /**
     * Android NsdManager permits only one active resolveService request at a time.
     * Discover and resolve service types sequentially to avoid IllegalArgumentException
     * and silently losing devices when several TVs advertise at once.
     */
    private fun discoverMdns(found: MutableMap<String, TvDevice>) {
        val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val types = listOf(
            "_webos-second-screen._tcp.",
            "_samsungmsf._tcp.",
            "_googlecast._tcp.",
            "_androidtvremote2._tcp.",
            "_airplay._tcp."
        )

        // NsdManager only allows one outstanding resolveService operation on many Android releases.
        // Collect all advertisements first, stop discovery, then resolve them one at a time.
        for (type in types) {
            val pending = java.util.concurrent.ConcurrentLinkedQueue<NsdServiceInfo>()
            val stopped = CountDownLatch(1)
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (serviceInfo.serviceName.isNotBlank()) pending.offer(serviceInfo)
                }
                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                override fun onDiscoveryStopped(serviceType: String) { stopped.countDown() }
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    runCatching { nsd.stopServiceDiscovery(this) }
                    stopped.countDown()
                }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    stopped.countDown()
                }
            }

            var started = false
            try {
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
                started = true
                Thread.sleep(900)
            } catch (_: SecurityException) {
                // Permission or OS policy denied this service type; continue with the others.
            } catch (_: IllegalArgumentException) {
                // Service type is unsupported on this Android/TV combination.
            } finally {
                if (started) {
                    runCatching { nsd.stopServiceDiscovery(listener) }
                    stopped.await(500, TimeUnit.MILLISECONDS)
                }
            }

            val seen = HashSet<String>()
            while (true) {
                val service = pending.poll() ?: break
                val identity = service.serviceName + "|" + service.serviceType
                if (!seen.add(identity)) continue

                val resolved = CountDownLatch(1)
                try {
                    nsd.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            resolved.countDown()
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            try {
                                val host = info.host?.hostAddress
                                if (!host.isNullOrBlank() && DeviceRegistry.isLocalHost(host)) {
                                    val brand = when {
                                        type.contains("webos") -> "LG"
                                        type.contains("samsung") -> "Samsung"
                                        type.contains("googlecast") -> "Google Cast"
                                        type.contains("androidtvremote2") -> "Google TV"
                                        type.contains("airplay") -> "AirPlay receiver"
                                        else -> "Unknown"
                                    }
                                    val port = when (brand) {
                                        "Samsung" -> info.port.takeIf { it == 8001 || it == 8002 } ?: 8002
                                        "LG" -> info.port.takeIf { it == 3000 || it == 3001 } ?: 3001
                                        "Google TV" -> 6466
                                        else -> info.port
                                    }
                                    synchronized(found) {
                                        found["$host:$brand"] = TvDevice(
                                            info.serviceName, host, port, brand,
                                            isTv = brand in setOf("Samsung", "LG", "Google TV", "AirPlay receiver")
                                        )
                                    }
                                }
                            } finally {
                                resolved.countDown()
                            }
                        }
                    })
                    resolved.await(1200, TimeUnit.MILLISECONDS)
                } catch (_: IllegalArgumentException) {
                    // Android rejected this resolve request; continue with the next advertisement.
                } catch (_: SecurityException) {
                    // Local network access is unavailable; continue with other discovery sources.
                }
            }
        }
    }

    private fun readDescription(location: String): String = runCatching {
        val target = URL(location)
        require(target.protocol == "http" || target.protocol == "https") { "Unsupported discovery URL scheme." }
        require(DeviceRegistry.isLocalHost(target.host.trim('[', ']'))) { "Discovery URL must use a numeric local address." }
        val address = InetAddress.getByName(target.host.trim('[', ']'))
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
            connection.inputStream.bufferedReader().use { reader -> val buffer = CharArray(128_000); var total = 0; while (total < buffer.size) { val count = reader.read(buffer, total, buffer.size - total); if (count <= 0) break; total += count }; String(buffer, 0, total) }
        } finally {
            connection.disconnect()
        }
    }.getOrDefault("")

    private fun tag(xml: String, name: String): String =
        Regex("<$name[^>]*>(.*?)</$name>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(xml)?.groupValues?.getOrNull(1)?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()
}
