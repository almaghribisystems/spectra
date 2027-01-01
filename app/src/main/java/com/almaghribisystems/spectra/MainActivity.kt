package com.almaghribisystems.spectra

import android.os.Bundle
import android.content.Intent
import android.provider.Settings
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.media.AudioManager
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.CoroutineStart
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
import androidx.compose.runtime.saveable.rememberSaveable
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

private const val PREF_PHONE_KEYS_TV = "phone_volume_keys_tv"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SpectraApp(lifecycle, onExit = { finish() }, onPhoneVolumeRouting = ::applyPhoneVolumeRouting) }
    }

    override fun onResume() {
        super.onResume()
        applyPhoneVolumeRouting(getSharedPreferences("spectra_local", android.content.Context.MODE_PRIVATE).getBoolean(PREF_PHONE_KEYS_TV, true))
    }

    private fun applyPhoneVolumeRouting(allowTv: Boolean) {
        // Do not intercept physical keys or use a privileged audio adjustment API.
        // When disabled, release any Activity-specific remote controller and tell Android
        // to prefer the local media stream. Android still owns active system cast routes.
        if (!allowTv) {
            setMediaController(null)
            setVolumeControlStream(AudioManager.STREAM_MUSIC)
        } else {
            setVolumeControlStream(AudioManager.USE_DEFAULT_STREAM_TYPE)
        }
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
private fun SpectraApp(lifecycle: Lifecycle, onExit: () -> Unit, onPhoneVolumeRouting: (Boolean) -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("spectra_local", android.content.Context.MODE_PRIVATE) }
    var page by remember { mutableStateOf(Page.Remote) }
    var tourStep by rememberSaveable { mutableIntStateOf(if (preferences.getBoolean(ONBOARDING_PREF, false)) -1 else 0) }
    var initialTourPending by rememberSaveable { mutableStateOf(!preferences.getBoolean(ONBOARDING_PREF, false)) }
    var tourReturnPage by rememberSaveable { mutableStateOf(Page.Remote.name) }
    var showTourSkipped by rememberSaveable { mutableStateOf(false) }
    val tourActive = tourStep in SpectraTourStep.entries.indices
    fun finishTour(skipped: Boolean) {
        preferences.edit().putBoolean(ONBOARDING_PREF, true).apply()
        tourStep = -1
        initialTourPending = false
        page = Page.valueOf(tourReturnPage)
        showTourSkipped = skipped
    }
    LaunchedEffect(tourStep) {
        SpectraTourStep.entries.getOrNull(tourStep)?.let { page = Page.valueOf(it.pageName) }
    }
    var light by remember { mutableStateOf(preferences.getBoolean("light_theme", false)) }
    var phoneKeysTv by remember { mutableStateOf(preferences.getBoolean(PREF_PHONE_KEYS_TV, true)) }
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
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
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
    LaunchedEffect(selected?.host, selected?.brand, attempt, initialTourPending) {
        // Avoid initiating a connection or pairing during a first-use guide.
        // Replaying the guide never changes the existing connection lifecycle.
        if (initialTourPending) return@LaunchedEffect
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

    fun sendKey(key: String, repeating: Boolean) {
        val target = selected ?: return
        if (tourActive || page != Page.Remote || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            showGooglePin || forgetTarget != null || !connected || connecting || queuedCommands >= 8) return
        // Repeats never queue behind a slow transport or reconnect. A single already
        // dispatched command may finish, but release cannot leave a repeat backlog.
        if (repeating && (key !in REPEAT_SAFE_KEYS || queuedCommands != 0)) return
        val sessionAttempt = attempt
        queuedCommands++
        scope.launch(start = if (repeating) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT) {
            try {
                suspend fun dispatch() {
                    if (attempt != sessionAttempt || selected?.let { DeviceRegistry.same(it, target) } != true ||
                        !connected || connecting || page != Page.Remote || showGooglePin || forgetTarget != null ||
                        !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
                    val result = when (target.brand) {
                        "Roku" -> client.keypress(target, key)
                        "Fire TV" -> fireClient.keypress(target.host, key)
                        "Samsung", "LG" -> vendorClient.keypress(target, key)
                        "Google TV" -> {
                            val mapped = googleRemoteKey(key)
                            if (mapped == null) Result.failure(IllegalArgumentException("Unsupported Google TV command."))
                            else if ((googleTvClient.status.value as? ConnectionStatus.Connected)?.host != target.host)
                                Result.failure(IllegalStateException("Google TV is disconnected."))
                            else {
                                if (repeating) {
                                    if (!googleTvClient.trySendRepeatKey(mapped)) return
                                } else googleTvClient.sendKey(mapped)
                                Result.success(Unit)
                            }
                        }
                        else -> Result.failure(IllegalArgumentException("Unsupported device."))
                    }
                    if (sessionAttempt != attempt) return
                    result.onSuccess { if (!scanning) status = "Connected · ${target.name}" }.onFailure { error ->
                        status = error.message ?: "Command failed."
                        if (error !is IllegalArgumentException) connected = false
                    }
                }
                if (repeating) {
                    if (!sessionLock.tryLock()) return@launch
                    try { dispatch() } finally { sessionLock.unlock() }
                } else {
                    sessionLock.withLock { dispatch() }
                }
            } finally { queuedCommands-- }
        }
    }
    SpectraTheme(light) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                Box(
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val colors = MaterialTheme.colorScheme
                    Surface(
                        color = colors.surface.copy(alpha = 0.93f),
                        contentColor = colors.onSurface,
                        shape = RoundedCornerShape(40.dp),
                        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.8f)),
                        shadowElevation = 12.dp,
                        modifier = Modifier.widthIn(max = 500.dp).fillMaxWidth()
                    ) {
                        NavigationBar(
                            containerColor = Color.Transparent,
                            tonalElevation = 0.dp,
                            windowInsets = WindowInsets(0, 0, 0, 0),
                            modifier = Modifier.background(Brush.verticalGradient(listOf(
                                colors.onSurface.copy(alpha = 0.08f), colors.surface.copy(alpha = 0.18f),
                                colors.background.copy(alpha = 0.12f)
                            ))).heightIn(min = 74.dp)
                        ) {
                            Page.entries.forEach { item ->
                                val label = if (item == Page.ScreenShare) "Cast" else item.name
                                NavigationBarItem(
                                    selected = page == item,
                                    onClick = { if (!tourActive) page = item },
                                    icon = { Icon(when (item) {
                                        Page.Remote -> Icons.Rounded.Gamepad
                                        Page.Devices -> Icons.Rounded.Tv
                                        Page.ScreenShare -> Icons.Rounded.ScreenShare
                                        Page.Settings -> Icons.Rounded.Settings
                                    }, contentDescription = null, modifier = Modifier.size(24.dp)) },
                                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = colors.onPrimaryContainer,
                                        selectedTextColor = colors.primary,
                                        indicatorColor = colors.primaryContainer,
                                        unselectedIconColor = colors.onSurfaceVariant,
                                        unselectedTextColor = colors.secondary
                                    )
                                )
                            }
                        }
                    }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 16.dp)) {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
                    Image(
                        painter = painterResource(R.drawable.spectra_brand_icon),
                        contentDescription = null,
                        modifier = Modifier.align(Alignment.CenterStart).size(36.dp)
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("SPECTRA", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.6.sp)
                        Text("CONTROL BEYOND LIMITS", fontSize = 9.sp, letterSpacing = 2.0.sp, color = MaterialTheme.colorScheme.secondary)
                    }
                    TextButton(onClick = onExit, modifier = Modifier.align(Alignment.CenterEnd),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.ExitToApp, contentDescription = null, modifier = Modifier.size(22.dp))
                            Text("Exit", fontSize = 10.sp, textAlign = TextAlign.Center)
                        }
                    }
                }
                Crossfade(targetState = page, label = "spectra-page-transition") { activePage ->
                when (activePage) {
                    Page.Remote -> RemotePage(selected, status, connecting, connected && page == Page.Remote && lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && !showGooglePin && forgetTarget == null,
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
                    Page.Settings -> SettingsPage(light, phoneKeysTv,
                        onReplayTour = {
                            tourReturnPage = page.name
                            showTourSkipped = false
                            tourStep = 0
                        },
                        onLight = { value ->
                            light = value
                            preferences.edit().putBoolean("light_theme", value).apply()
                        },
                        onPhoneKeysTv = { value ->
                            phoneKeysTv = value
                            preferences.edit().putBoolean(PREF_PHONE_KEYS_TV, value).apply()
                            onPhoneVolumeRouting(value)
                        })
                }
                }
                forgetTarget?.let { target ->
                    AlertDialog(onDismissRequest = { forgetTarget = null },
                        title = { Text("Forget ${target.name}?") },
                        text = { Text("SPECTRA will remove the saved device. You may need to authorize pairing on the TV again.") },
                        confirmButton = { TextButton(onClick = { forgetDevice(target); forgetTarget = null }) { Text("Forget") } },
                        dismissButton = { TextButton(onClick = { forgetTarget = null }) { Text("Cancel") } })
                }
                if (showGooglePin && !tourActive && !showTourSkipped) {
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
        if (tourActive) {
            SpectraOnboardingDialog(
                stepIndex = tourStep,
                onNext = {
                    val next = SpectraTourStep.nextIndex(tourStep)
                    if (next == null) finishTour(false) else tourStep = next
                },
                onBack = { tourStep = SpectraTourStep.previousIndex(tourStep) },
                onSkip = { finishTour(true) }
            )
        }
        if (showTourSkipped) {
            AlertDialog(
                onDismissRequest = { showTourSkipped = false },
                title = { Text("Guide skipped") },
                text = { Text("You can revisit the complete guide whenever you like in Settings → Guided tour.") },
                confirmButton = { TextButton(onClick = { showTourSkipped = false }) { Text("Understood") } }
            )
        }
    }
}

