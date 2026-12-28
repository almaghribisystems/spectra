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
        if (!host.matches(Regex("^[0-9a-fA-F:.]+$")) || (!host.contains('.') && !host.contains(':'))) return false
        val address = InetAddress.getByName(host)
        address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress
    }.getOrDefault(false)
    fun savedOnly(devices: List<TvDevice>): List<TvDevice> =
        devices.filter { it.verified && supportsRemote(it.brand) && isLocalHost(it.host) }
            .distinctBy { it.brand to it.host }
    fun upsert(saved: List<TvDevice>, device: TvDevice): List<TvDevice> =
        savedOnly(saved.filterNot { same(it, device) } + device)
    fun merge(saved: List<TvDevice>, discovered: List<TvDevice>): List<TvDevice> =
        (savedOnly(saved) + discovered.filter { isLocalHost(it.host) }.map { it.copy(verified = false) })
            .distinctBy { it.brand to it.host }
}
