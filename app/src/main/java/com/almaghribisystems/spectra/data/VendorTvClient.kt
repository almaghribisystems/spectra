package com.almaghribisystems.spectra.data

import android.content.Context
import android.util.Base64
import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.CertificatePinner
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

private class PairingPendingException(message: String) : IllegalStateException(message)

/**
 * Session-scoped local-network adapters for Samsung Tizen and LG webOS.
 * Pairing is always initiated by the user and must be approved on the TV.
 * Pairing tokens are stored in app-private preferences; TLS certificate fingerprints are pinned per TV.
 */
class VendorTvClient(private val context: Context) {
    private val trustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    private val tls = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(trustManager), SecureRandom())
    }
    // Vendor TVs commonly use self-signed certificates. The certificate is checked against
    // a per-TV SHA-256 TOFU pin in onOpen before any pairing/control message is sent.
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .sslSocketFactory(tls.socketFactory, trustManager)
        .hostnameVerifier { _, _ -> true }
        .build()
    private val preferences = context.applicationContext.getSharedPreferences("spectra_vendor_pairing", Context.MODE_PRIVATE)

    private fun fingerprint(response: Response): String? {
        val cert = response.handshake?.peerCertificates?.firstOrNull() as? X509Certificate ?: return null
        return MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun verifyOrRememberPending(brand: String, host: String, response: Response): String? {
        val actual = fingerprint(response)
        val pinned = preferences.getString("pin:$brand:$host", null)
        if (pinned != null && pinned != actual) error("$brand TV certificate changed. Re-pair only if you trust this TV and your network.")
        return actual
    }

    private fun savePin(brand: String, host: String, value: String?) {
        if (value != null && preferences.getString("pin:$brand:$host", null) == null) {
            preferences.edit().putString("pin:$brand:$host", value).apply()
        }
    }

    private fun clientFor(brand: String, host: String): OkHttpClient {
        val hex = preferences.getString("pin:$brand:$host", null) ?: return http
        val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val pin = "sha256/" + Base64.encodeToString(bytes, Base64.NO_WRAP)
        return http.newBuilder()
            .certificatePinner(CertificatePinner.Builder().add(host, pin).build())
            .build()
    }

    @Volatile private var samsungSocket: WebSocket? = null
    @Volatile private var lgSocket: WebSocket? = null
    @Volatile private var lgRegistered = false
    @Volatile private var pairedDevice: TvDevice? = null

    suspend fun connect(device: TvDevice): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireLocal(device.host)
            pairedDevice = device
            when (device.brand) {
                "Samsung" -> connectSamsung(device.host, device.port.takeIf { it > 0 } ?: 8001)
                "LG" -> connectLg(device.host, device.port.takeIf { it > 0 } ?: 3000)
                else -> error("This adapter does not support ${device.brand}.")
            }
        }
    }

    suspend fun keypress(brand: String, key: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val saved = pairedDevice?.takeIf { it.brand == brand }
                ?: error("Select the paired $brand TV again from Devices.")
            val needsReconnect = when (brand) {
                "Samsung" -> samsungSocket == null
                "LG" -> lgSocket == null || !lgRegistered
                else -> false
            }
            if (needsReconnect) connect(saved).getOrThrow()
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
                    if (!socket.send(message.toString())) {
                        samsungSocket = null
                        connect(saved).getOrThrow()
                        check(samsungSocket?.send(message.toString()) == true) { "Samsung TV did not accept the command after reconnecting." }
                    }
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
                    if (!socket.send(message.toString())) {
                        lgSocket = null
                        lgRegistered = false
                        connect(saved).getOrThrow()
                        check(lgSocket?.send(message.toString()) == true) { "LG TV did not accept the command after reconnecting." }
                    }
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
        val endpoints = if (port == 8001 || port == 8002) listOf(8002, 8001) else listOf(port, 8002, 8001).distinct()
        var last: Throwable? = null
        for (endpoint in endpoints) {
            try {
                connectSamsungEndpoint(host, endpoint)
                return
            } catch (error: Throwable) {
                if (error is PairingPendingException) throw error
                last = error
                samsungSocket?.close(1000, "Retry secure/insecure endpoint")
                samsungSocket = null
                if (error.message?.contains("authorization was declined", true) == true ||
                    error.message?.contains("certificate changed", true) == true) throw error
            }
        }
        throw last ?: IllegalStateException("Samsung TV connection failed.")
    }

    private fun connectSamsungEndpoint(host: String, port: Int) {
        val secure = port == 8002
        val appName = Base64.encodeToString("SPECTRA".toByteArray(), Base64.NO_WRAP)
        val token = preferences.getString("samsung-token:$host", null)
        val url = buildString {
            append(if (secure) "wss" else "ws")
            append("://$host:$port/api/v2/channels/samsung.remote.control?name=$appName")
            if (!token.isNullOrBlank()) append("&token=$token")
        }
        val opened = CountDownLatch(1)
        val authorized = CountDownLatch(1)
        val failed = AtomicReference<String?>(null)
        val pendingPin = AtomicReference<String?>(null)
        val receivedToken = AtomicReference<String?>(null)
        val socket = clientFor("Samsung", host).newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                try {
                    pendingPin.set(verifyOrRememberPending("Samsung", host, response))
                } catch (error: Throwable) {
                    failed.set(error.message ?: "Samsung certificate verification failed.")
                    webSocket.close(1008, "Certificate verification failed")
                    authorized.countDown()
                } finally {
                    opened.countDown()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val event = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (event.optString("event")) {
                    "ms.channel.connect" -> {
                        val data = event.optJSONObject("data")
                        val direct = data?.optString("token").orEmpty()
                        val clients = data?.optJSONArray("clients")
                        val nested = if (clients != null && clients.length() > 0)
                            clients.optJSONObject(0)?.optJSONObject("attributes")?.optString("token").orEmpty()
                        else ""
                        val token = direct.ifBlank { nested }.takeIf { it.isNotBlank() }
                        receivedToken.set(token)
                        token?.let { preferences.edit().putString("samsung-token:$host", it).apply() }
                        pendingPin.get()?.let { savePin("Samsung", host, it) }
                        authorized.countDown()
                    }
                    "ms.channel.unauthorized" -> {
                        failed.set("Samsung TV authorization was declined. Allow SPECTRA on the television.")
                        authorized.countDown()
                    }
                    "ms.channel.timeOut" -> {
                        failed.set("Samsung TV authorization timed out. Wake the TV and approve the prompt.")
                        authorized.countDown()
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                failed.set(t.message ?: "Samsung connection failed on port $port.")
                opened.countDown()
                authorized.countDown()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (samsungSocket === webSocket) samsungSocket = null
                failed.compareAndSet(null, "Samsung TV connection closed.")
                authorized.countDown()
            }
        })
        check(opened.await(10, TimeUnit.SECONDS)) { "Samsung TV did not answer on port $port." }
        failed.get()?.let { error(it) }
        samsungSocket = socket
        if (!authorized.await(60, TimeUnit.SECONDS)) {
            // Keep the live socket open while the TV is waiting for approval. Falling back
            // to port 8001 here closes the secure pairing prompt and makes authorization fail.
            throw PairingPendingException("Pairing request sent to Samsung TV on port $port. Approve SPECTRA on the TV; the request is still waiting.")
        }
        failed.get()?.let { socket.close(1000, "Authorization failed"); error(it) }
        savePin("Samsung", host, pendingPin.get())
        receivedToken.get()?.let { preferences.edit().putString("samsung-token:$host", it).apply() }
    }

    private fun connectLg(host: String, port: Int) {
        lgSocket?.close(1000, "Reconnect")
        val endpoints = if (port == 3000 || port == 3001) listOf(3001, 3000) else listOf(port, 3001, 3000).distinct()
        var last: Throwable? = null
        for (endpoint in endpoints) {
            try {
                connectLgEndpoint(host, endpoint)
                return
            } catch (error: Throwable) {
                if (error is PairingPendingException) throw error
                last = error
                lgSocket?.close(1000, "Retry webOS endpoint")
                lgSocket = null
                lgRegistered = false
                if (error.message?.contains("certificate changed", true) == true) throw error
            }
        }
        throw last ?: IllegalStateException("LG TV connection failed.")
    }

    private fun connectLgEndpoint(host: String, port: Int) {
        lgRegistered = false
        val secure = port == 3001
        val scheme = if (secure) "wss" else "ws"
        val opened = CountDownLatch(1)
        val registered = CountDownLatch(1)
        val failed = AtomicReference<String?>(null)
        val socketRef = AtomicReference<WebSocket?>(null)
        val pendingPin = AtomicReference<String?>(null)
        val request = Request.Builder().url("$scheme://$host:$port").build()
        val socket = clientFor("LG", host).newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socketRef.set(webSocket)
                try {
                    pendingPin.set(verifyOrRememberPending("LG", host, response))
                    check(webSocket.send(registrationRequest(host))) { "Could not request LG TV pairing." }
                } catch (error: Throwable) {
                    failed.set(error.message ?: "LG certificate verification failed.")
                    webSocket.close(1008, "Pairing request failed")
                    registered.countDown()
                } finally {
                    opened.countDown()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (json.optString("type")) {
                    "registered" -> {
                        val key = json.optJSONObject("payload")?.optString("client-key").orEmpty()
                        if (key.isNotBlank()) preferences.edit().putString("lg-client-key:$host", key).apply()
                        lgRegistered = true
                        pendingPin.get()?.let { savePin("LG", host, it) }
                        registered.countDown()
                    }
                    "error" -> if (!lgRegistered) {
                        failed.set(json.optString("error", "LG pairing was rejected."))
                        registered.countDown()
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                failed.set(t.message ?: "LG connection failed on port $port.")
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
        check(opened.await(10, TimeUnit.SECONDS)) { "LG TV did not answer on webOS port $port." }
        failed.get()?.let { error(it) }
        lgSocket = socketRef.get() ?: socket
        if (!registered.await(60, TimeUnit.SECONDS)) {
            // Preserve the registration socket so the TV approval prompt is not cancelled
            // by immediately falling back to the alternate webOS port.
            throw PairingPendingException("Pairing request sent to LG TV on port $port. Approve SPECTRA on the television; the request is still waiting.")
        }
        failed.get()?.let { lgSocket?.close(1000, "Registration failed"); error(it) }
        check(lgRegistered) { "LG TV registration was not confirmed. Approve SPECTRA on the TV." }
        savePin("LG", host, pendingPin.get())
    }

    private fun registrationRequest(host: String): String {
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
        preferences.getString("lg-client-key:$host", null)?.let { payload.put("client-key", it) }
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
