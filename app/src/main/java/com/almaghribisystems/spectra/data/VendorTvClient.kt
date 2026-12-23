package com.almaghribisystems.spectra.data

import android.content.Context
import android.util.Base64
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/**
 * Session-scoped local-network adapters for Samsung Tizen and LG webOS.
 * Pairing is always initiated by the user and must be approved on the TV.
 * No TV credentials or pairing tokens are persisted by this class.
 */
class VendorTvClient(private val context: Context) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var samsungSocket: WebSocket? = null
    @Volatile private var lgSocket: WebSocket? = null
    @Volatile private var lgRegistered = false

    suspend fun connect(device: TvDevice): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireLocal(device.host)
            when (device.brand) {
                "Samsung" -> connectSamsung(device.host, device.port.takeIf { it > 0 } ?: 8001)
                "LG" -> connectLg(device.host, device.port.takeIf { it > 0 } ?: 3000)
                else -> error("This adapter does not support ${device.brand}.")
            }
        }
    }

    suspend fun keypress(brand: String, key: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            when (brand) {
                "Samsung" -> {
                    val socket = samsungSocket ?: error("Pair with the Samsung TV first.")
                    val remoteKey = samsungKeys[key] ?: error("Unsupported Samsung command.")
                    val message = JSONObject()
                        .put("method", "ms.remote.control")
                        .put("params", JSONObject()
                            .put("Cmd", "Click")
                            .put("DataOfCmd", remoteKey)
                            .put("Option", "false")
                            .put("TypeOfRemote", "SendRemoteKey"))
                    check(socket.send(message.toString())) { "Samsung TV connection was closed." }
                }
                "LG" -> {
                    val socket = lgSocket ?: error("Pair with the LG TV first.")
                    check(lgRegistered) { "Approve SPECTRA on the LG TV to finish pairing." }
                    val remoteKey = lgKeys[key] ?: error("Unsupported LG command.")
                    val message = JSONObject()
                        .put("type", "request")
                        .put("id", "spectra-${System.nanoTime()}")
                        .put("uri", "ssap://com.webos.service.networkinput/sendSpecialKey")
                        .put("payload", JSONObject().put("key", remoteKey))
                    check(socket.send(message.toString())) { "LG TV connection was closed." }
                }
                else -> error("Unsupported TV brand.")
            }
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        samsungSocket?.close(1000, "SPECTRA disconnect")
        lgSocket?.close(1000, "SPECTRA disconnect")
        samsungSocket = null
        lgSocket = null
        lgRegistered = false
    }

    private fun connectSamsung(host: String, port: Int) {
        samsungSocket?.close(1000, "Reconnect")
        val appName = Base64.encodeToString("SPECTRA".toByteArray(), Base64.NO_WRAP)
        val request = Request.Builder()
            .url("ws://$host:$port/api/v2/channels/samsung.remote.control?name=$appName")
            .build()
        val opened = CountDownLatch(1)
        val authorized = CountDownLatch(1)
        val failed = AtomicReference<String?>(null)
        val socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.countDown()
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val event = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (event.optString("event")) {
                    "ms.channel.connect" -> authorized.countDown()
                    "ms.channel.unauthorized" -> {
                        failed.set("Samsung TV authorization was declined. Allow SPECTRA on the television.")
                        authorized.countDown()
                    }
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                failed.set(t.message ?: "Samsung connection failed.")
                opened.countDown()
                authorized.countDown()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (samsungSocket === webSocket) samsungSocket = null
                failed.compareAndSet(null, "Samsung TV connection closed.")
                authorized.countDown()
            }
        })
        check(opened.await(8, TimeUnit.SECONDS)) { "Samsung TV did not respond. Check that remote control is enabled." }
        failed.get()?.let { error(it) }
        samsungSocket = socket
        check(authorized.await(30, TimeUnit.SECONDS)) {
            "Samsung TV was found, but control is not paired yet. Approve SPECTRA on the TV, then reconnect."
        }
        failed.get()?.let { socket.close(1000, "Authorization failed"); error(it) }
    }

    private fun connectLg(host: String, port: Int) {
        lgSocket?.close(1000, "Reconnect")
        lgRegistered = false
        val request = Request.Builder().url("ws://$host:$port").build()
        val opened = CountDownLatch(1)
        val registered = CountDownLatch(1)
        val failed = AtomicReference<String?>(null)
        val socketRef = AtomicReference<WebSocket?>(null)
        val socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socketRef.set(webSocket)
                opened.countDown()
                check(webSocket.send(registrationRequest())) { "Could not request LG TV pairing." }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (json.optString("type")) {
                    "registered" -> { lgRegistered = true; registered.countDown() }
                    "error" -> if (!lgRegistered) {
                        failed.set(json.optString("error", "LG pairing was rejected."))
                        registered.countDown()
                    }
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                failed.set(t.message ?: "LG connection failed.")
                opened.countDown()
                registered.countDown()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (lgSocket === webSocket) {
                    lgSocket = null
                    lgRegistered = false
                }
                failed.compareAndSet(null, "LG TV connection closed.")
                registered.countDown()
            }
        })
        check(opened.await(8, TimeUnit.SECONDS)) { "LG TV did not respond on webOS remote port 3000." }
        failed.get()?.let { error(it) }
        lgSocket = socketRef.get() ?: socket
        check(registered.await(45, TimeUnit.SECONDS)) {
            "LG TV was found, but control is not paired. Approve the SPECTRA prompt on the TV, then reconnect."
        }
        failed.get()?.let { lgSocket?.close(1000, "Registration failed"); error(it) }
        check(lgRegistered) { "LG TV registration was not confirmed. Approve SPECTRA on the TV." }
    }

    private fun registrationRequest(): String {
        val permissions = org.json.JSONArray().apply {
            listOf("CONTROL_AUDIO", "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_POWER",
                "CONTROL_TV", "LAUNCH", "LAUNCH_WEBAPP", "READ_CURRENT_CHANNEL",
                "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST", "WRITE_NOTIFICATION_TOAST").forEach { put(it) }
        }
        val signed = JSONObject()
            .put("created", "20261223")
            .put("appId", "com.almaghribisystems.spectra")
            .put("vendorId", "com.almaghribisystems")
            .put("localizedAppNames", JSONObject().put("", "SPECTRA"))
            .put("localizedVendorNames", JSONObject().put("", "AlMaghribi Systems"))
            .put("permissions", permissions)
        val manifest = JSONObject().put("manifestVersion", 1).put("appVersion", "1.0.0").put("signed", signed)
        val payload = JSONObject().put("pairingType", "PROMPT").put("manifest", manifest)
        return JSONObject().put("type", "register").put("id", "spectra-register").put("payload", payload).toString()
    }

    private fun requireLocal(host: String) {
        require(host.matches(Regex("^[0-9a-fA-F:.]+$"))) { "Use the TV numeric local IP address." }
        val address = InetAddress.getByName(host)
        require(address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress) {
            "For security, SPECTRA only connects to private local-network devices."
        }
    }

    private companion object {
        val samsungKeys = mapOf(
            "Home" to "KEY_HOME", "Back" to "KEY_RETURN", "Up" to "KEY_UP",
            "Down" to "KEY_DOWN", "Left" to "KEY_LEFT", "Right" to "KEY_RIGHT",
            "Select" to "KEY_ENTER", "Enter" to "KEY_ENTER", "Play" to "KEY_PLAY",
            "Pause" to "KEY_PAUSE", "Rev" to "KEY_REWIND", "Fwd" to "KEY_FF",
            "VolumeUp" to "KEY_VOLUP", "VolumeDown" to "KEY_VOLDOWN",
            "VolumeMute" to "KEY_MUTE", "ChannelUp" to "KEY_CHUP",
            "ChannelDown" to "KEY_CHDOWN", "PowerOff" to "KEY_POWER"
        )
        val lgKeys = mapOf(
            "Home" to "HOME", "Back" to "BACK", "Up" to "UP",
            "Down" to "DOWN", "Left" to "LEFT", "Right" to "RIGHT",
            "Select" to "ENTER", "Enter" to "ENTER", "Play" to "PLAY",
            "Pause" to "PAUSE", "Rev" to "REWIND", "Fwd" to "FASTFORWARD",
            "VolumeUp" to "VOLUMEUP", "VolumeDown" to "VOLUMEDOWN",
            "VolumeMute" to "MUTE", "ChannelUp" to "CHANNELUP",
            "ChannelDown" to "CHANNELDOWN", "PowerOff" to "POWER"
        )
    }
}
