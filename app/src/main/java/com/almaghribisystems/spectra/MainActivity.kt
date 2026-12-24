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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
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
        setContent { SpectraApp() }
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
                verified = item.optBoolean("verified", true),
                isTv = item.optBoolean("isTv", true)
            ))
        }
    }
}

private fun savePairedDevices(preferences: android.content.SharedPreferences, devices: List<TvDevice>) {
    val array = org.json.JSONArray()
    devices.distinctBy { "${it.brand}:${it.host}" }.forEach { device ->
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
private fun SpectraApp() {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("spectra_local", android.content.Context.MODE_PRIVATE) }
    var page by remember { mutableStateOf(Page.Remote) }
    var light by remember { mutableStateOf(preferences.getBoolean("light_theme", false)) }
    val restoredDevices = remember(preferences) { loadPairedDevices(preferences) }
    var devices by remember { mutableStateOf(restoredDevices) }
    var selected by remember {
        mutableStateOf(restoredDevices.firstOrNull {
            it.host == preferences.getString("selected_tv_host", null) &&
                it.brand == preferences.getString("selected_tv_brand", null)
        })
    }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Scan your local network to find nearby televisions.") }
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
    LaunchedEffect(devices) { savePairedDevices(preferences, devices) }
    LaunchedEffect(selected) {
        selected?.let { device ->
            preferences.edit()
                .putString("selected_tv_host", device.host)
                .putString("selected_tv_brand", device.brand)
                .apply()
            if (device.verified) {
                val index = devices.indexOfFirst { it.host == device.host && it.brand == device.brand }
                devices = if (index >= 0) devices.toMutableList().also { it[index] = device }
                    else devices + device
            }
        }
    }
    LaunchedEffect(Unit) {
        val remembered = selected
        if (remembered != null && remembered.verified) {
            busy = true
            page = Page.Remote
            status = "Restoring your paired ${remembered.brand} connection…"
            when (remembered.brand) {
                "Samsung", "LG" -> vendorClient.connect(remembered)
                    .onSuccess { selected = remembered; status = "Reconnected · ${remembered.name}" }
                    .onFailure { status = it.message ?: "Could not reconnect to ${remembered.name}. Your pairing is still saved." }
                "Google TV" -> googleTvClient.connect(remembered.host)
                "Fire TV" -> fireClient.connect(remembered.host)
                    .onSuccess { status = "Reconnected · ${remembered.name}" }
                    .onFailure { status = it.message ?: "Could not reconnect. Your pairing is still saved." }
                "Roku" -> client.verify(remembered)
                    .onSuccess { selected = it.copy(verified = true); status = "Reconnected · ${remembered.name}" }
                    .onFailure { status = it.message ?: "Roku is unavailable. Your saved device remains in SPECTRA." }
            }
            busy = false
        }
    }
    val nearbyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        status = if (granted) "Nearby-device access granted. Tap Find nearby TVs to scan." else
            "Nearby-device permission is required to discover TVs on your Wi-Fi."
    }

    LaunchedEffect(googleTvStatus) {
        when (val connection = googleTvStatus) {
            is ConnectionStatus.NeedsPairing -> {
                showGooglePin = true
                status = "Enter the six-character code shown on your Google TV."
            }
            is ConnectionStatus.Connected -> {
                showGooglePin = false
                selected = selected?.copy(verified = true)
                status = "Connected · " + connection.deviceName
                page = Page.Remote
            }
            is ConnectionStatus.Connecting -> status = connection.message
            is ConnectionStatus.Error -> { showGooglePin = false; status = connection.message }
            else -> Unit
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
                    modifier = Modifier.height(72.dp)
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
                            label = { Text(when (item) { Page.ScreenShare -> "Screen share"; else -> item.name }) }
                        )
                    }
                }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 22.dp)) {
                Box(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 22.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("SPECTRA", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.6.sp)
                        Text("CONTROL BEYOND LIMITS", fontSize = 9.sp, letterSpacing = 2.0.sp, color = MaterialTheme.colorScheme.secondary)
                    }
                    Box(
                        Modifier.align(Alignment.CenterEnd).size(38.dp)
                            .background(MaterialTheme.colorScheme.surface, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Wifi, contentDescription = "Local network", tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Crossfade(targetState = page, label = "spectra-page-transition") { activePage ->
                when (activePage) {
                    Page.Remote -> RemotePage(selected, status, busy, client, fireClient, vendorClient, googleTvClient, scope) { status = it }
                    Page.Devices -> DevicesPage(devices, selected, manualIp, manualBrand, busy,
                        onIp = { manualIp = it },
                        onBrand = { manualBrand = it },
                        onScan = {
                            if (Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED
                            ) {
                                nearbyPermissionLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES)
                            } else {
                                busy = true; status = "Searching your local network…"
                                scope.launch {
                                    runCatching { discovery.scan() }
                                        .onSuccess {
                                            devices = (devices + it).distinctBy { found -> "${found.brand}:${found.host}" }
                                            status = if (it.isEmpty()) "No new devices found. Previously paired TVs remain saved." else "${it.size} network device(s) found. Select a supported TV to continue."
                                        }
                                        .onFailure { status = it.message ?: "Discovery failed." }
                                    busy = false
                                }
                            }
                        },
                        onManual = {
                            val host = manualIp.trim()
                            val brand = manualBrand
                            if (host.isNotEmpty()) {
                                busy = true
                                scope.launch {
                                    when (brand) {
                                        "Roku" -> client.verify(TvDevice("Roku at $host", host)).onSuccess { verified ->
                                            devices = (devices.filterNot { it.host == host } + verified)
                                            selected = verified
                                            preferences.edit().putString("last_roku_ip", host).apply()
                                            status = "Connected to ${verified.name}."
                                            page = Page.Remote
                                        }.onFailure { status = it.message ?: "Could not verify this Roku." }
                                        "Fire TV" -> fireClient.connect(host).onSuccess {
                                            val device = TvDevice("Fire TV at $host", host, 5555, brand, verified = true)
                                            devices = (devices.filterNot { it.host == host } + device)
                                            selected = device
                                            status = "Fire TV connected. Approve SPECTRA's ADB key on the TV if prompted."
                                            page = Page.Remote
                                        }.onFailure { status = it.message ?: "Fire TV pairing failed. Enable ADB Debugging and approve SPECTRA on the TV." }
                                        "Google TV" -> {
                                            val device = TvDevice("Google TV at $host", host, 6466, brand, isTv = true)
                                            devices = (devices.filterNot { it.host == host } + device)
                                            selected = device
                                            status = "Connecting to Google TV. Pairing may request a code from the television."
                                            page = Page.Remote
                                            googleTvClient.connect(host)
                                        }
                                        "Samsung", "LG" -> {
                                            val candidate = TvDevice("$brand at $host", host,
                                                if (brand == "Samsung") 8001 else 3000, brand, verified = false, isTv = true)
                                            // Keep manually entered TVs in the local device list even if the
                                            // owner has not approved the first pairing request yet.
                                            devices = (devices.filterNot { it.host == host && it.brand == brand } + candidate)
                                            vendorClient.connect(candidate).onSuccess {
                                                val paired = candidate.copy(verified = true)
                                                devices = devices.filterNot { it.host == host && it.brand == brand } + paired
                                                selected = paired
                                                status = "Paired · ${paired.name}"
                                                page = Page.Remote
                                            }.onFailure {
                                                selected = candidate
                                                status = it.message ?: "$brand pairing failed. The TV remains saved; tap Pair to retry."
                                                page = Page.Remote
                                            }
                                        }
                                    }
                                    busy = false
                                }
                            }
                        },
                        onConnect = { device ->
                            busy = true
                            status = when (device.brand) {
                                "Samsung" -> "Sending a secure pairing request to the Samsung TV. Watch the TV screen and approve SPECTRA."
                                "LG" -> "Sending a webOS pairing request to the LG TV. Watch the TV screen and approve SPECTRA."
                                "Google TV" -> "Starting Google TV's native pairing handshake…"
                                "Fire TV" -> "Opening the Fire TV ADB authorization handshake…"
                                "Roku" -> "Checking Roku's local control endpoint…"
                                "Google Cast" -> "Opening Android screen-sharing controls. A Cast receiver is not a TV remote-pairing endpoint."
                                else -> "Checking whether this device exposes a supported remote-control protocol…"
                            }
                            scope.launch {
                                if (device.brand == "Fire TV") {
                                    fireClient.connect(device.host).onSuccess {
                                        selected = device.copy(verified = true)
                                        status = "Fire TV connected. Approve SPECTRA's ADB key on the TV if prompted."
                                        page = Page.Remote
                                    }.onFailure { status = it.message ?: "Fire TV pairing failed. Enable ADB Debugging and approve SPECTRA on the TV." }
                                } else if (device.brand == "Google Cast") {
                                    selected = null
                                    page = Page.ScreenShare
                                    status = "Google Cast receiver detected. Use the Android system picker for compatible casting. This receiver does not expose the TV remote-pairing protocol."
                                } else if (device.brand == "Google TV") {
                                    selected = device
                                    page = Page.Remote
                                    googleTvClient.connect(device.host)
                                    status = "Connecting to Google TV. Pairing may request a code from the television."
                                } else if (device.brand == "Samsung" || device.brand == "LG") {
                                    // Open the remote immediately for a saved TV, even if it is asleep.
                                    // Pairing credentials remain saved and the adapter reconnects on the next keypress.
                                    selected = device
                                    page = Page.Remote
                                    vendorClient.connect(device).onSuccess {
                                        selected = device.copy(verified = true)
                                        status = if (device.verified) "Reconnected · ${device.name}"
                                            else "Pairing request sent to ${device.brand}. Approve SPECTRA on the television to continue…"
                                    }.onFailure {
                                        status = if (device.verified) "TV unavailable right now. Your pairing is still saved; SPECTRA will reconnect when it is reachable."
                                            else (it.message ?: "${device.brand} pairing failed.")
                                    }
                                } else if (device.brand != "Roku") {
                                    status = "${device.brand} detected. This TV protocol is not supported yet."
                                } else {
                                    client.verify(device).onSuccess { verified ->
                                        selected = verified
                                        preferences.edit().putString("last_roku_ip", verified.host).apply()
                                        status = "Connected · ${verified.model ?: verified.name}"
                                        page = Page.Remote
                                    }.onFailure { status = it.message ?: "Connection failed. Check that Roku external control is enabled." }
                                }
                                busy = false
                            }
                        }, status = status)
                    Page.ScreenShare -> ScreenSharePage()
                    Page.Settings -> SettingsPage(light) {
                        light = it
                        preferences.edit().putBoolean("light_theme", it).apply()
                    }
                }
                }
                if (showGooglePin) {
                    AlertDialog(
                        onDismissRequest = { showGooglePin = false; googleTvClient.disconnect() },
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
                        dismissButton = { TextButton(onClick = { showGooglePin = false; googleTvClient.disconnect() }) { Text("Cancel") } }
                    )
                }
            }
        }
    }
}

