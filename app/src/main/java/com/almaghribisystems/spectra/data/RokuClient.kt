package com.almaghribisystems.spectra.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.net.InetAddress

class RokuClient {
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    suspend fun verify(device: TvDevice): Result<TvDevice> = withContext(Dispatchers.IO) {
        runCatching {
            requireLocalAddress(device.host)
            val request = Request.Builder().url("${device.baseUrl}/query/device-info").get().build()
            http.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "TV did not accept the connection (HTTP ${response.code})." }
                val body = response.body?.string().orEmpty()
                check(body.contains("device-info", ignoreCase = true) || body.contains("model-name", ignoreCase = true)) {
                    "The device did not return Roku device information."
                }
                val model = Regex("<model-name>(.*?)</model-name>", RegexOption.IGNORE_CASE)
                    .find(body)?.groupValues?.getOrNull(1)
                val isTv = Regex("<is-tv>(.*?)</is-tv>", RegexOption.IGNORE_CASE)
                    .find(body)?.groupValues?.getOrNull(1)?.equals("true", ignoreCase = true) == true
                device.copy(model = model, verified = true, isTv = isTv)
            }
        }
    }

    private fun requireLocalAddress(host: String) {
        require(host.matches(Regex("^[0-9a-fA-F:.]+$"))) { "Use the TV numeric local IP address." }
        val address = InetAddress.getByName(host)
        require(address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress) {
            "For security, SPECTRA only sends Roku commands to a private local-network address."
        }
    }

    suspend fun keypress(device: TvDevice, key: String): Result<Unit> = withContext(Dispatchers.IO) {
        val allowed = setOf("Home", "Back", "Up", "Down", "Left", "Right", "Select", "Enter",
            "Play", "Pause", "Rev", "Fwd", "Info", "InstantReplay", "VolumeUp", "VolumeDown", "VolumeMute", "ChannelUp", "ChannelDown", "PowerOff", "InputTuner", "InputHDMI1", "InputHDMI2", "InputHDMI3", "InputHDMI4", "InputAV1", "Search", "Lit_0", "Lit_1", "Lit_2", "Lit_3", "Lit_4", "Lit_5", "Lit_6", "Lit_7", "Lit_8", "Lit_9")
        if (key !in allowed) return@withContext Result.failure(IllegalArgumentException("Unsupported Roku command."))
        runCatching {
            requireLocalAddress(device.host)
            check(device.verified) { "Connect and verify the Roku TV first." }
            val request = Request.Builder().url("${device.baseUrl}/keypress/$key").post(okhttp3.RequestBody.create(null, ByteArray(0))).build()
            http.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "TV command failed (HTTP ${response.code})." }
            }
        }
    }
}
