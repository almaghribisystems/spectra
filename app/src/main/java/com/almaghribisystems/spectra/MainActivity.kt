package com.almaghribisystems.spectra

import android.os.Bundle
import android.content.Intent
import android.provider.Settings
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.animation.Crossfade
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.Lifecycle
import com.almaghribisystems.spectra.data.googletv.KeyManagerHelper
import com.almaghribisystems.spectra.data.DeviceRegistry
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.almaghribisystems.spectra.data.FireTvClient
import com.almaghribisystems.spectra.data.RokuClient
import com.almaghribisystems.spectra.data.RokuDiscovery
import com.almaghribisystems.spectra.data.TvDevice
import com.almaghribisystems.spectra.data.VendorTvClient
import com.almaghribisystems.spectra.data.googletv.AndroidTvRemoteV2Client
import com.almaghribisystems.spectra.data.googletv.ConnectionStatus
import com.almaghribisystems.spectra.data.googletv.RemoteKey
import com.almaghribisystems.spectra.ui.SpectraTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SpectraApp(lifecycle) }
    }
}

private enum class Page { Remote, Devices, ScreenShare, Settings }

private fun loadPairedDevices(preferences: android.content.SharedPreferences): List<TvDevice> {
    val array = runCatching { org.json.JSONArray(preferences.getString("paired_devices", "[]")) }.getOrNull()
        ?: return emptyList()
    return buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val host = item.optString("host")
            val brand = item.optString("brand")
            if (host.isBlank() || brand.isBlank()) continue
            add(TvDevice(
                name = item.optString("name", "$brand TV"),
                host = host,
                port = item.optInt("port", 0),
                brand = brand,
                model = item.optString("model").takeIf { it.isNotBlank() },
                verified = item.optBoolean("verified", false),
                isTv = item.optBoolean("isTv", true)
            ))
        }
    }
}

private fun savePairedDevices(preferences: android.content.SharedPreferences, devices: List<TvDevice>) {
    val array = org.json.JSONArray()
    DeviceRegistry.savedOnly(devices).forEach { device ->
        array.put(org.json.JSONObject()
            .put("name", device.name)
            .put("host", device.host)
            .put("port", device.port)
            .put("brand", device.brand)
            .put("model", device.model ?: "")
            .put("isTv", device.isTv)
            .put("verified", device.verified))
    }
    preferences.edit().putString("paired_devices", array.toString()).apply()
}

