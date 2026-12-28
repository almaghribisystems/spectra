package com.almaghribisystems.spectra.data

import android.content.Context
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fire TV transport over Android Debug Bridge.
 *
 * This is intentionally opt-in: Fire TV must have ADB Debugging enabled and
 * the user must approve SPECTRA's RSA key on the television itself.
 */
class FireTvClient(context: Context) {
    private val appContext = context.applicationContext
    private val keyPair: AdbKeyPair by lazy {
        val privateKey = File(appContext.filesDir, "spectra-adbkey")
        val publicKey = File(appContext.filesDir, "spectra-adbkey.pub")
        if (!privateKey.exists()) AdbKeyPair.generate(privateKey, publicKey)
        AdbKeyPair.read(privateKey, publicKey)
    }
    @Volatile private var connection: Dadb? = null
    @Volatile private var connectedHost: String? = null

    suspend fun connect(host: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireLocalHost(host)
            disconnect()
            Dadb.create(host, 5555, keyPair,
                connectTimeout = 10_000, socketTimeout = 10_000).also { connection = it }
            // Verify an authorized shell, not just an open TCP socket.
            connection!!.shell("echo SPECTRA")
            connectedHost = host
            Unit
        }
    }

    suspend fun keypress(host: String, key: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val code = keyCodes[key] ?: throw IllegalArgumentException("Unsupported Fire TV command.")
            val adb = connection?.takeIf { connectedHost == host } ?: error("Connect and approve SPECTRA on the Fire TV first.")
            adb.shell("input keyevent $code")
            Unit
        }
    }

    suspend fun checkConnection(host: String): Boolean = withContext(Dispatchers.IO) {
        val adb = connection?.takeIf { connectedHost == host } ?: return@withContext false
        runCatching { adb.shell("echo SPECTRA") }.isSuccess
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { connection?.close() }
        connection = null
        connectedHost = null
    }

    private fun requireLocalHost(host: String) {
        require(host.matches(Regex("^[0-9a-fA-F:.]+$"))) { "Use the TV numeric local IP address." }
        val address = java.net.InetAddress.getByName(host)
        require(address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress) {
            "For security, SPECTRA only connects to private local-network devices."
        }
    }

    private companion object {
        val keyCodes = mapOf(
            "Home" to 3, "Back" to 4, "Up" to 19, "Down" to 20,
            "Left" to 21, "Right" to 22, "Select" to 23, "Enter" to 66,
            "Play" to 126, "Pause" to 127, "Rev" to 89, "Fwd" to 90,
            "VolumeUp" to 24, "VolumeDown" to 25, "VolumeMute" to 164, "PowerOff" to 26,
            "Info" to 165, "Search" to 84,
            "Lit_0" to 7, "Lit_1" to 8, "Lit_2" to 9, "Lit_3" to 10,
            "Lit_4" to 11, "Lit_5" to 12, "Lit_6" to 13, "Lit_7" to 14,
            "Lit_8" to 15, "Lit_9" to 16
        )
    }
}
