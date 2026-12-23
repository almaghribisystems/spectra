package com.almaghribisystems.spectra.data

data class TvDevice(
    val name: String,
    val host: String,
    val port: Int = 8060,
    val brand: String = "Roku",
    val model: String? = null,
    val verified: Boolean = false,
    val isTv: Boolean = false
) {
    val baseUrl: String get() = "http://$host:$port"
}