@Composable
private fun SpectraApp(lifecycle: Lifecycle) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("spectra_local", android.content.Context.MODE_PRIVATE) }
    var page by remember { mutableStateOf(Page.Remote) }
    var light by remember { mutableStateOf(preferences.getBoolean("light_theme", false)) }
    val restoredDevices = remember(preferences) { loadPairedDevices(preferences) }
    var saved by remember { mutableStateOf(DeviceRegistry.savedOnly(restoredDevices)) }
    var discovered by remember { mutableStateOf(emptyList<TvDevice>()) }
    var selected by remember {
        mutableStateOf(DeviceRegistry.restoreSelection(saved,
            preferences.getString("selected_tv_host", null), preferences.getString("selected_tv_brand", null)))
    }
    var attempt by remember { mutableIntStateOf(0) }
    var connecting by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Find a television on your Wi-Fi network.") }
    var manualIp by remember { mutableStateOf("") }
    var manualBrand by remember { mutableStateOf("Roku") }
    val scope = rememberCoroutineScope()
    val discovery = remember(context) { RokuDiscovery(context) }
    val client = remember { RokuClient() }
    val fireClient = remember(context) { FireTvClient(context) }
    val vendorClient = remember(context) { VendorTvClient(context) }
    val googleTvClient = remember(context, scope) { AndroidTvRemoteV2Client(context, scope) }
    val googleTvStatus by googleTvClient.status.collectAsState()
    var showGooglePin by remember { mutableStateOf(false) }
    var googlePin by remember { mutableStateOf("") }
    val sessionLock = remember { Mutex() }
    var forgetTarget by remember { mutableStateOf<TvDevice?>(null) }
    var queuedCommands by remember { mutableIntStateOf(0) }

    fun rememberPairing(device: TvDevice) {
        if (selected?.let { DeviceRegistry.same(it, device) } != true) return
        val paired = device.copy(verified = true)
        saved = DeviceRegistry.upsert(saved, paired)
        savePairedDevices(preferences, saved)
        selected = paired
        preferences.edit().putString("selected_tv_host", paired.host)
            .putString("selected_tv_brand", paired.brand).apply()
        connected = true
        status = "Connected · ${paired.name}"
    }
    suspend fun closeTransports() {
        googleTvClient.disconnect()
        vendorClient.disconnect()
        fireClient.disconnect()
    }
    fun openDevice(device: TvDevice) {
        if (device.brand == "Google Cast") {
            page = Page.ScreenShare
            return
        }
        if (!DeviceRegistry.supportsRemote(device.brand)) {
            status = "${device.brand} does not expose a supported remote protocol."
            return
        }
        if (!DeviceRegistry.isLocalHost(device.host)) {
            status = "Enter the TV's numeric private-network IP address."
            return
        }
        selected = saved.firstOrNull { DeviceRegistry.same(it, device) } ?: device.copy(verified = false)
        connected = false
        connecting = true
        showGooglePin = false
        googlePin = ""
        page = Page.Remote
        attempt++
    }
    fun disconnectSelected() {
        selected = null
        connected = false
        connecting = false
        showGooglePin = false
        preferences.edit().remove("selected_tv_host").remove("selected_tv_brand").apply()
        status = "Disconnected. Your paired TVs remain saved."
        attempt++
    }
    fun forgetDevice(device: TvDevice) {
        if (selected?.let { DeviceRegistry.same(it, device) } == true) disconnectSelected()
        saved = saved.filterNot { DeviceRegistry.same(it, device) }
        discovered = discovered.filterNot { DeviceRegistry.same(it, device) }
        savePairedDevices(preferences, saved)
        vendorClient.forget(device)
        if (device.brand == "Google TV") KeyManagerHelper.forgetHost(context, device.host)
        status = "Forgot ${device.name}. You can pair it again from Devices."
    }

    // The selected address is the session identity, distinct from the verified
    // pairing saved on disk. Opening, retrying, or disconnecting cancels the old loop.
    LaunchedEffect(selected?.host, selected?.brand, attempt) {
        val device = selected
        val generation = attempt
        sessionLock.withLock { closeTransports() }
        if (device == null || generation != attempt) return@LaunchedEffect
        var first = true
        var retryDelay = 2_000L
        while (isActive && generation == attempt) {
            if (!first && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                delay(1_000)
                continue
            }
            if (!first && !connected && saved.none { DeviceRegistry.same(it, device) }) break
            val live = when (device.brand) {
                "Google TV" -> (googleTvClient.status.value as? ConnectionStatus.Connected)?.host == device.host
                "Samsung", "LG" -> vendorClient.isConnected(device)
                "Fire TV" -> if (connected) sessionLock.withLock { fireClient.checkConnection(device.host) } else false
                "Roku" -> if (connected) sessionLock.withLock { client.verify(device).isSuccess } else false
                else -> false
            }
            if (generation != attempt) return@LaunchedEffect
            if (live) {
                retryDelay = 2_000
                if (!connected) rememberPairing(device)
                connecting = false
                first = false
                delay(10_000)
                continue
            }
            connected = false
            connecting = true
            status = if (device.verified) "Reconnecting to ${device.name}…"
                else "Connecting to ${device.name}. Approve SPECTRA on the TV if prompted."
            val result: Result<TvDevice>? = sessionLock.withLock {
                when (device.brand) {
                    "Roku" -> client.verify(device)
                    "Samsung", "LG" -> vendorClient.connect(device).map { device }
                    "Fire TV" -> fireClient.connect(device.host).map { device }
                    "Google TV" -> {
                        googleTvClient.connect(device.host)
                        // Do not replay the pairing prompt. Wait for protocol confirmation
                        // or let the owner enter the TV's code.
                        null
                    }
                    else -> Result.failure(IllegalArgumentException("Unsupported TV."))
                }
            }
            if (generation != attempt) return@LaunchedEffect
            if (device.brand == "Google TV") {
                delay(350)
                while (isActive && generation == attempt && googleTvClient.status.value.let {
                    it is ConnectionStatus.Connecting || it is ConnectionStatus.NeedsPairing
                }) delay(300)
                if (generation != attempt) return@LaunchedEffect
                val actual = googleTvClient.status.value
                if (actual is ConnectionStatus.Connected && actual.host == device.host) {
                    rememberPairing(device)
                } else {
                    connected = false
                    if (KeyManagerHelper.isHostPaired(context, device.host)) {
                        val paired = device.copy(verified = true)
                        saved = DeviceRegistry.upsert(saved, paired)
                        selected = paired
                        savePairedDevices(preferences, saved)
                        preferences.edit().putString("selected_tv_host", paired.host)
                            .putString("selected_tv_brand", paired.brand).apply()
                    }
                    status = (actual as? ConnectionStatus.Error)?.message ?: "TV unavailable. Try again when it is awake."
                }
            } else {
                result?.onSuccess { rememberPairing(it) }?.onFailure {
                    status = (it.message ?: "TV unavailable.") +
                        if (saved.any { paired -> DeviceRegistry.same(paired, device) }) " Pairing saved; reconnecting automatically." else ""
                }
            }
            connecting = false
            first = false
            if (!connected && saved.none { DeviceRegistry.same(it, device) }) break
            delay(if (connected) 10_000 else retryDelay)
            if (!connected) retryDelay = (retryDelay * 2).coerceAtMost(30_000L)
        }
    }

    fun scan() {
        if (scanning) return
        scanning = true
        status = "Searching your local network…"
        scope.launch {
            try {
                discovered = discovery.scan()
                status = if (discovered.isEmpty()) "No devices found. Paired TVs remain saved."
                    else "${discovered.size} network device(s) found."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.message ?: "Discovery failed." }
            finally { scanning = false }
        }
    }
    val nearbyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) scan() else status = "Nearby-device permission denied. You can still try connecting by IP."
    }
    LaunchedEffect(googleTvStatus, selected?.host) {
        val device = selected ?: return@LaunchedEffect
        if (device.brand != "Google TV") return@LaunchedEffect
        when (val connection = googleTvStatus) {
            is ConnectionStatus.NeedsPairing -> {
                showGooglePin = true
                status = "Enter the six-character code shown on your Google TV."
            }
            is ConnectionStatus.Connected -> if (connection.host == device.host) {
                showGooglePin = false
                connecting = false
                if (!connected) rememberPairing(device)
            }
            is ConnectionStatus.Connecting -> status = connection.message
            is ConnectionStatus.Error -> { showGooglePin = false; connected = false; status = connection.message }
            is ConnectionStatus.Disconnected -> { connected = false; showGooglePin = false }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            googleTvClient.disconnect()
            vendorClient.close()
            CoroutineScope(Dispatchers.IO).launch { fireClient.disconnect() }
        }
    }

    fun sendKey(key: String) {
        val target = selected ?: return
        if (!connected || connecting || queuedCommands >= 8) return
        val sessionAttempt = attempt
        queuedCommands++
        scope.launch {
            try {
                sessionLock.withLock {
                    if (attempt != sessionAttempt || selected?.let { DeviceRegistry.same(it, target) } != true || !connected)
                        return@withLock
                    val result = when (target.brand) {
                    "Roku" -> client.keypress(target, key)
                    "Fire TV" -> fireClient.keypress(target.host, key)
                    "Samsung", "LG" -> vendorClient.keypress(target, key)
                    "Google TV" -> {
                        val mapped = googleRemoteKey(key)
                        if (mapped == null) Result.failure(IllegalArgumentException("Unsupported Google TV command."))
                        else if ((googleTvClient.status.value as? ConnectionStatus.Connected)?.host != target.host)
                            Result.failure(IllegalStateException("Google TV is disconnected."))
                        else { googleTvClient.sendKey(mapped); Result.success(Unit) }
                    }
                    else -> Result.failure(IllegalArgumentException("Unsupported device."))
                }
                if (sessionAttempt != attempt) return@withLock
                result.onSuccess { if (!scanning) status = "Connected · ${target.name}" }.onFailure { error ->
                    status = error.message ?: "Command failed."
                    if (error !is IllegalArgumentException) connected = false
                }
                }
            } finally { queuedCommands-- }
        }
    }
    SpectraTheme(light) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = RoundedCornerShape(30.dp),
                    tonalElevation = 10.dp,
                    shadowElevation = 12.dp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                NavigationBar(
                    containerColor = Color.Transparent,
                    tonalElevation = 0.dp,
                    modifier = Modifier.navigationBarsPadding().heightIn(min = 72.dp)
                ) {
                    Page.entries.forEach { item ->
                        NavigationBarItem(
                            selected = page == item,
                            onClick = { page = item },
                            icon = { Icon(when(item) {
                                Page.Remote -> Icons.Rounded.Gamepad
                                Page.Devices -> Icons.Rounded.Tv
                                Page.ScreenShare -> Icons.Rounded.ScreenShare
                                Page.Settings -> Icons.Rounded.Settings
                            }, contentDescription = item.name) },
                            label = { Text(when (item) { Page.ScreenShare -> "Cast"; else -> item.name }, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 16.dp)) {
                Box(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 22.dp), contentAlignment = Alignment.Center) {
                    Image(
                        painter = painterResource(R.drawable.spectra_brand_icon),
                        contentDescription = null,
                        modifier = Modifier.align(Alignment.CenterStart).size(36.dp)
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("SPECTRA", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.6.sp)
                        Text("CONTROL BEYOND LIMITS", fontSize = 9.sp, letterSpacing = 2.0.sp, color = MaterialTheme.colorScheme.secondary)
                    }
                    Box(
                        Modifier.align(Alignment.CenterEnd).size(38.dp)
                            .background(MaterialTheme.colorScheme.surface, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Wifi, contentDescription = if (connected) "TV connected" else "TV not connected", tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary)
                    }
                }
                Crossfade(targetState = page, label = "spectra-page-transition") { activePage ->
                when (activePage) {
                    Page.Remote -> RemotePage(selected, status, connecting, connected,
                        onKey = ::sendKey, onRetry = { selected?.let(::openDevice) },
                        onDisconnect = ::disconnectSelected, onFind = { page = Page.Devices },
                        onRePair = { selected?.let { device ->
                            vendorClient.forget(device)
                            if (device.brand == "Google TV") KeyManagerHelper.forgetHost(context, device.host)
                            openDevice(device)
                        } })
                    Page.Devices -> DevicesPage(DeviceRegistry.merge(saved, discovered), selected, manualIp, manualBrand,
                        scanning || connecting, onIp = { manualIp = it }, onBrand = { manualBrand = it },
                        onScan = {
                            if (Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED
                            ) nearbyPermissionLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES) else scan()
                        },
                        onManual = {
                            val host = manualIp.trim()
                            val brand = manualBrand
                            openDevice(TvDevice("$brand at $host", host, DeviceRegistry.defaultPort(brand), brand, isTv = true))
                        },
                        onConnect = ::openDevice, onForget = { forgetTarget = it }, status = status)
                    Page.ScreenShare -> ScreenSharePage()
                    Page.Settings -> SettingsPage(light) {
                        light = it
                        preferences.edit().putBoolean("light_theme", it).apply()
                    }
                }
                }
                forgetTarget?.let { target ->
                    AlertDialog(onDismissRequest = { forgetTarget = null },
                        title = { Text("Forget ${target.name}?") },
                        text = { Text("SPECTRA will remove the saved device. You may need to authorize pairing on the TV again.") },
                        confirmButton = { TextButton(onClick = { forgetDevice(target); forgetTarget = null }) { Text("Forget") } },
                        dismissButton = { TextButton(onClick = { forgetTarget = null }) { Text("Cancel") } })
                }
                if (showGooglePin) {
                    AlertDialog(
                        onDismissRequest = { disconnectSelected() },
                        title = { Text("Pair with Google TV") },
                        text = {
                            Column {
                                Text("Enter the six-character code displayed on your television.")
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = googlePin, onValueChange = { value ->
                                    googlePin = value.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                                }, label = { Text("TV pairing code") }, singleLine = true)
                            }
                        },
                        confirmButton = {
                            TextButton(enabled = googlePin.length == 6, onClick = {
                                val pin = googlePin
                                showGooglePin = false
                                scope.launch { googleTvClient.finishPairing(pin) }
                            }) { Text("Pair") }
                        },
                        dismissButton = { TextButton(onClick = { disconnectSelected() }) { Text("Cancel") } }
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun RemotePage(device: TvDevice?, status: String, busy: Boolean, connected: Boolean,
                       onKey: (String) -> Unit, onRetry: () -> Unit, onDisconnect: () -> Unit,
                       onFind: () -> Unit, onRePair: () -> Unit) {
    var showNumberPad by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("TV REMOTE", fontSize = 10.sp, letterSpacing = 2.2.sp, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(5.dp))
        Text(device?.name ?: "No TV connected", color = MaterialTheme.colorScheme.secondary, fontSize = 13.sp)
        if (connected) {
            Text("Connected · ready to control", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
        } else if (device != null) {
            Text(if (busy) "Connecting…" else if (device.verified) "Paired · offline" else "Not paired", color = MaterialTheme.colorScheme.secondary, fontSize = 11.sp)
        }
        if (device != null && !connected) Text(status, color = MaterialTheme.colorScheme.secondary,
            fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(16.dp))

        if (device == null) {
            Text("Your remote is ready.", fontSize = 23.sp, fontWeight = FontWeight.Medium)
            Text("Find a television on your Wi-Fi network to begin pairing.", color = MaterialTheme.colorScheme.secondary)
            Button(onClick = onFind) { Text("Find TVs") }
        } else {
            Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                if (!connected && !busy) TextButton(onClick = onRetry) { Text("Retry") }
                if (!connected && !busy && device.verified && device.brand in setOf("Samsung", "LG", "Google TV"))
                    TextButton(onClick = onRePair) { Text("Re-pair") }
                TextButton(onClick = onDisconnect, enabled = !busy || device.brand == "Google TV") { Text("Disconnect") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp))
            val supportsVolume = device.isTv || device.brand in setOf("Fire TV", "Samsung", "LG", "Google TV")
            val supportsChannels = device.brand != "Fire TV" && (device.isTv || device.brand in setOf("Samsung", "LG", "Google TV"))

            // Familiar top row: power, home and back are separated from navigation.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RemoteButton("Power", "PowerOff", onKey, connected && !busy,
                    modifier = Modifier.weight(1f), buttonHeight = 50.dp, pill = true)
                RemoteButton("Home", "Home", onKey, connected && !busy,
                    modifier = Modifier.weight(1f), buttonHeight = 50.dp, pill = true)
                RemoteButton("Back", "Back", onKey, connected && !busy,
                    modifier = Modifier.weight(1f), buttonHeight = 50.dp, pill = true)
            }

            Spacer(Modifier.height(22.dp))

            // Main navigation is the largest, easiest-to-reach control.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (supportsVolume) {
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("VOLUME", fontSize = 9.sp, letterSpacing = 1.2.sp, color = MaterialTheme.colorScheme.secondary)
                        RemoteButton("＋", "VolumeUp", onKey, connected && !busy,
                            buttonWidth = 58.dp, buttonHeight = 62.dp, pill = true)
                        RemoteButton("Mute", "VolumeMute", onKey, connected && !busy,
                            buttonWidth = 58.dp, buttonHeight = 54.dp, pill = true)
                        RemoteButton("－", "VolumeDown", onKey, connected && !busy,
                            buttonWidth = 58.dp, buttonHeight = 62.dp, pill = true)
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.weight(3f).aspectRatio(1f)
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceEvenly
                    ) {
                        RemoteButton("↑", "Up", onKey, connected && !busy,
                            modifier = Modifier.weight(1f).width(52.dp), buttonWidth = 52.dp, buttonHeight = 48.dp, flexibleHeight = true)
                        Row(
                            Modifier.fillMaxWidth().weight(1f),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RemoteButton("←", "Left", onKey, connected && !busy,
                                modifier = Modifier.weight(1f).fillMaxHeight(), buttonWidth = 48.dp, buttonHeight = 48.dp, flexibleHeight = true)
                            Surface(
                                shape = CircleShape,
                                color = if (connected && !busy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                modifier = Modifier.weight(1f).fillMaxHeight().padding(2.dp),
                                onClick = { onKey("Select") },
                                enabled = connected && !busy
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("OK", color = if (connected && !busy) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                }
                            }
                            RemoteButton("→", "Right", onKey, connected && !busy,
                                modifier = Modifier.weight(1f).fillMaxHeight(), buttonWidth = 48.dp, buttonHeight = 48.dp, flexibleHeight = true)
                        }
                        RemoteButton("↓", "Down", onKey, connected && !busy,
                            modifier = Modifier.weight(1f).width(52.dp), buttonWidth = 52.dp, buttonHeight = 48.dp, flexibleHeight = true)
                    }
                }

                if (supportsChannels) {
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("CHANNEL", fontSize = 9.sp, letterSpacing = 1.2.sp, color = MaterialTheme.colorScheme.secondary)
                        RemoteButton("CH ＋", "ChannelUp", onKey, connected && !busy,
                            buttonWidth = 58.dp, buttonHeight = 62.dp, pill = true)
                        RemoteButton("CH －", "ChannelDown", onKey, connected && !busy,
                            buttonWidth = 58.dp, buttonHeight = 62.dp, pill = true)
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(22.dp))

            // Transport controls use wide targets instead of tiny circular buttons.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                RemoteButton("Rewind", "Rev", onKey, connected && !busy,
                    modifier = Modifier.weight(1f), buttonHeight = 54.dp, pill = true)
                RemoteButton("Play", "Play", onKey, connected && !busy,
                    modifier = Modifier.weight(1f), buttonHeight = 54.dp, pill = true)
                RemoteButton("Forward", "Fwd", onKey, connected && !busy,
                    modifier = Modifier.weight(1f), buttonHeight = 54.dp, pill = true)
            }

            if (device.isTv && device.brand in setOf("Roku", "Samsung", "LG", "Google TV")) {
                Spacer(Modifier.height(18.dp))
                Text("INPUT SOURCE", fontSize = 9.sp, letterSpacing = 1.5.sp, color = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteButton(if (device.brand == "Google TV") "Input" else "TV", "InputTuner", onKey, connected && !busy,
                        modifier = Modifier.weight(1f), buttonHeight = 48.dp, pill = true)
                    if (device.brand != "Google TV") {
                    RemoteButton("HDMI 1", "InputHDMI1", onKey, connected && !busy,
                        modifier = Modifier.weight(1f), buttonHeight = 48.dp, pill = true)
                    RemoteButton("HDMI 2", "InputHDMI2", onKey, connected && !busy,
                        modifier = Modifier.weight(1f), buttonHeight = 48.dp, pill = true)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            TextButton(onClick = { showNumberPad = !showNumberPad }) {
                Icon(Icons.Rounded.Dialpad, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (showNumberPad) "Hide number pad" else "Show number pad")
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (showNumberPad) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (showNumberPad) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9), listOf(0)).forEach { digitRow ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            digitRow.forEach { digit ->
                                RemoteButton(digit.toString(), "Lit_$digit", onKey, connected && !busy,
                                    modifier = Modifier.weight(1f), buttonHeight = 48.dp, pill = true)
                            }
                            if (digitRow.size == 1) Spacer(Modifier.weight(2f))
                        }
                    }
                    RemoteButton("Search", "Search", onKey, connected && !busy,
                        modifier = Modifier.fillMaxWidth(), buttonHeight = 48.dp, pill = true)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        if (device == null || connected) Text(status, color = MaterialTheme.colorScheme.secondary, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun RemoteButton(
    label: String,
    key: String,
    onKey: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    buttonWidth: androidx.compose.ui.unit.Dp = 58.dp,
    buttonHeight: androidx.compose.ui.unit.Dp = 58.dp,
    pill: Boolean = false,
    flexibleHeight: Boolean = false
) {
    val repeatWhileHeld = key in setOf(
        "Up", "Down", "Left", "Right",
        "VolumeUp", "VolumeDown",
        "ChannelUp", "ChannelDown",
        "Rev", "Fwd"
    )
    val scope = rememberCoroutineScope()
    val currentKeyHandler by rememberUpdatedState(onKey)
    FilledTonalButton(
        onClick = { currentKeyHandler(key) },
        enabled = enabled,
        modifier = modifier
            .padding(2.dp)
            .then(if (flexibleHeight) Modifier else if (modifier == Modifier) Modifier.size(buttonWidth, buttonHeight) else Modifier.height(buttonHeight))
            .then(if (repeatWhileHeld && enabled) Modifier.pointerInput(key, enabled) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val repeatJob = scope.launch {
                        delay(420)
                        while (isActive) {
                            currentKeyHandler(key)
                            delay(180)
                        }
                    }
                    try { waitForUpOrCancellation(pass = PointerEventPass.Initial) }
                    finally { repeatJob.cancel() }
                }
            } else Modifier),
        shape = if (pill) RoundedCornerShape(17.dp) else CircleShape,
        contentPadding = PaddingValues(horizontal = if (pill) 7.dp else 0.dp, vertical = 0.dp)
    ) {
        val icon = when (key) {
            "Up" -> Icons.Rounded.KeyboardArrowUp
            "Down" -> Icons.Rounded.KeyboardArrowDown
            "Left" -> Icons.Rounded.KeyboardArrowLeft
            "Right" -> Icons.Rounded.KeyboardArrowRight
            "Home" -> Icons.Rounded.Home
            "Back" -> Icons.Rounded.ArrowBack
            "Info" -> Icons.Rounded.Info
            "VolumeUp" -> Icons.Rounded.VolumeUp
            "VolumeDown" -> Icons.Rounded.VolumeDown
            "VolumeMute" -> Icons.Rounded.VolumeOff
            "Play" -> Icons.Rounded.PlayArrow
            "Pause" -> Icons.Rounded.Pause
            "Rev" -> Icons.Rounded.FastRewind
            "Fwd" -> Icons.Rounded.FastForward
            "PowerOff" -> Icons.Rounded.PowerSettingsNew
            "Search" -> Icons.Rounded.Search
            "InputTuner", "InputHDMI1", "InputHDMI2", "InputHDMI3", "InputHDMI4" -> Icons.Rounded.Tv
            else -> null
        }
        if (pill) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
                Text(label, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        } else if (icon != null) {
            Icon(icon, contentDescription = key, modifier = Modifier.size(25.dp))
        } else {
            Text(label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun googleRemoteKey(key: String): RemoteKey? = when (key) {
    "Up" -> RemoteKey.DPAD_UP
    "Down" -> RemoteKey.DPAD_DOWN
    "Left" -> RemoteKey.DPAD_LEFT
    "Right" -> RemoteKey.DPAD_RIGHT
    "Select" -> RemoteKey.DPAD_CENTER
    "Enter" -> RemoteKey.ENTER
    "Home" -> RemoteKey.HOME
    "Back" -> RemoteKey.BACK
    "Info" -> RemoteKey.INFO
    "Play", "Pause" -> RemoteKey.MEDIA_PLAY_PAUSE
    "Rev" -> RemoteKey.MEDIA_REWIND
    "Fwd" -> RemoteKey.MEDIA_FAST_FORWARD
    "VolumeUp" -> RemoteKey.VOLUME_UP
    "VolumeDown" -> RemoteKey.VOLUME_DOWN
    "VolumeMute" -> RemoteKey.VOLUME_MUTE
    "ChannelUp" -> RemoteKey.CHANNEL_UP
    "ChannelDown" -> RemoteKey.CHANNEL_DOWN
    "PowerOff" -> RemoteKey.POWER
    "Search" -> RemoteKey.SEARCH
    "InputTuner", "InputHDMI1", "InputHDMI2", "InputHDMI3", "InputHDMI4" -> RemoteKey.TV_INPUT
    else -> key.removePrefix("Lit_").toIntOrNull()?.let { digit ->
        listOf(RemoteKey.DIGIT_0, RemoteKey.DIGIT_1, RemoteKey.DIGIT_2, RemoteKey.DIGIT_3, RemoteKey.DIGIT_4,
            RemoteKey.DIGIT_5, RemoteKey.DIGIT_6, RemoteKey.DIGIT_7, RemoteKey.DIGIT_8, RemoteKey.DIGIT_9).getOrNull(digit)
    }
}
@Composable
private fun DevicesPage(devices: List<TvDevice>, selected: TvDevice?, manualIp: String, manualBrand: String, busy: Boolean,
                        onIp: (String) -> Unit, onBrand: (String) -> Unit, onScan: () -> Unit, onManual: () -> Unit,
                        onConnect: (TvDevice) -> Unit, onForget: (TvDevice) -> Unit, status: String) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Devices", style = MaterialTheme.typography.headlineLarge)
            Text("Your paired televisions and nearby devices", color = MaterialTheme.colorScheme.secondary)
        }
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Nearby televisions", style = MaterialTheme.typography.titleMedium)
                        Text("Scan your local network", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                    }
                    Text("LOCAL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                Button(onClick = onScan, enabled = !busy, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Search, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (busy) "Searching…" else "Find nearby TVs")
                }
                Text("A TV appearing here means it was discovered, not yet paired. SPECTRA enables the remote only after the TV accepts a control connection.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            }
        }
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Manual connection", style = MaterialTheme.typography.titleMedium)
                var brandMenuOpen by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { brandMenuOpen = true }, enabled = !busy,
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                        Text("TV platform  ·  $manualBrand")
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Rounded.ExpandMore, contentDescription = null)
                    }
                    DropdownMenu(expanded = brandMenuOpen, onDismissRequest = { brandMenuOpen = false }) {
                        listOf("Roku", "Fire TV", "Google TV", "Samsung", "LG").forEach { brand ->
                            DropdownMenuItem(text = { Text(brand) }, onClick = {
                                onBrand(brand); brandMenuOpen = false
                            })
                        }
                    }
                }
                OutlinedTextField(value = manualIp, onValueChange = onIp, label = { Text("TV IP address") },
                    placeholder = { Text("192.168.1.100") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    shape = RoundedCornerShape(14.dp))
                OutlinedButton(onClick = onManual, enabled = !busy && manualIp.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Text("Connect by IP")
                }
            }
        }
        if (devices.isNotEmpty()) {
            Text("YOUR TELEVISIONS", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary, letterSpacing = 1.5.sp)
            devices.forEach { device ->
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(device.model ?: device.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            Text("${device.brand}  ·  ${device.host}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary, maxLines = 1)
                            Text(if (device.verified) "Paired · saved"
                                else if (device.brand == "Google Cast") "Cast receiver"
                                else if (!DeviceRegistry.supportsRemote(device.brand)) "Discovery only"
                                else "Found · pairing required", style = MaterialTheme.typography.labelSmall,
                                color = if (device.verified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            TextButton(onClick = { onConnect(device) }, enabled = !busy &&
                                (DeviceRegistry.supportsRemote(device.brand) || device.brand == "Google Cast")) {
                                Text(if (device.verified) "Open" else if (device.brand == "Google Cast") "Cast" else "Pair")
                            }
                            if (device.verified) TextButton(onClick = { onForget(device) }, enabled = !busy) { Text("Forget") }
                        }
                    }
                }
            }
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ScreenSharePage() {
    val context = LocalContext.current
    var status by remember { mutableStateOf("No screen-sharing session is currently managed by SPECTRA.") }

    fun openSystemSharingControls(message: String) {
        try {
            context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS))
            status = message
        } catch (_: Exception) {
            status = "Open Quick Settings and choose Smart View, Cast or Screen sharing. Android controls the active wireless-display session."
        }
    }

    val centeredText = Modifier.fillMaxWidth()
    val centerTextAlign = androidx.compose.ui.text.style.TextAlign.Center

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Text(
            "Screen sharing",
            modifier = centeredText,
            style = MaterialTheme.typography.headlineLarge,
            textAlign = centerTextAlign
        )
        Text(
            "Connect your phone and television using a display protocol both devices support.",
            modifier = centeredText,
            color = MaterialTheme.colorScheme.secondary,
            textAlign = centerTextAlign
        )

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    Icons.Rounded.CastConnected,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(38.dp)
                )
                Text(
                    "Phone → TV",
                    modifier = centeredText,
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = centerTextAlign
                )
                Text(
                    "Mirror your phone display to a compatible TV. On Samsung phones, use Smart View from Quick Settings; other Android devices may use Cast or Wireless display.",
                    modifier = centeredText,
                    color = MaterialTheme.colorScheme.secondary,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = centerTextAlign
                )
                Button(
                    onClick = { openSystemSharingControls("System display controls opened. Choose your TV and approve the request on its screen.") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.ScreenShare, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Start screen sharing")
                    }
                }
                OutlinedButton(
                    onClick = { openSystemSharingControls("System sharing controls opened. Select the connected TV and tap Disconnect. On Samsung, open Quick Settings → Smart View → Disconnect.") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.StopCircle, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Disconnect screen sharing")
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    Icons.Rounded.Tv,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp)
                )
                Text(
                    "TV → phone",
                    modifier = centeredText,
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = centerTextAlign
                )
                Text(
                    "Live viewing of the TV's screen on your phone requires a screen-streaming receiver or capture service running on the television. Ordinary Samsung, LG, Roku and Fire TV remote protocols do not provide the TV's live picture. SPECTRA will not pretend a remote connection is a video feed.",
                    modifier = centeredText,
                    color = MaterialTheme.colorScheme.secondary,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = centerTextAlign
                )
                Text(
                    "This feature needs a compatible TV-side receiver. It is not available as a universal function for the currently supported TV adapters.",
                    modifier = centeredText,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = centerTextAlign
                )
            }
        }
        Text(
            status,
            modifier = centeredText,
            color = MaterialTheme.colorScheme.secondary,
            style = MaterialTheme.typography.bodySmall,
            textAlign = centerTextAlign
        )
    }
}

