package com.almaghribisystems.spectra.data

import java.net.InetAddress

/** Discovery is transient; only an authorized remote connection is a saved pairing. */
object DeviceRegistry {
    fun same(a: TvDevice, b: TvDevice): Boolean = a.brand == b.brand && a.host == b.host
    fun supportsRemote(brand: String): Boolean = brand in setOf("Roku", "Samsung", "LG", "Google TV", "Fire TV")
    fun defaultPort(brand: String): Int = when (brand) {
        "Roku" -> 8060
        "Samsung" -> 8002
        "LG" -> 3001
        "Google TV" -> 6466
        "Fire TV" -> 5555
        else -> 0
    }
    fun isLocalHost(host: String): Boolean = runCatching {
        val address = if (host.contains(':')) {
            if (!host.matches(Regex("^[0-9a-fA-F:.]+$"))) return false
            InetAddress.getByName(host) // A colon forces numeric IPv6 parsing.
        } else {
            val parts = host.split('.')
            if (parts.size != 4 || parts.any { it.isEmpty() || it.length > 3 || (it.length > 1 && it.startsWith("0")) ||
                !it.all { digit -> digit in '0'..'9' } || (it.toIntOrNull() ?: -1) !in 0..255 }) return false
            InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray())
        }
        address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress
    }.getOrDefault(false)
    fun savedOnly(devices: List<TvDevice>): List<TvDevice> =
        devices.filter { it.verified && supportsRemote(it.brand) && isLocalHost(it.host) }
            .distinctBy { it.brand to it.host }
    fun upsert(saved: List<TvDevice>, device: TvDevice): List<TvDevice> =
        savedOnly(saved.filterNot { same(it, device) } + device)
    fun restoreSelection(saved: List<TvDevice>, host: String?, brand: String?): TvDevice? =
        savedOnly(saved).firstOrNull { it.host == host && it.brand == brand }
    fun merge(saved: List<TvDevice>, discovered: List<TvDevice>): List<TvDevice> =
        (savedOnly(saved) + discovered.filter { isLocalHost(it.host) }.map { it.copy(verified = false) })
            .distinctBy { it.brand to it.host }
}