private val REPEAT_SAFE_KEYS = setOf(
    "Up", "Down", "Left", "Right", "VolumeUp", "VolumeDown", "ChannelUp", "ChannelDown", "Rev", "Fwd"
)
private const val REPEAT_INTERVAL_MS = 220L
private const val MAX_HOLD_REPEATS = 30

@Composable
private fun RemotePage(device: TvDevice?, status: String, busy: Boolean, connected: Boolean,
                       onKey: (String, Boolean) -> Unit, onRetry: () -> Unit, onDisconnect: () -> Unit,
                       onFind: () -> Unit, onRePair: () -> Unit) {
    var showNumberPad by remember { mutableStateOf(false) }
    val enabled = connected && !busy
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 520.dp
        val viewportWidth = maxWidth
        val sideBySide = viewportWidth >= 260.dp
        val volumeWidth = if (viewportWidth < 330.dp) 80.dp else 92.dp
        val primaryButtonHeight = if (compact) 48.dp else 55.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 12.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(device?.name ?: "No TV connected", color = colors.onSurface, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                Text(if (connected) "Connected · TV remote" else if (busy) "Connecting…" else if (device?.verified == true) "Paired · Offline" else "Not paired",
                    color = if (connected) colors.primary else colors.secondary, fontSize = 11.sp, textAlign = TextAlign.Center)
            }
            if (device == null) {
                Surface(shape = RoundedCornerShape(24.dp), color = colors.surface, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Tv, contentDescription = null, modifier = Modifier.size(40.dp), tint = colors.primary)
                        Text("Your remote is ready", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                        Text("Find a television on your Wi-Fi network to begin pairing.", color = colors.secondary, textAlign = TextAlign.Center)
                        Button(onClick = onFind, modifier = Modifier.fillMaxWidth()) { Text("Find TVs", textAlign = TextAlign.Center) }
                    }
                }
            } else {
                val supportsVolume = device.isTv || device.brand in setOf("Fire TV", "Samsung", "LG", "Google TV")
                val supportsChannels = device.brand != "Fire TV" && (device.isTv || device.brand in setOf("Samsung", "LG", "Google TV"))
                // Primary controls precede every secondary section, with volume and navigation
                // in one compact row on normal portrait phones. Small multi-window screens and
                // larger accessibility text can still scroll instead of losing any control.
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    RemoteButton("Power", "PowerOff", onKey, enabled, Modifier.weight(1f), buttonHeight = primaryButtonHeight)
                    RemoteButton("Home", "Home", onKey, enabled, Modifier.weight(1f), buttonHeight = primaryButtonHeight)
                    RemoteButton("Back", "Back", onKey, enabled, Modifier.weight(1f), buttonHeight = primaryButtonHeight)
                }
                if (supportsVolume && sideBySide) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            val diameter = maxWidth.coerceAtMost(if (compact) 192.dp else 222.dp)
                            DirectionPad(onKey, enabled, diameter)
                        }
                        CompactVolumePanel(enabled, onKey, Modifier.width(volumeWidth))
                    }
                } else {
                    DirectionPad(onKey, enabled, viewportWidth.coerceAtMost(if (compact) 192.dp else 222.dp))
                    if (supportsVolume) CompactVolumePanel(enabled, onKey, Modifier.width(92.dp))
                }

                // Secondary playback/channel/source/pairing actions remain below the core controls.
                if (!connected) Text(status, color = colors.secondary, fontSize = 12.sp, textAlign = TextAlign.Center)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                    if (!connected && !busy) TextButton(onClick = onRetry) { Text("Retry") }
                    if (!connected && !busy && device.verified && device.brand in setOf("Samsung", "LG", "Google TV"))
                        TextButton(onClick = onRePair) { Text("Re-pair") }
                    TextButton(onClick = onDisconnect, enabled = !busy || device.brand == "Google TV") { Text("Disconnect") }
                }
                if (supportsChannels) {
                    Text("CHANNEL", fontSize = 10.sp, letterSpacing = 1.2.sp, color = colors.secondary, textAlign = TextAlign.Center)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RemoteButton("CH +", "ChannelUp", onKey, enabled, Modifier.weight(1f), buttonHeight = 52.dp)
                        RemoteButton("CH −", "ChannelDown", onKey, enabled, Modifier.weight(1f), buttonHeight = 52.dp)
                    }
                }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteButton("Rewind", "Rev", onKey, enabled, Modifier.weight(1f), buttonHeight = 60.dp)
                RemoteButton("Play", "Play", onKey, enabled, Modifier.weight(1f), buttonHeight = 60.dp)
                RemoteButton("Forward", "Fwd", onKey, enabled, Modifier.weight(1f), buttonHeight = 60.dp)
            }
            if (device.isTv && device.brand in setOf("Roku", "Samsung", "LG", "Google TV")) {
                Text("INPUT SOURCE", fontSize = 10.sp, letterSpacing = 1.2.sp, color = colors.secondary, textAlign = TextAlign.Center)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteButton(if (device.brand == "Google TV") "Input" else "TV", "InputTuner", onKey, enabled, Modifier.weight(1f), buttonHeight = 60.dp)
                    if (device.brand != "Google TV") {
                        RemoteButton("HDMI 1", "InputHDMI1", onKey, enabled, Modifier.weight(1f), buttonHeight = 60.dp)
                        RemoteButton("HDMI 2", "InputHDMI2", onKey, enabled, Modifier.weight(1f), buttonHeight = 60.dp)
                    }
                }
            }
            TextButton(onClick = { showNumberPad = !showNumberPad }) {
                Icon(Icons.Rounded.Dialpad, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (showNumberPad) "Hide number pad" else "Show number pad", textAlign = TextAlign.Center)
                Spacer(Modifier.width(4.dp))
                Icon(if (showNumberPad) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            if (showNumberPad) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9)).forEach { digitRow ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            digitRow.forEach { digit -> RemoteButton(digit.toString(), "Lit_$digit", onKey, enabled, Modifier.weight(1f), buttonHeight = 52.dp) }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Spacer(Modifier.weight(1f))
                        RemoteButton("0", "Lit_0", onKey, enabled, Modifier.weight(1f), buttonHeight = 52.dp)
                        Spacer(Modifier.weight(1f))
                    }
                    RemoteButton("Search", "Search", onKey, enabled, Modifier.fillMaxWidth(), buttonHeight = 60.dp)
                }
            }
        }
        if (device == null || connected) Text(status, color = colors.secondary, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun DirectionPad(onKey: (String, Boolean) -> Unit, enabled: Boolean, diameter: androidx.compose.ui.unit.Dp) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = CircleShape, color = colors.surfaceVariant, border = BorderStroke(1.dp, colors.outline),
        modifier = Modifier.size(diameter)) {
        Column(Modifier.fillMaxSize().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            RemoteButton("Up", "Up", onKey, enabled, Modifier.weight(1f).width(60.dp), compact = true, flexibleHeight = true)
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                RemoteButton("Left", "Left", onKey, enabled, Modifier.weight(1f).fillMaxHeight(), compact = true, flexibleHeight = true)
                RemoteButton("OK", "Select", onKey, enabled, Modifier.weight(1f).fillMaxHeight(), compact = true, flexibleHeight = true, primary = true)
                RemoteButton("Right", "Right", onKey, enabled, Modifier.weight(1f).fillMaxHeight(), compact = true, flexibleHeight = true)
            }
            RemoteButton("Down", "Down", onKey, enabled, Modifier.weight(1f).width(60.dp), compact = true, flexibleHeight = true)
        }
    }
}

