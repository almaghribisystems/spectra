package com.almaghribisystems.spectra.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

class RokuDiscovery {
    suspend fun scan(timeoutMs: Int = 3500): List<TvDevice> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, TvDevice>()
        DatagramSocket(null).use { socket ->
            socket.reuseAddress = true
            socket.soTimeout = 450
            socket.bind(InetSocketAddress(0))
            val query = ("M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 2\r\nST: roku:ecp\r\n\r\n").toByteArray()
            socket.send(DatagramPacket(query, query.size, InetAddress.getByName("239.255.255.250"), 1900))
            val until = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < until) {
                try {
                    val buffer = ByteArray(4096)
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val response = String(packet.data, 0, packet.length)
                    val location = Regex("(?im)^LOCATION:\\s*http://([^/:\\s]+)(?::(\\d+))?")
                        .find(response)
                    val host = location?.groupValues?.getOrNull(1) ?: packet.address.hostAddress
                    val port = location?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 8060
                    found[host] = TvDevice("Roku device", host, port)
                } catch (_: java.net.SocketTimeoutException) { }
            }
        }
        found.values.toList()
    }
}
