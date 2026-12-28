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
import java.security.cert.CertificateException
import java.util.concurrent.ConcurrentHashMap
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
        .pingInterval(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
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
        val pin = preferences.getString("pin:$brand:$host", null) ?: return http
        // Enforce the saved key during TLS negotiation, before a Samsung token is
        // included in the WebSocket upgrade request. No public CA is required.
        val pinnedTrust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val cert = chain?.firstOrNull() ?: throw CertificateException("Missing TV certificate")
                val actual = MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                if (pin != actual) throw CertificateException("TV certificate changed. Re-pair only if you recognize the TV.")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val pinnedTls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(pinnedTrust), SecureRandom()) }
        return http.newBuilder().sslSocketFactory(pinnedTls.socketFactory, pinnedTrust).build()
    }

    private fun urlHost(host: String) = if (host.contains(':')) "[$host]" else host
    private fun hasPin(brand: String, host: String) = preferences.contains("pin:$brand:$host")
    @Volatile private var samsungAuthorized = false
    @Volatile private var pointerSocket: WebSocket? = null
    private val pendingLg = ConcurrentHashMap<String, AtomicReference<JSONObject?>>()
    private val pendingLgSignals = ConcurrentHashMap<String, CountDownLatch>()

    fun isConnected(device: TvDevice): Boolean =
        pairedDevice?.let { DeviceRegistry.same(it, device) } == true &&
            when (device.brand) {
                "Samsung" -> samsungSocket != null && samsungAuthorized
                "LG" -> lgSocket != null && lgRegistered
                else -> false
            }

    fun forget(device: TvDevice) {
        preferences.edit().remove("pin:${device.brand}:${device.host}")
            .remove("samsung-token:${device.host}").remove("lg-client-key:${device.host}").apply()
    }
    @Volatile private var samsungSocket: WebSocket? = null
    @Volatile private var lgSocket: WebSocket? = null
    @Volatile private var lgRegistered = false
    @Volatile private var pairedDevice: TvDevice? = null

    suspend fun connect(device: TvDevice): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireLocal(device.host)
            close()
            pairedDevice = device
            when (device.brand) {
                "Samsung" -> connectSamsung(device.host, device.port.takeIf { it > 0 } ?: 8001)
                "LG" -> connectLg(device.host, device.port.takeIf { it > 0 } ?: 3000)
                else -> error("This adapter does not support ${device.brand}.")
            }
        }
    }

    suspend fun keypress(device: TvDevice, key: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            check(isConnected(device)) { "TV is disconnected. SPECTRA will reconnect." }
            when (device.brand) {
                "Samsung" -> {
                    val remoteKey = samsungKeys[key] ?: errorUnsupported(key)
                    val message = JSONObject().put("method", "ms.remote.control")
                        .put("params", JSONObject().put("Cmd", "Click").put("DataOfCmd", remoteKey)
                            .put("Option", "false").put("TypeOfRemote", "SendRemoteKey"))
                    check(samsungSocket?.send(message.toString()) == true) { "Samsung connection ended." }
                }
                "LG" -> {
                    // webOS uses SSAP for service calls and a dedicated pointer input
                    // socket for navigation and button presses.
                    val direct = lgRequests[key]
                    if (direct != null) {
                        val (uri, payload) = direct
                        val body = if (key == "VolumeMute") {
                            val volume = lgRequest("audio/getVolume")
                            val muted = volume.optJSONObject("volumeStatus")?.optBoolean("muteStatus")
                                ?: volume.optBoolean("muted", volume.optBoolean("mute", false))
                            JSONObject().put("mute", !muted)
                        } else JSONObject(payload)
                        lgRequest(uri, body)
                    } else {
                        val remoteKey = lgKeys[key] ?: errorUnsupported(key)
                        val pointer = pointerSocket ?: connectLgPointer(device)
                        check(pointer.send("type:button\nname:$remoteKey\n\n")) { "LG input connection ended." }
                    }
                }
                else -> errorUnsupported(key)
            }
            Unit
        }.onFailure { if (it !is IllegalArgumentException) close() }
    }

    private fun errorUnsupported(key: String): Nothing = throw IllegalArgumentException("This TV does not support $key.")

    private fun lgRequest(uri: String, payload: JSONObject = JSONObject()): JSONObject {
        val id = "spectra-${System.nanoTime()}"
        val response = AtomicReference<JSONObject?>(null)
        val signal = CountDownLatch(1)
        pendingLg[id] = response
        pendingLgSignals[id] = signal
        try {
            val message = JSONObject().put("type", "request").put("id", id)
                .put("uri", "ssap://$uri").put("payload", payload)
            check(lgSocket?.send(message.toString()) == true) { "LG connection ended." }
            check(signal.await(5, TimeUnit.SECONDS)) { "LG TV did not respond." }
            val json = response.get() ?: error("LG connection ended.")
            if (json.optString("type") == "error") throw IllegalArgumentException(json.optString("error", "LG command rejected."))
            val result = json.optJSONObject("payload") ?: JSONObject()
            if (result.has("returnValue") && !result.optBoolean("returnValue"))
                throw IllegalArgumentException("The LG TV rejected this command.")
            return result
        } finally {
            pendingLg.remove(id)
            pendingLgSignals.remove(id)
        }
    }

    private fun connectLgPointer(device: TvDevice): WebSocket {
        val path = lgRequest("com.webos.service.networkinput/getPointerInputSocket").optString("socketPath")
        val parsed = path.replaceFirst("wss://", "https://").replaceFirst("ws://", "http://").toHttpUrlOrNull()
            ?: error("LG returned an invalid input socket.")
        require(parsed.host == device.host && parsed.port in setOf(3000, 3001) &&
            (path.startsWith("ws://") || path.startsWith("wss://"))) { "LG input socket is not on the selected TV." }
        if (hasPin("LG", device.host) && !path.startsWith("wss://")) error("LG offered an insecure input socket. Check your TV settings.")
        val ready = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val socket = clientFor("LG", device.host).newWebSocket(Request.Builder().url(path).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { ready.countDown() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                failure.set(t)
                if (pointerSocket === webSocket) pointerSocket = null
                ready.countDown()
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (pointerSocket === webSocket) pointerSocket = null
                webSocket.close(1000, null)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (pointerSocket === webSocket) pointerSocket = null
            }
        })
        try {
            check(ready.await(10, TimeUnit.SECONDS)) { "LG input socket did not respond." }
            failure.get()?.let { throw it }
            pointerSocket = socket
            return socket
        } catch (e: Throwable) { socket.cancel(); throw e }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) { close() }

    fun close() {
        val samsung = samsungSocket
        val lg = lgSocket
        val pointer = pointerSocket
        samsungSocket = null
        lgSocket = null
        pointerSocket = null
        samsungAuthorized = false
        lgRegistered = false
        pairedDevice = null
        samsung?.cancel()
        lg?.cancel()
        pointer?.cancel()
        pendingLgSignals.values.forEach { it.countDown() }
    }

    private fun connectSamsung(host: String, port: Int) {
        samsungSocket?.close(1000, "Reconnect")
        val endpoints = if (hasPin("Samsung", host)) listOf(8002) else listOf(8002, 8001)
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
            append("://${urlHost(host)}:$port/api/v2/channels/samsung.remote.control?name=$appName")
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
                        val token = direct.ifBlank { nested }.takeIf { it.isNotBlank() && failed.get() == null }
                        receivedToken.set(token)
                        if (failed.get() == null && pairedDevice?.host == host) samsungAuthorized = true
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
                if (samsungSocket === webSocket) { samsungSocket = null; samsungAuthorized = false }
                opened.countDown()
                authorized.countDown()
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (samsungSocket === webSocket) { samsungSocket = null; samsungAuthorized = false }
                webSocket.close(1000, null)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (samsungSocket === webSocket) { samsungSocket = null; samsungAuthorized = false }
                failed.compareAndSet(null, "Samsung TV connection closed.")
                authorized.countDown()
            }
        })
        samsungSocket = socket
        try {
            check(opened.await(10, TimeUnit.SECONDS)) { "Samsung TV did not answer on port $port." }
            failed.get()?.let { error(it) }
            if (!authorized.await(if (token.isNullOrBlank()) 45 else 12, TimeUnit.SECONDS))
                throw PairingPendingException("Samsung TV approval timed out. Wake the TV, choose Retry and approve SPECTRA.")
            failed.get()?.let { error(it) }
            check(samsungSocket === socket && samsungAuthorized) { "Samsung TV authorization was not confirmed." }
            savePin("Samsung", host, pendingPin.get())
            receivedToken.get()?.let { preferences.edit().putString("samsung-token:$host", it).apply() }
        } catch (e: Throwable) {
            socket.cancel()
            samsungSocket = null
            samsungAuthorized = false
            throw e
        }
    }

    private fun connectLg(host: String, port: Int) {
        lgSocket?.close(1000, "Reconnect")
        val endpoints = if (hasPin("LG", host)) listOf(3001) else listOf(3001, 3000)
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
                if (error.message?.contains("certificate changed", true) == true || error.message?.contains("reject", true) == true || error.message?.contains("denied", true) == true) throw error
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
        val receivedKey = AtomicReference<String?>(null)
        val pendingPin = AtomicReference<String?>(null)
        val request = Request.Builder().url("$scheme://${urlHost(host)}:$port").build()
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
                val id = json.optString("id")
                pendingLg[id]?.set(json)
                pendingLgSignals[id]?.countDown()
                when (json.optString("type")) {
                    "registered" -> {
                        val key = json.optJSONObject("payload")?.optString("client-key").orEmpty()
                        if (failed.get() == null && pairedDevice?.host == host) {
                            if (key.isNotBlank()) receivedKey.set(key)
                            lgRegistered = true
                        }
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
                if (lgSocket === webSocket) { lgSocket = null; lgRegistered = false; pointerSocket?.cancel(); pointerSocket = null }
                pendingLgSignals.values.forEach { it.countDown() }
                opened.countDown()
                registered.countDown()
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (lgSocket === webSocket) { lgSocket = null; lgRegistered = false; pointerSocket?.cancel(); pointerSocket = null }
                webSocket.close(1000, null)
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
        lgSocket = socket
        try {
            check(opened.await(10, TimeUnit.SECONDS)) { "LG TV did not answer on webOS port $port." }
            failed.get()?.let { error(it) }
            if (!registered.await(if (preferences.contains("lg-client-key:$host")) 12 else 45, TimeUnit.SECONDS))
                throw PairingPendingException("LG TV approval timed out. Wake the TV, choose Retry and approve SPECTRA.")
            failed.get()?.let { error(it) }
            check(lgSocket === socket && lgRegistered) { "LG TV registration was not confirmed." }
            savePin("LG", host, pendingPin.get())
            receivedKey.get()?.let { preferences.edit().putString("lg-client-key:$host", it).apply() }
        } catch (e: Throwable) {
            socket.cancel()
            lgSocket = null
            lgRegistered = false
            throw e
        }
    }

    private fun registrationRequest(host: String): String {
        val permissions = org.json.JSONArray().apply {
            listOf("CONTROL_AUDIO", "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_POWER",
                "CONTROL_TV", "CONTROL_INPUT_TV", "CONTROL_MOUSE_AND_KEYBOARD", "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_TEXT", "LAUNCH", "LAUNCH_WEBAPP", "READ_CURRENT_CHANNEL",
                "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST", "WRITE_NOTIFICATION_TOAST").forEach { put(it) }
        }
        val signed = JSONObject()
            .put("created", "20261223")
            .put("appId", "com.almaghribisystems.spectra")
            .put("vendorId", "com.almaghribisystems")
            .put("localizedAppNames", JSONObject().put("", "SPECTRA"))
            .put("localizedVendorNames", JSONObject().put("", "AlMaghribi Systems"))
            .put("permissions", permissions)
        val manifest = JSONObject().put("manifestVersion", 1).put("appVersion", "1.0.0").put("signed", signed).put("permissions", permissions)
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
            "ChannelDown" to "KEY_CHDOWN", "PowerOff" to "KEY_POWER",
            "Search" to "KEY_SEARCH", "InputTuner" to "KEY_TV",
            "InputHDMI1" to "KEY_HDMI1", "InputHDMI2" to "KEY_HDMI2",
            "Lit_0" to "KEY_0", "Lit_1" to "KEY_1", "Lit_2" to "KEY_2", "Lit_3" to "KEY_3",
            "Lit_4" to "KEY_4", "Lit_5" to "KEY_5", "Lit_6" to "KEY_6", "Lit_7" to "KEY_7",
            "Lit_8" to "KEY_8", "Lit_9" to "KEY_9"
        )
        val lgKeys = mapOf(
            "Home" to "HOME", "Back" to "BACK", "Up" to "UP", "Down" to "DOWN",
            "Left" to "LEFT", "Right" to "RIGHT", "Select" to "ENTER", "Enter" to "ENTER",
            "Search" to "SEARCH", "Lit_0" to "0", "Lit_1" to "1", "Lit_2" to "2",
            "Lit_3" to "3", "Lit_4" to "4", "Lit_5" to "5", "Lit_6" to "6",
            "Lit_7" to "7", "Lit_8" to "8", "Lit_9" to "9", "InputTuner" to "LIVETV"
        )
        val lgRequests = mapOf(
            "Play" to ("media.controls/play" to "{}"), "Pause" to ("media.controls/pause" to "{}"),
            "Rev" to ("media.controls/rewind" to "{}"), "Fwd" to ("media.controls/fastForward" to "{}"),
            "VolumeUp" to ("audio/volumeUp" to "{}"), "VolumeDown" to ("audio/volumeDown" to "{}"),
            "VolumeMute" to ("audio/setMute" to "{\"mute\":true}"),
            "ChannelUp" to ("tv/channelUp" to "{}"), "ChannelDown" to ("tv/channelDown" to "{}"),
            "PowerOff" to ("system/turnOff" to "{}"),
            "InputHDMI1" to ("tv/switchInput" to "{\"inputId\":\"HDMI_1\"}"),
            "InputHDMI2" to ("tv/switchInput" to "{\"inputId\":\"HDMI_2\"}")
        )
    }
}