@Composable
private fun CompactVolumePanel(enabled: Boolean, onKey: (String, Boolean) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), color = colors.surface, modifier = modifier) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("VOL", fontSize = 9.sp, letterSpacing = 1.sp, color = colors.secondary, textAlign = TextAlign.Center)
            RelativeVolumeControl(enabled, onKey)
            RemoteButton("Mute", "VolumeMute", onKey, enabled, Modifier.fillMaxWidth(), buttonHeight = 48.dp)
        }
    }
}

/** Relative up/down gesture; never pretend a remote command exposes the actual TV volume. */
@Composable
private fun RelativeVolumeControl(enabled: Boolean, onKey: (String, Boolean) -> Unit) {
    val handler by rememberUpdatedState(onKey)
    val colors = MaterialTheme.colorScheme
    var dragPosition by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(enabled) { if (!enabled) dragPosition = 0f }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        RemoteButton("Volume up", "VolumeUp", onKey, enabled, Modifier.fillMaxWidth(), buttonHeight = 48.dp, compact = true)
        Box(
            Modifier.size(width = 54.dp, height = 48.dp)
                .semantics {
                    contentDescription = "Relative volume control"
                    stateDescription = "TV volume level unavailable; swipe up or down to adjust"
                    if (enabled) customActions = listOf(
                        CustomAccessibilityAction("Volume up") { handler("VolumeUp", false); true },
                        CustomAccessibilityAction("Volume down") { handler("VolumeDown", false); true }
                    )
                }
                .then(if (enabled) Modifier.pointerInput(Unit) {
                    var distance = 0f
                    var lastStep = 0L
                    var steps = 0
                    val threshold = 22.dp.toPx()
                    detectVerticalDragGestures(
                        onDragStart = { distance = 0f; lastStep = 0; steps = 0; dragPosition = 0f },
                        onDragEnd = { dragPosition = 0f },
                        onDragCancel = { dragPosition = 0f }
                    ) { change, delta ->
                        change.consume()
                        distance += delta
                        dragPosition = (dragPosition + delta / (threshold * 2)).coerceIn(-1f, 1f)
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (kotlin.math.abs(distance) >= threshold && steps < MAX_HOLD_REPEATS && now - lastStep >= REPEAT_INTERVAL_MS) {
                            handler(if (distance < 0) "VolumeUp" else "VolumeDown", true)
                            distance = 0f
                            lastStep = now
                            steps++
                        }
                    }
                } else Modifier), contentAlignment = Alignment.Center
        ) {
            Box(Modifier.size(width = 6.dp, height = 44.dp).background(colors.outline, RoundedCornerShape(8.dp)))
            Box(Modifier.offset(y = (dragPosition * 11).dp).size(width = 42.dp, height = 22.dp)
                .background(if (enabled) colors.primary else colors.surfaceVariant, RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) {
                Text("↕", color = if (enabled) colors.onPrimary else colors.secondary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
        RemoteButton("Volume down", "VolumeDown", onKey, enabled, Modifier.fillMaxWidth(), buttonHeight = 48.dp, compact = true)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteButton(
    label: String, key: String, onKey: (String, Boolean) -> Unit, enabled: Boolean,
    modifier: Modifier = Modifier, buttonHeight: androidx.compose.ui.unit.Dp = 58.dp,
    compact: Boolean = false, flexibleHeight: Boolean = false, primary: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val repeatWhileHeld = key in REPEAT_SAFE_KEYS
    val currentKeyHandler by rememberUpdatedState(onKey)
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    var holding by remember { mutableStateOf(false) }
    // combinedClickable suppresses the release click after a recognized long press.
    // No independent repeat job survives a release, cancelled press, disable or disposal.
    LaunchedEffect(pressed, holding, enabled, key) {
        if (!pressed || !enabled) { holding = false; return@LaunchedEffect }
        if (!holding || !repeatWhileHeld) return@LaunchedEffect
        repeat(MAX_HOLD_REPEATS - 1) {
            delay(REPEAT_INTERVAL_MS)
            if (!pressed || !enabled) return@LaunchedEffect
            currentKeyHandler(key, true)
        }
    }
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
    Surface(
        modifier = modifier.then(if (flexibleHeight) Modifier else Modifier.height(buttonHeight)),
        shape = if (compact) CircleShape else RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (pressed && enabled) colors.primary else colors.outline.copy(alpha = 0.72f)),
        color = if (!enabled) colors.surface.copy(alpha = 0.65f) else if (primary) colors.primary else colors.surfaceVariant,
        contentColor = if (!enabled) colors.onSurfaceVariant.copy(alpha = 0.6f) else if (primary) colors.onPrimary else colors.onSurface
    ) {
        Box(Modifier.fillMaxSize().then(if (compact && icon != null) Modifier.semantics { contentDescription = label } else Modifier)
            .combinedClickable(
                interactionSource = interactions, indication = LocalIndication.current, enabled = enabled, role = Role.Button,
                onLongClickLabel = if (repeatWhileHeld) "Repeat $label" else null,
                onLongClick = if (repeatWhileHeld) ({
                    currentKeyHandler(key, true)
                    if (pressed) holding = true
                }) else null,
                onClick = { currentKeyHandler(key, false) }
            ).padding(3.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                icon?.let { Icon(it, contentDescription = null, modifier = Modifier.size(if (compact) 28.dp else 21.dp)) }
                if (!compact || icon == null) Text(label, fontSize = if (compact) 17.sp else if (icon == null) 17.sp else 11.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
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
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.ScreenShare, contentDescription = null, modifier = Modifier.size(24.dp))
                        Text("Start screen sharing", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    }
                }
                OutlinedButton(
                    onClick = { openSystemSharingControls("System sharing controls opened. Select the connected TV and tap Disconnect. On Samsung, open Quick Settings → Smart View → Disconnect.") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.StopCircle, contentDescription = null, modifier = Modifier.size(24.dp))
                        Text("Disconnect screen sharing", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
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
private fun SettingsPage(light: Boolean, phoneKeysTv: Boolean, onReplayTour: () -> Unit, onLight: (Boolean) -> Unit, onPhoneKeysTv: (Boolean) -> Unit) {
    val uriHandler = LocalUriHandler.current
    val base = "https://site.almaghribisystems.workers.dev/spectra"
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("Settings", fontSize = 27.sp, fontWeight = FontWeight.Medium, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        ListItem(headlineContent = { Text("Light appearance") }, supportingContent = { Text("Switch between ivory and graphite themes.") },
            trailingContent = { Switch(checked = light, onCheckedChange = onLight) })
        HorizontalDivider()
        ListItem(headlineContent = { Text("Phone volume buttons control TV") },
            supportingContent = { Text("Turn off to prefer phone media volume while SPECTRA is open. Android may still control an active system Cast or Smart View session. The on-screen TV volume controls always remain available.") },
            trailingContent = { Switch(checked = phoneKeysTv, onCheckedChange = onPhoneKeysTv) })
        HorizontalDivider()
        ListItem(headlineContent = { Text("Guided tour") },
            supportingContent = { Text("Learn how to find your TV, use the remote, cast your screen and change settings.") },
            leadingContent = { Icon(Icons.Rounded.HelpOutline, contentDescription = null) },
            trailingContent = { TextButton(onClick = onReplayTour) { Text("Start") } })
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