@Composable
private fun RemotePage(device: TvDevice?, status: String, busy: Boolean, client: RokuClient, fireClient: FireTvClient, vendorClient: VendorTvClient, googleTvClient: AndroidTvRemoteV2Client,
                       scope: kotlinx.coroutines.CoroutineScope, setStatus: (String) -> Unit) {
    var showNumberPad by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("TV REMOTE", fontSize = 10.sp, letterSpacing = 2.2.sp, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(5.dp))
        Text(device?.name ?: "No TV connected", color = MaterialTheme.colorScheme.secondary, fontSize = 13.sp)
        if (device?.verified == true) {
            Text("Connected · ready to control", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
        } else if (device != null) {
            Text("Pairing may be required", color = MaterialTheme.colorScheme.secondary, fontSize = 11.sp)
        }
        Spacer(Modifier.height(16.dp))

        if (device == null) {
            Text("Your remote is ready.", fontSize = 23.sp, fontWeight = FontWeight.Medium)
            Text("Find a television on your Wi-Fi network to begin pairing.", color = MaterialTheme.colorScheme.secondary)
        } else {
            val supportsVolume = device.isTv || device.brand in setOf("Fire TV", "Samsung", "LG", "Google TV")
            val supportsChannels = device.isTv || device.brand in setOf("Samsung", "LG", "Google TV")

            // Familiar top row: power, home and back are separated from navigation.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RemoteButton("Power", "PowerOff", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                    buttonWidth = 82.dp, buttonHeight = 50.dp, pill = true)
                Spacer(Modifier.weight(1f))
                RemoteButton("Home", "Home", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                    buttonWidth = 76.dp, buttonHeight = 50.dp, pill = true)
                RemoteButton("Back", "Back", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                    buttonWidth = 76.dp, buttonHeight = 50.dp, pill = true)
            }

            Spacer(Modifier.height(22.dp))

            // Main navigation is the largest, easiest-to-reach control.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (supportsVolume) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("VOLUME", fontSize = 9.sp, letterSpacing = 1.2.sp, color = MaterialTheme.colorScheme.secondary)
                        RemoteButton("＋", "VolumeUp", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                            buttonWidth = 58.dp, buttonHeight = 62.dp, pill = true)
                        RemoteButton("Mute", "VolumeMute", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                            buttonWidth = 58.dp, buttonHeight = 54.dp, pill = true)
                        RemoteButton("－", "VolumeDown", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                            buttonWidth = 58.dp, buttonHeight = 62.dp, pill = true)
                    }
                } else {
                    Spacer(Modifier.width(58.dp))
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(178.dp)
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceEvenly
                    ) {
                        RemoteButton("↑", "Up", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                            buttonWidth = 52.dp, buttonHeight = 48.dp)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RemoteButton("←", "Left", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                                buttonWidth = 48.dp, buttonHeight = 52.dp)
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(58.dp),
                                onClick = { send(client, fireClient, vendorClient, googleTvClient, device, "Select", scope, setStatus) }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("OK", color = Color(0xFF17130B), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                }
                            }
                            RemoteButton("→", "Right", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                                buttonWidth = 48.dp, buttonHeight = 52.dp)
                        }
                        RemoteButton("↓", "Down", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                            buttonWidth = 52.dp, buttonHeight = 48.dp)
                    }
                }

                if (supportsChannels) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("CHANNEL", fontSize = 9.sp, letterSpacing = 1.2.sp, color = MaterialTheme.colorScheme.secondary)
                        RemoteButton("CH ＋", "ChannelUp", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                            buttonWidth = 58.dp, buttonHeight = 62.dp, pill = true)
                        RemoteButton("CH －", "ChannelDown", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                            buttonWidth = 58.dp, buttonHeight = 62.dp, pill = true)
                    }
                } else {
                    Spacer(Modifier.width(58.dp))
                }
            }

            Spacer(Modifier.height(22.dp))

            // Transport controls use wide targets instead of tiny circular buttons.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                RemoteButton("Rewind", "Rev", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                    modifier = Modifier.weight(1f), buttonHeight = 54.dp, pill = true)
                RemoteButton("Play", "Play", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                    modifier = Modifier.weight(1f), buttonHeight = 54.dp, pill = true)
                RemoteButton("Forward", "Fwd", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                    modifier = Modifier.weight(1f), buttonHeight = 54.dp, pill = true)
            }

            if (device.isTv) {
                Spacer(Modifier.height(18.dp))
                Text("INPUT SOURCE", fontSize = 9.sp, letterSpacing = 1.5.sp, color = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteButton("TV", "InputTuner", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                        modifier = Modifier.weight(1f), buttonHeight = 48.dp, pill = true)
                    RemoteButton("HDMI 1", "InputHDMI1", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                        modifier = Modifier.weight(1f), buttonHeight = 48.dp, pill = true)
                    RemoteButton("HDMI 2", "InputHDMI2", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                        modifier = Modifier.weight(1f), buttonHeight = 48.dp, pill = true)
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
                                RemoteButton(digit.toString(), "Lit_$digit", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                                    modifier = Modifier.weight(1f), buttonHeight = 48.dp, pill = true)
                            }
                            if (digitRow.size == 1) Spacer(Modifier.weight(2f))
                        }
                    }
                    RemoteButton("Search", "Search", client, fireClient, vendorClient, googleTvClient, device, scope, setStatus,
                        modifier = Modifier.fillMaxWidth(), buttonHeight = 48.dp, pill = true)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(status, color = MaterialTheme.colorScheme.secondary, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun RemoteButton(
    label: String,
    key: String,
    client: RokuClient,
    fireClient: FireTvClient,
    vendorClient: VendorTvClient,
    googleTvClient: AndroidTvRemoteV2Client,
    device: TvDevice,
    scope: kotlinx.coroutines.CoroutineScope,
    setStatus: (String) -> Unit,
    modifier: Modifier = Modifier,
    buttonWidth: androidx.compose.ui.unit.Dp = 58.dp,
    buttonHeight: androidx.compose.ui.unit.Dp = 58.dp,
    pill: Boolean = false
) {
    val repeatWhileHeld = key in setOf(
        "Up", "Down", "Left", "Right",
        "VolumeUp", "VolumeDown",
        "ChannelUp", "ChannelDown",
        "Rev", "Fwd"
    )
    FilledTonalButton(
        onClick = { },
        modifier = modifier
            .padding(2.dp)
            .then(if (modifier == Modifier) Modifier.size(buttonWidth, buttonHeight) else Modifier.height(buttonHeight))
            .pointerInput(key, device.host, device.brand) {
                detectTapGestures(
                    onPress = {
                        send(client, fireClient, vendorClient, googleTvClient, device, key, scope, setStatus)
                        val repeatJob = if (repeatWhileHeld) scope.launch {
                            delay(400)
                            while (isActive) {
                                send(client, fireClient, vendorClient, googleTvClient, device, key, scope, setStatus)
                                delay(160)
                            }
                        } else null
                        try {
                            tryAwaitRelease()
                        } finally {
                            repeatJob?.cancel()
                        }
                    }
                )
            },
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
private fun send(client: RokuClient, fireClient: FireTvClient, vendorClient: VendorTvClient, googleTvClient: AndroidTvRemoteV2Client, device: TvDevice, key: String,
                 scope: kotlinx.coroutines.CoroutineScope, setStatus: (String) -> Unit) {
    scope.launch {
        when (device.brand) {
            "Fire TV" -> fireClient.keypress(key).onSuccess { setStatus("Sent $key") }
                .onFailure { setStatus(it.message ?: "Fire TV command failed.") }
            "Samsung", "LG" -> vendorClient.keypress(device.brand, key).onSuccess { setStatus("Sent $key") }
                .onFailure { setStatus(it.message ?: "${device.brand} command failed.") }
            "Google TV" -> {
                val mapped = googleRemoteKey(key)
                if (mapped == null) setStatus("This key is not supported by the Google TV remote protocol.")
                else { googleTvClient.sendKey(mapped); setStatus("Sent $key") }
            }
            else -> client.keypress(device, key).onSuccess { setStatus("Sent $key") }
                .onFailure { setStatus(it.message ?: "Command failed.") }
        }
    }
}

@Composable
private fun DevicesPage(devices: List<TvDevice>, selected: TvDevice?, manualIp: String, manualBrand: String, busy: Boolean,
                        onIp: (String) -> Unit, onBrand: (String) -> Unit, onScan: () -> Unit, onManual: () -> Unit,
                        onConnect: (TvDevice) -> Unit, status: String) {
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
                            Text("\${device.brand}  ·  \${device.host}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary, maxLines = 1)
                            Text(if (device.verified) "Paired · reconnect automatically"
                                else "Found · pairing required", style = MaterialTheme.typography.labelSmall,
                                color = if (device.verified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary)
                        }
                        TextButton(onClick = { onConnect(device) }, enabled = !busy) {
                            Text(if (device.verified) "Open" else "Pair")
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
                    "Mirror your phone display to a compatible TV. On your Galaxy, use Samsung Smart View from Quick Settings; other Android devices may use Cast or Wireless display.",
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
        ListItem(headlineContent = { Text("About SPECTRA") }, supportingContent = { Text("Control beyond limits.\nAlMaghribi Systems · Version 1.0.4") })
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