@Composable
private fun SettingsPage(light: Boolean, onLight: (Boolean) -> Unit) {
    val uriHandler = LocalUriHandler.current
    val base = "https://site.almaghribisystems.workers.dev/spectra"
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("Settings", fontSize = 27.sp, fontWeight = FontWeight.Medium, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        ListItem(headlineContent = { Text("Light appearance") }, supportingContent = { Text("Switch between ivory and graphite themes.") },
            trailingContent = { Switch(checked = light, onCheckedChange = onLight) })
        HorizontalDivider()
        ListItem(headlineContent = { Text("About SPECTRA") }, supportingContent = { Text("Control beyond limits.\nAlMaghribi Systems · Version ${BuildConfig.VERSION_NAME}") })
        HorizontalDivider()
        Text("LEGAL & SUPPORT", modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp),
            fontSize = 10.sp, letterSpacing = 2.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        ListItem(headlineContent = { Text("Privacy policy") }, supportingContent = { Text("How SPECTRA handles information and local-network access.") },
            trailingContent = { TextButton(onClick = { uriHandler.openUri("$base/privacy") }) { Text("Open") } })
        HorizontalDivider()
        ListItem(headlineContent = { Text("Terms & conditions") }, supportingContent = { Text("Terms governing use of the SPECTRA application.") },
            trailingContent = { TextButton(onClick = { uriHandler.openUri("$base/terms") }) { Text("Open") } })
        HorizontalDivider()
        ListItem(headlineContent = { Text("Support centre") }, supportingContent = { Text("Help, troubleshooting and device compatibility.") },
            trailingContent = { TextButton(onClick = { uriHandler.openUri("$base/support") }) { Text("Open") } })
        HorizontalDivider()
        ListItem(headlineContent = { Text("Email SPECTRA support") }, supportingContent = { Text("almaghribisystems@gmail.com") },
            trailingContent = { TextButton(onClick = { uriHandler.openUri("mailto:almaghribisystems@gmail.com?subject=SPECTRA%20Support") }) { Text("Email") } })
        HorizontalDivider()
        ListItem(headlineContent = { Text("Compatibility") }, supportingContent = { Text("Supported TV platforms, features and limitations.") },
            trailingContent = { TextButton(onClick = { uriHandler.openUri("$base/compatibility") }) { Text("Open") } })
        HorizontalDivider()
        Text("Legal documents open on the official AlMaghribi Systems website.",
            color = MaterialTheme.colorScheme.secondary, fontSize = 12.sp,
            modifier = Modifier.padding(top = 16.dp, bottom = 24.dp))
    }
}
