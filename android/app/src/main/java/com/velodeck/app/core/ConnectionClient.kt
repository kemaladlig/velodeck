package com.velodeck.app.core

import android.content.Context
import android.media.MediaScannerConnection
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import org.json.JSONArray
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.net.URLEncoder
import javax.net.SocketFactory
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

sealed class ConnectionStatus {
    data object Disconnected : ConnectionStatus()
    data object Connecting : ConnectionStatus()
    data class Reconnecting(val attempt: Int, val pcName: String) : ConnectionStatus()
    data class Connected(val pcName: String, val host: String, val transport: String) : ConnectionStatus()
    data class Error(val message: String) : ConnectionStatus()
}

data class SavedHost(
    val id: String = "",
    val host: String,
    val port: Int,
    val pin: String,
    val pcName: String,
    val transport: String,
    val deviceKey: String = "",
    val lastConnectedAt: Long = 0L
) {
    companion object {
        fun buildId(host: String, port: Int, transport: String): String =
            "${transport.trim().lowercase()}://${host.trim().lowercase()}:$port"
    }
}

data class TouchpadConfig(
    val mouseSens: Float = 1.1f,
    val scrollSens: Float = 1.0f,
    val acceleration: Boolean = true,
    val naturalScroll: Boolean = false,
    val showRemoteCursor: Boolean = true,
    val cursorMonitor: Int = 1
)

data class RemoteCursorPosition(
    val nx: Float,
    val ny: Float,
    val monitor: Int = 1
)

data class ShutdownTimerState(
    val active: Boolean = false,
    val remainingSeconds: Int = 0,
    val receivedAtElapsedMs: Long = 0L
) {
    fun currentRemainingSeconds(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Int {
        if (!active || remainingSeconds <= 0) return 0
        val elapsedSec = ((nowElapsedMs - receivedAtElapsedMs).coerceAtLeast(0L) / 1000L).toInt()
        return (remainingSeconds - elapsedSec).coerceAtLeast(0)
    }
}

data class RemoteDesktopConfig(
    val defaultViewOnly: Boolean = false,
    val defaultAutoQuality: Boolean = true,
    val defaultWidth: Int = 1280,
    val defaultHeight: Int = 720,
    val defaultFps: Int = 60,
    val defaultQuality: Int = 70,
    val pcAudioEnabled: Boolean = true,
    val hudScale: Float = 1.0f,
    val hudOffsetX: Float = 0f,
    val hudOffsetY: Float = 0f,
    /** "phone" (120Hz local arrow, PC cursor off), "auto" (PC native + hidden fallback), or "pc" (PC native only). */
    val cursorMode: String = "phone"
)

class ConnectionClient(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("velodeck_prefs", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val noDelaySocketFactory = object : SocketFactory() {
        private val base = getDefault()
        private fun Socket.withNoDelay(): Socket = apply { runCatching { tcpNoDelay = true } }
        override fun createSocket(): Socket = base.createSocket().withNoDelay()
        override fun createSocket(host: String?, port: Int): Socket = base.createSocket(host, port).withNoDelay()
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            base.createSocket(host, port, localHost, localPort).withNoDelay()
        override fun createSocket(host: InetAddress?, port: Int): Socket = base.createSocket(host, port).withNoDelay()
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            base.createSocket(address, port, localAddress, localPort).withNoDelay()
    }

    private val httpClient = OkHttpClient.Builder()
        .socketFactory(noDelaySocketFactory)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    private val wifiLock: WifiManager.WifiLock? = runCatching {
        val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@runCatching null
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wm.createWifiLock(mode, "VeloDeck:LowLatency").apply {
            setReferenceCounted(false)
        }
    }.getOrNull()

    private val controlWs = AtomicReference<WebSocket?>(null)
    private val cameraWs = AtomicReference<WebSocket?>(null)
    private val screenWs = AtomicReference<WebSocket?>(null)
    private val screenAudioWs = AtomicReference<WebSocket?>(null)
    private val pcCameraWs = AtomicReference<WebSocket?>(null)
    private val pcAudioWs = AtomicReference<WebSocket?>(null)
    private val phoneMicWs = AtomicReference<WebSocket?>(null)
    private val udpExecutor = Executors.newSingleThreadExecutor()
    private val udpSocketRef = AtomicReference<DatagramSocket?>(null)

    // Latest-wins single-slot sender for controller packets (race/gamepad) plus
    // ordered cumulative mouse state (`0x05`) coalesced without dropping clicks.
    private val udpPendingLock = Object()
    private var udpPendingPacket: ByteArray? = null
    private var mouseDirty: Boolean = false
    private var mouseButtonChanged: Boolean = false
    private var mouseEpoch: Int = 1
    private var mouseSeq: Int = 0
    private var absSeq: Int = 0
    private var absMoveDirty: Boolean = false
    private var absMoveNx: Float = 0.5f
    private var absMoveNy: Float = 0.5f
    private var absMoveMonitor: Int = 1
    private val pendingAbsEvents = java.util.ArrayDeque<ByteArray>()
    private var mouseCumDx10: Int = 0
    private var mouseCumDy10: Int = 0
    private var mouseCumSx10: Int = 0
    private var mouseCumSy10: Int = 0
    private var mouseFracDx: Float = 0f
    private var mouseFracDy: Float = 0f
    private var mouseFracSx: Float = 0f
    private var mouseFracSy: Float = 0f
    private var mouseHeldMask: Int = 0
    private var mouseLeftTaps: Int = 0
    private var mouseRightTaps: Int = 0
    private var mouseMiddleTaps: Int = 0
    private val udpSenderThread = Thread({ udpSenderLoop() }, "VeloDeckUdpSender").apply { isDaemon = true }
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var screenReconnectJob: Job? = null

    @Volatile
    private var udpAddress: InetAddress? = null

    @Volatile
    private var udpPort: Int = 0

    @Volatile
    private var udpKeyBytes: ByteArray? = null

    @Volatile
    private var udpVerified: Boolean = false

    @Volatile
    private var serverSupportsMouseState: Boolean = false

    @Volatile
    private var activeCursorMonitor: Int = 1

    @Volatile
    private var lowLatencyWifiDesired: Boolean = false

    @Volatile
    private var onUdpCursorListener: ((CursorPacket) -> Unit)? = null

    @Volatile
    private var screenStreamDesired: Boolean = false

    @Volatile
    private var screenCfgWidth: Int = 1280

    @Volatile
    private var screenCfgHeight: Int = 720

    @Volatile
    private var screenCfgFps: Int = 60

    @Volatile
    private var screenCfgQuality: Int = 68

    @Volatile
    private var screenCfgMonitor: Int = 1

    @Volatile
    private var screenCfgDrawCursor: Boolean = true

    @Volatile
    private var screenOnFrame: ((ByteArray) -> Unit)? = null

    private val _status = MutableStateFlow<ConnectionStatus>(ConnectionStatus.Disconnected)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    private val _pingMs = MutableStateFlow(0)
    val pingMs: StateFlow<Int> = _pingMs.asStateFlow()

    private val _monitors = MutableStateFlow<List<MonitorInfo>>(emptyList())
    val monitors: StateFlow<List<MonitorInfo>> = _monitors.asStateFlow()

    private val _remoteRaceProfile = MutableSharedFlow<RaceProfile>(extraBufferCapacity = 4)
    val remoteRaceProfile: SharedFlow<RaceProfile> = _remoteRaceProfile.asSharedFlow()

    private val _phoneFsPermissionRequested = MutableStateFlow(false)
    val phoneFsPermissionRequested: StateFlow<Boolean> = _phoneFsPermissionRequested.asStateFlow()

    private val _savedHosts = MutableStateFlow<List<SavedHost>>(emptyList())
    val savedHostsFlow: StateFlow<List<SavedHost>> = _savedHosts.asStateFlow()

    private val _autoConnectHostId = MutableStateFlow(prefs.getString("auto_connect_host_id", "") ?: "")
    val autoConnectHostId: StateFlow<String> = _autoConnectHostId.asStateFlow()

    private val _autoLaunchMode = MutableStateFlow(loadAutoLaunchMode())
    val autoLaunchMode: StateFlow<DeckMode> = _autoLaunchMode.asStateFlow()

    private val _customRacePresets = MutableStateFlow<List<RacePreset>>(emptyList())
    val customRacePresets: StateFlow<List<RacePreset>> = _customRacePresets.asStateFlow()

    private val _telemetry = MutableStateFlow<ForzaTelemetry?>(null)
    val telemetry: StateFlow<ForzaTelemetry?> = _telemetry.asStateFlow()

    private val _systemStats = MutableStateFlow<SystemStats?>(null)
    val systemStats: StateFlow<SystemStats?> = _systemStats.asStateFlow()

    private val _audioMixer = MutableStateFlow<AudioMixerState?>(null)
    val audioMixer: StateFlow<AudioMixerState?> = _audioMixer.asStateFlow()

    private val _remoteClipboard = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val remoteClipboard: SharedFlow<String> = _remoteClipboard.asSharedFlow()

    private val _actionFeedback = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val actionFeedback: SharedFlow<String> = _actionFeedback.asSharedFlow()

    private val _remoteCursor = MutableStateFlow<RemoteCursorPosition?>(null)
    val remoteCursor: StateFlow<RemoteCursorPosition?> = _remoteCursor.asStateFlow()

    private val _virtualPadConnected = MutableStateFlow(true)
    val virtualPadConnected: StateFlow<Boolean> = _virtualPadConnected.asStateFlow()

    private val _lastMode = MutableStateFlow(loadLastMode())
    val lastMode: StateFlow<DeckMode?> = _lastMode.asStateFlow()

    private val _telemetryHudEnabled = MutableStateFlow(prefs.getBoolean("race_telemetry_hud", false))
    val telemetryHudEnabled: StateFlow<Boolean> = _telemetryHudEnabled.asStateFlow()

    private val _telemetryHapticsEnabled = MutableStateFlow(prefs.getBoolean("race_telemetry_haptics", false))
    val telemetryHapticsEnabled: StateFlow<Boolean> = _telemetryHapticsEnabled.asStateFlow()

    private val _volumeShifterEnabled = MutableStateFlow(prefs.getBoolean("race_volume_shifter", false))
    val volumeShifterEnabled: StateFlow<Boolean> = _volumeShifterEnabled.asStateFlow()

    private val _sessionId = MutableStateFlow(0)
    val sessionId: StateFlow<Int> = _sessionId.asStateFlow()

    private val _controlTransportPath = MutableStateFlow(ControlTransportPath.WS_TCP)
    val controlTransportPath: StateFlow<ControlTransportPath> = _controlTransportPath.asStateFlow()

    private val _uipiBlocked = MutableStateFlow(false)
    val uipiBlocked: StateFlow<Boolean> = _uipiBlocked.asStateFlow()

    private val _secureDesktopActive = MutableStateFlow(false)
    val secureDesktopActive: StateFlow<Boolean> = _secureDesktopActive.asStateFlow()

    private val _secureDesktopLive = MutableStateFlow(false)
    val secureDesktopLive: StateFlow<Boolean> = _secureDesktopLive.asStateFlow()

    private val _shutdownTimer = MutableStateFlow(ShutdownTimerState())
    val shutdownTimer: StateFlow<ShutdownTimerState> = _shutdownTimer.asStateFlow()

    private val _screenStreamState = MutableStateFlow(ScreenStreamState.IDLE)
    val screenStreamState: StateFlow<ScreenStreamState> = _screenStreamState.asStateFlow()

    init {
        _savedHosts.value = loadSavedHostsInternal()
        _customRacePresets.value = loadCustomRacePresetsInternal()
        udpSenderThread.start()
    }

    fun setTelemetryHudEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("race_telemetry_hud", enabled).apply()
        _telemetryHudEnabled.value = enabled
        if (!enabled) _telemetry.value = null
        sendTelemetryConfig(enabled, 5300)
    }

    fun setTelemetryHapticsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("race_telemetry_haptics", enabled).apply()
        _telemetryHapticsEnabled.value = enabled
    }

    fun setVolumeShifterEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("race_volume_shifter", enabled).apply()
        _volumeShifterEnabled.value = enabled
    }

    fun clearPhoneFsPermissionRequest() {
        _phoneFsPermissionRequested.value = false
    }

    @Volatile
    private var sessionToken: String = ""

    @Volatile
    private var currentHost: String = ""

    @Volatile
    private var currentPort: Int = 8765

    @Volatile
    private var currentPin: String = ""

    @Volatile
    private var currentDeviceKey: String = ""

    @Volatile
    private var currentPcName: String = ""

    @Volatile
    private var currentTransport: String = "wifi"

    @Volatile
    private var userInitiatedDisconnect: Boolean = false

    @Volatile
    private var wasConnectedInSession: Boolean = false

    @Volatile
    private var autoConnectConsumed: Boolean = false

    @Volatile
    private var pendingAutoLaunchMode: DeckMode? = null

    fun savedWifiHost(): String = prefs.getString("last_host", "") ?: ""
    fun savedPort(): Int = prefs.getInt("last_port", 8765)

    fun savedHosts(): List<SavedHost> = _savedHosts.value

    fun savedLastHost(): SavedHost? = _savedHosts.value.firstOrNull()

    private fun loadAutoLaunchMode(): DeckMode {
        val raw = prefs.getString("auto_launch_mode", DeckMode.HOME.wireName)
        return DeckMode.entries.firstOrNull {
            it.wireName == raw && it in setOf(DeckMode.HOME, DeckMode.RACE, DeckMode.GAMEPAD, DeckMode.TOUCHPAD)
        } ?: DeckMode.HOME
    }

    private fun loadLastMode(): DeckMode? {
        val raw = prefs.getString("last_used_mode", "") ?: ""
        if (raw.isBlank()) return null
        return DeckMode.entries.firstOrNull { it.wireName == raw && it != DeckMode.HOME }
    }

    fun setAutoLaunchMode(mode: DeckMode) {
        val allowed = if (mode in setOf(DeckMode.HOME, DeckMode.RACE, DeckMode.GAMEPAD, DeckMode.TOUCHPAD)) {
            mode
        } else {
            DeckMode.HOME
        }
        prefs.edit().putString("auto_launch_mode", allowed.wireName).apply()
        _autoLaunchMode.value = allowed
    }

    fun setAutoConnect(hostId: String, enabled: Boolean) {
        val next = if (enabled) hostId.trim() else ""
        prefs.edit().putString("auto_connect_host_id", next).apply()
        _autoConnectHostId.value = next
    }

    fun shouldAttemptAutoConnect(): SavedHost? {
        if (autoConnectConsumed || userInitiatedDisconnect) return null
        if (_status.value !is ConnectionStatus.Disconnected) return null
        val targetId = _autoConnectHostId.value
        if (targetId.isBlank()) return null
        val match = _savedHosts.value.firstOrNull { it.id == targetId } ?: return null
        if (match.host.isBlank() || (match.pin.isBlank() && match.deviceKey.isBlank())) return null
        return match
    }

    fun markAutoConnectAttempted() {
        autoConnectConsumed = true
        val mode = _autoLaunchMode.value
        pendingAutoLaunchMode = if (mode != DeckMode.HOME) mode else null
    }

    fun consumePendingAutoLaunchMode(): DeckMode? {
        val m = pendingAutoLaunchMode
        pendingAutoLaunchMode = null
        return m
    }

    fun removeSavedHost(id: String) {
        val next = _savedHosts.value.filterNot { it.id == id }
        persistSavedHosts(next)
        if (_autoConnectHostId.value == id) {
            setAutoConnect("", false)
        }
    }

    private fun loadSavedHostsInternal(): List<SavedHost> {
        val raw = prefs.getString("saved_hosts_json", null)
        if (!raw.isNullOrBlank()) {
            val parsed = runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val h = o.optString("host", "").trim()
                        val p = o.optInt("port", 8765)
                        val tr = o.optString("transport", "wifi").ifBlank { "wifi" }
                        val pinVal = o.optString("pin", "")
                        val keyVal = o.optString("device_key", "")
                        if (h.isBlank() || (pinVal.isBlank() && keyVal.isBlank())) continue
                        val id = o.optString("id", "").ifBlank { SavedHost.buildId(h, p, tr) }
                        add(
                            SavedHost(
                                id = id,
                                host = h,
                                port = p,
                                pin = pinVal,
                                pcName = o.optString("pc_name", h).ifBlank { h },
                                transport = tr,
                                deviceKey = keyVal,
                                lastConnectedAt = o.optLong("last_connected_at", 0L)
                            )
                        )
                    }
                }.sortedByDescending { it.lastConnectedAt }.take(8)
            }.getOrNull()
            if (parsed != null) return parsed
        }

        // One-time migration from legacy single last_conn_* keys
        val h = prefs.getString("last_conn_host", "") ?: ""
        val p = prefs.getString("last_conn_pin", "") ?: ""
        val key = prefs.getString("last_conn_device_key", "") ?: ""
        if (h.isBlank() || (p.isBlank() && key.isBlank())) return emptyList()
        val portVal = prefs.getInt("last_conn_port", 8765)
        val tr = prefs.getString("last_conn_transport", "wifi") ?: "wifi"
        val migrated = listOf(
            SavedHost(
                id = SavedHost.buildId(h, portVal, tr),
                host = h,
                port = portVal,
                pin = p,
                pcName = prefs.getString("last_conn_name", h) ?: h,
                transport = tr,
                deviceKey = key,
                lastConnectedAt = System.currentTimeMillis()
            )
        )
        persistSavedHosts(migrated)
        return migrated
    }

    private fun persistSavedHosts(hosts: List<SavedHost>) {
        val trimmed = hosts.sortedByDescending { it.lastConnectedAt }.take(8)
        val arr = JSONArray()
        for (item in trimmed) {
            arr.put(
                JSONObject()
                    .put("id", item.id.ifBlank { SavedHost.buildId(item.host, item.port, item.transport) })
                    .put("host", item.host)
                    .put("port", item.port)
                    .put("pin", item.pin)
                    .put("pc_name", item.pcName)
                    .put("transport", item.transport)
                    .put("device_key", item.deviceKey)
                    .put("last_connected_at", item.lastConnectedAt)
            )
        }
        prefs.edit().putString("saved_hosts_json", arr.toString()).apply()
        _savedHosts.value = trimmed
    }

    private fun upsertSavedHost(hostEntry: SavedHost) {
        val list = _savedHosts.value.filterNot { it.id == hostEntry.id }.toMutableList()
        list.add(0, hostEntry)
        persistSavedHosts(list)
    }

    fun loadCustomControllerLayoutsJson(): String? =
        prefs.getString("custom_pad_layouts_json", null)

    fun saveCustomControllerLayoutsJson(rawJson: String) {
        prefs.edit().putString("custom_pad_layouts_json", rawJson).apply()
    }

    fun loadActiveCustomLayoutId(): String =
        prefs.getString("custom_pad_active_id", CustomControllerPresets.forzaSliderWheel.id)
            ?: CustomControllerPresets.forzaSliderWheel.id

    fun saveActiveCustomLayoutId(id: String) {
        prefs.edit().putString("custom_pad_active_id", id).apply()
    }

    fun loadGamepadMotionConfig(): GamepadMotionConfig {
        val cfg = SteeringConfig(
            sensitivity = prefs.getFloat("gp_motion_sens", 1.0f).coerceIn(0.5f, 2.0f),
            maxAngleDeg = prefs.getFloat("gp_motion_max_angle", 50f).coerceIn(25f, 90f),
            deadzone = prefs.getFloat("gp_motion_deadzone", 0.04f).coerceIn(0f, 0.20f),
            linearity = prefs.getFloat("gp_motion_linearity", 1.25f).coerceIn(0.7f, 2.5f),
            smoothing = prefs.getFloat("gp_motion_smoothing", 0.22f).coerceIn(0f, 0.65f),
            invert = prefs.getBoolean("gp_motion_invert", false),
            sensorSource = SteeringSensorSource.fromWire(prefs.getString("gp_motion_sensor", SteeringSensorSource.AUTO.wireName))
        )
        return GamepadMotionConfig(
            enabled = prefs.getBoolean("gp_motion_enabled", false),
            target = GamepadMotionTarget.fromWire(prefs.getString("gp_motion_target", GamepadMotionTarget.LEFT_STICK_X.wireName)),
            steering = cfg
        )
    }

    fun saveGamepadMotionConfig(motion: GamepadMotionConfig) {
        val s = motion.steering
        prefs.edit()
            .putBoolean("gp_motion_enabled", motion.enabled)
            .putString("gp_motion_target", motion.target.wireName)
            .putString("gp_motion_sensor", s.sensorSource.wireName)
            .putFloat("gp_motion_sens", s.sensitivity.coerceIn(0.5f, 2.0f))
            .putFloat("gp_motion_max_angle", s.maxAngleDeg.coerceIn(25f, 90f))
            .putFloat("gp_motion_deadzone", s.deadzone.coerceIn(0f, 0.20f))
            .putFloat("gp_motion_linearity", s.linearity.coerceIn(0.7f, 2.5f))
            .putFloat("gp_motion_smoothing", s.smoothing.coerceIn(0f, 0.65f))
            .putBoolean("gp_motion_invert", s.invert)
            .apply()
    }

    fun loadTouchpadConfig(): TouchpadConfig = TouchpadConfig(
        mouseSens = prefs.getFloat("tp_mouse_sens", 1.1f).coerceIn(0.4f, 3.0f),
        scrollSens = prefs.getFloat("tp_scroll_sens", 1.0f).coerceIn(0.3f, 3.0f),
        acceleration = prefs.getBoolean("tp_accel", true),
        naturalScroll = prefs.getBoolean("tp_natural_scroll", false),
        showRemoteCursor = prefs.getBoolean("tp_show_remote_cursor", true),
        cursorMonitor = prefs.getInt("tp_cursor_monitor", 1).coerceAtLeast(1)
    )

    fun saveTouchpadConfig(cfg: TouchpadConfig) {
        prefs.edit()
            .putFloat("tp_mouse_sens", cfg.mouseSens)
            .putFloat("tp_scroll_sens", cfg.scrollSens)
            .putBoolean("tp_accel", cfg.acceleration)
            .putBoolean("tp_natural_scroll", cfg.naturalScroll)
            .putBoolean("tp_show_remote_cursor", cfg.showRemoteCursor)
            .putInt("tp_cursor_monitor", cfg.cursorMonitor)
            .apply()
        sendInputSettings(cfg)
    }

    fun useMiniRemoteKeyboard(): Boolean =
        prefs.getBoolean("remote_mini_keyboard", true)

    fun setMiniRemoteKeyboard(enabled: Boolean) {
        prefs.edit().putBoolean("remote_mini_keyboard", enabled).apply()
    }

    fun loadRemoteDesktopConfig(): RemoteDesktopConfig = RemoteDesktopConfig(
        defaultViewOnly = prefs.getBoolean("rd_default_view_only", false),
        defaultAutoQuality = prefs.getBoolean("rd_default_auto_quality", true),
        defaultWidth = prefs.getInt("rd_default_width", 1280).coerceIn(480, 1920),
        defaultHeight = prefs.getInt("rd_default_height", 720).coerceIn(270, 1080),
        defaultFps = prefs.getInt("rd_default_fps", 60).coerceIn(5, 60),
        defaultQuality = prefs.getInt("rd_default_quality", 70).coerceIn(40, 92),
        pcAudioEnabled = prefs.getBoolean("rd_pc_audio_enabled", true),
        hudScale = prefs.getFloat("rd_hud_scale", 1.0f).coerceIn(0.65f, 1.45f),
        hudOffsetX = prefs.getFloat("rd_hud_offset_x", 0f),
        hudOffsetY = prefs.getFloat("rd_hud_offset_y", 0f),
        cursorMode = prefs.getString("rd_cursor_mode", "phone").let {
            if (it == "phone" || it == "auto" || it == "pc") it else "phone"
        }
    )

    fun saveRemoteDesktopConfig(cfg: RemoteDesktopConfig) {
        val safeCursorMode = if (cfg.cursorMode == "phone" || cfg.cursorMode == "auto" || cfg.cursorMode == "pc") cfg.cursorMode else "phone"
        prefs.edit()
            .putBoolean("rd_default_view_only", cfg.defaultViewOnly)
            .putBoolean("rd_default_auto_quality", cfg.defaultAutoQuality)
            .putInt("rd_default_width", cfg.defaultWidth.coerceIn(480, 1920))
            .putInt("rd_default_height", cfg.defaultHeight.coerceIn(270, 1080))
            .putInt("rd_default_fps", cfg.defaultFps.coerceIn(5, 60))
            .putInt("rd_default_quality", cfg.defaultQuality.coerceIn(40, 92))
            .putBoolean("rd_pc_audio_enabled", cfg.pcAudioEnabled)
            .putFloat("rd_hud_scale", cfg.hudScale.coerceIn(0.65f, 1.45f))
            .putFloat("rd_hud_offset_x", if (cfg.hudOffsetX.isFinite()) cfg.hudOffsetX else 0f)
            .putFloat("rd_hud_offset_y", if (cfg.hudOffsetY.isFinite()) cfg.hudOffsetY else 0f)
            .putString("rd_cursor_mode", safeCursorMode)
            .apply()
    }

    private fun parseCurveJson(arr: JSONArray?, fallback: List<Float> = DEFAULT_CUSTOM_CURVE): List<Float> {
        if (arr == null || arr.length() != 4) return fallback
        val list = List(4) { i -> arr.optDouble(i, fallback[i].toDouble()).toFloat() }
        return SteeringMath.sanitizeCustomCurve(list)
    }

    private fun parseCurvePrefsString(raw: String?): List<Float> {
        if (raw.isNullOrBlank()) return DEFAULT_CUSTOM_CURVE
        val parts = raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
        return SteeringMath.sanitizeCustomCurve(parts)
    }

    private fun parsePedalStepsJson(arr: JSONArray?): List<Int> {
        if (arr == null || arr.length() == 0) return DEFAULT_PEDAL_STEPS
        val list = List(arr.length()) { i -> arr.optInt(i, -1) }
        return SteeringMath.sanitizePedalSteps(list)
    }

    private fun parsePedalStepsPrefsString(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return DEFAULT_PEDAL_STEPS
        val parts = raw.split(",").mapNotNull { it.trim().toIntOrNull() }
        return SteeringMath.sanitizePedalSteps(parts)
    }

    fun loadRaceProfile(): RaceProfile {
        val legacyDigital = prefs.getBoolean("race_digital_pedals", false)
        val defaultPedal = if (legacyDigital) PedalMode.DIGITAL.wireName else PedalMode.ANALOG_UP.wireName
        val cfg = SteeringConfig(
            sensitivity = prefs.getFloat("race_sensitivity", 1.0f).coerceIn(0.5f, 2.0f),
            maxAngleDeg = prefs.getFloat("race_max_angle", 55f).coerceIn(25f, 90f),
            deadzone = prefs.getFloat("race_deadzone", 0.03f).coerceIn(0f, 0.20f),
            linearity = prefs.getFloat("race_linearity", 1.35f).coerceIn(0.7f, 2.5f),
            smoothing = prefs.getFloat("race_smoothing", 0.25f).coerceIn(0f, 0.65f),
            invert = prefs.getBoolean("race_invert", false),
            customCurveEnabled = prefs.getBoolean("race_custom_curve_enabled", false),
            customCurve = parseCurvePrefsString(prefs.getString("race_custom_curve", null)),
            sensorSource = SteeringSensorSource.fromWire(prefs.getString("race_sensor_source", SteeringSensorSource.AUTO.wireName))
        )
        return RaceProfile(
            presetId = prefs.getString("race_preset", "forza_race") ?: "forza_race",
            steering = cfg,
            pedalMode = PedalMode.fromWire(prefs.getString("race_pedal_mode", defaultPedal)),
            pedalSteps = parsePedalStepsPrefsString(prefs.getString("race_pedal_steps", null)),
            layout = RaceLayout.fromWire(prefs.getString("race_layout", RaceLayout.FORZA.wireName)),
            buttonSlots = RaceButtonDefaults.decodeSlots(prefs.getString("race_button_slots_json", null))
        )
    }

    fun saveRaceProfile(profile: RaceProfile, syncToPc: Boolean = true) {
        val sanitizedCurve = SteeringMath.sanitizeCustomCurve(profile.steering.customCurve)
        val sanitizedSteps = SteeringMath.sanitizePedalSteps(profile.pedalSteps)
        val encodedSlots = RaceButtonDefaults.encodeSlots(profile.buttonSlots)
        prefs.edit()
            .putString("race_preset", profile.presetId)
            .putFloat("race_sensitivity", profile.steering.sensitivity.coerceIn(0.5f, 2.0f))
            .putFloat("race_max_angle", profile.steering.maxAngleDeg.coerceIn(25f, 90f))
            .putFloat("race_deadzone", profile.steering.deadzone.coerceIn(0f, 0.20f))
            .putFloat("race_linearity", profile.steering.linearity.coerceIn(0.7f, 2.5f))
            .putFloat("race_smoothing", profile.steering.smoothing.coerceIn(0f, 0.65f))
            .putBoolean("race_invert", profile.steering.invert)
            .putBoolean("race_custom_curve_enabled", profile.steering.customCurveEnabled)
            .putString("race_custom_curve", sanitizedCurve.joinToString(","))
            .putString("race_pedal_mode", profile.pedalMode.wireName)
            .putString("race_pedal_steps", sanitizedSteps.joinToString(","))
            .putString("race_layout", profile.layout.wireName)
            .putString("race_button_slots_json", encodedSlots)
            .putString("race_sensor_source", profile.steering.sensorSource.wireName)
            .apply()
        if (syncToPc) {
            sendRaceSettings(
                profile.copy(
                    steering = profile.steering.copy(customCurve = sanitizedCurve),
                    pedalSteps = sanitizedSteps
                )
            )
        }
    }

    fun loadCustomRacePresets(): List<RacePreset> = _customRacePresets.value

    private fun presetToJson(preset: RacePreset): JSONObject {
        val s = preset.profile.steering
        val curveArr = JSONArray()
        SteeringMath.sanitizeCustomCurve(s.customCurve).forEach { curveArr.put(it.toDouble()) }
        val stepsArr = JSONArray()
        SteeringMath.sanitizePedalSteps(preset.profile.pedalSteps).forEach { stepsArr.put(it) }
        val obj = JSONObject()
            .put("id", preset.id)
            .put("name", preset.label)
            .put("sensitivity", s.sensitivity.toDouble())
            .put("max_angle", s.maxAngleDeg.toDouble())
            .put("deadzone", s.deadzone.toDouble())
            .put("linearity", s.linearity.toDouble())
            .put("smoothing", s.smoothing.toDouble())
            .put("invert", s.invert)
            .put("pedal_mode", preset.profile.pedalMode.wireName)
            .put("pedal_steps", stepsArr)
            .put("layout", preset.profile.layout.wireName)
            .put("custom_curve_enabled", s.customCurveEnabled)
            .put("custom_curve", curveArr)
        if (preset.profile.buttonSlots.isNotEmpty()) {
            obj.put("button_slots", RaceButtonDefaults.encodeSlots(preset.profile.buttonSlots))
        }
        if (s.sensorSource != SteeringSensorSource.AUTO) {
            obj.put("sensor_source", s.sensorSource.wireName)
        }
        return obj
    }

    private fun jsonToCustomPreset(obj: JSONObject): RacePreset? {
        val rawId = obj.optString("id", "").trim()
        val id = if (rawId.matches(Regex("^user_[A-Za-z0-9_-]{1,24}$"))) {
            rawId
        } else {
            "user_${UUID.randomUUID().toString().replace("-", "").take(8)}"
        }
        val name = obj.optString("name", "").trim().take(28).ifBlank { "Custom Profile" }
        val cfg = SteeringConfig(
            sensitivity = obj.optDouble("sensitivity", 1.0).toFloat().coerceIn(0.5f, 2.0f),
            maxAngleDeg = obj.optDouble("max_angle", 55.0).toFloat().coerceIn(25f, 90f),
            deadzone = obj.optDouble("deadzone", 0.03).toFloat().coerceIn(0f, 0.20f),
            linearity = obj.optDouble("linearity", 1.35).toFloat().coerceIn(0.7f, 2.5f),
            smoothing = obj.optDouble("smoothing", 0.25).toFloat().coerceIn(0f, 0.65f),
            invert = obj.optBoolean("invert", false),
            customCurveEnabled = obj.optBoolean("custom_curve_enabled", false),
            customCurve = parseCurveJson(obj.optJSONArray("custom_curve")),
            sensorSource = SteeringSensorSource.fromWire(obj.optString("sensor_source", SteeringSensorSource.AUTO.wireName))
        )
        val subtitle = if (cfg.customCurveEnabled) "Custom curve" else "Saved custom profile"
        val slotsRaw = obj.optString("button_slots", "")
        val slots = RaceButtonDefaults.decodeSlots(slotsRaw)
        return RacePreset(
            id = id,
            label = name,
            subtitle = subtitle,
            profile = RaceProfile(
                presetId = id,
                steering = cfg,
                pedalMode = PedalMode.fromWire(obj.optString("pedal_mode", PedalMode.ANALOG_UP.wireName)),
                pedalSteps = parsePedalStepsJson(obj.optJSONArray("pedal_steps")),
                layout = RaceLayout.fromWire(obj.optString("layout", RaceLayout.FORZA.wireName)),
                buttonSlots = slots
            ),
            isCustom = true
        )
    }

    private fun loadCustomRacePresetsInternal(): List<RacePreset> {
        val raw = prefs.getString("race_custom_presets_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                val seen = HashSet<String>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val parsed = jsonToCustomPreset(obj) ?: continue
                    if (seen.add(parsed.id)) add(parsed)
                }
            }.take(16)
        }.getOrDefault(emptyList())
    }

    private fun persistCustomRacePresets(presets: List<RacePreset>, syncMode: String? = null) {
        val trimmed = presets.take(16)
        val arr = JSONArray()
        trimmed.forEach { arr.put(presetToJson(it)) }
        prefs.edit().putString("race_custom_presets_json", arr.toString()).apply()
        _customRacePresets.value = trimmed
        if (syncMode != null) {
            sendCustomRacePresets(trimmed, syncMode)
        }
    }

    private fun sendCustomRacePresets(presets: List<RacePreset>, mode: String = "replace") {
        val arr = JSONArray()
        presets.forEach { arr.put(presetToJson(it)) }
        sendJson(
            JSONObject()
                .put("type", "custom_race_presets")
                .put("mode", mode)
                .put("presets", arr)
        )
    }

    fun saveCustomRacePreset(name: String, profile: RaceProfile, overwriteId: String? = null): RacePreset {
        val cleanName = name.trim().take(28).ifBlank { "Custom Profile ${_customRacePresets.value.size + 1}" }
        val targetId = if (!overwriteId.isNullOrBlank() && overwriteId.matches(Regex("^user_[A-Za-z0-9_-]{1,24}$"))) {
            overwriteId
        } else {
            "user_${UUID.randomUUID().toString().replace("-", "").take(8)}"
        }
        val cleanCurve = SteeringMath.sanitizeCustomCurve(profile.steering.customCurve)
        val cleanProfile = profile.copy(
            presetId = targetId,
            steering = profile.steering.copy(customCurve = cleanCurve)
        )
        val newPreset = RacePreset(
            id = targetId,
            label = cleanName,
            subtitle = if (cleanProfile.steering.customCurveEnabled) "Custom curve" else "Saved custom profile",
            profile = cleanProfile,
            isCustom = true
        )
        val list = _customRacePresets.value.toMutableList()
        val idx = list.indexOfFirst { it.id == targetId }
        if (idx >= 0) {
            list[idx] = newPreset
        } else {
            list.add(newPreset)
        }
        persistCustomRacePresets(list.takeLast(16), syncMode = "replace")
        return newPreset
    }

    fun renameCustomRacePreset(id: String, newName: String): Boolean {
        val clean = newName.trim().take(28)
        if (clean.isBlank()) return false
        val list = _customRacePresets.value.toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return false
        list[idx] = list[idx].copy(label = clean)
        persistCustomRacePresets(list, syncMode = "replace")
        return true
    }

    fun deleteCustomRacePreset(id: String): Boolean {
        val before = _customRacePresets.value
        val next = before.filterNot { it.id == id }
        if (next.size == before.size) return false
        persistCustomRacePresets(next, syncMode = "replace")
        return true
    }

    fun exportPresetJson(name: String, profile: RaceProfile): String {
        val cleanName = name.trim().take(28).ifBlank { "VeloDeck Profile" }
        val tmpPreset = RacePreset(
            id = profile.presetId.takeIf { it.startsWith("user_") } ?: "user_share",
            label = cleanName,
            subtitle = "",
            profile = profile,
            isCustom = true
        )
        return presetToJson(tmpPreset).apply { remove("id") }.toString(2)
    }

    fun importPresetJson(raw: String): RacePreset? {
        return runCatching {
            val obj = JSONObject(raw.trim())
            val parsed = jsonToCustomPreset(obj.apply { remove("id") }) ?: return null
            saveCustomRacePreset(parsed.label, parsed.profile, overwriteId = null)
        }.getOrNull()
    }

    fun connect(
        host: String,
        port: Int,
        pin: String,
        transport: String = "wifi",
        isReconnect: Boolean = false,
        deviceKey: String = ""
    ) {
        val cleanHost = host.trim()
        val cleanPin = pin.trim()
        val cleanKey = deviceKey.trim()
        if (cleanHost.isEmpty() || (cleanPin.isEmpty() && cleanKey.isEmpty())) {
            _status.value = ConnectionStatus.Error("IP address and PIN cannot be empty.")
            return
        }

        if (!isReconnect) {
            reconnectJob?.cancel()
            reconnectJob = null
            wasConnectedInSession = false
        }
        closeCurrentControlOnly()
        userInitiatedDisconnect = false
        currentHost = cleanHost
        currentPort = port
        currentPin = cleanPin
        currentDeviceKey = cleanKey
        currentTransport = transport
        if (transport == "wifi") {
            prefs.edit().putString("last_host", cleanHost).putInt("last_port", port).apply()
        }

        if (!isReconnect) {
            _status.value = ConnectionStatus.Connecting
        }
        val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val request = Request.Builder()
            .url("ws://$cleanHost:$port/ws/control")
            .build()

        val ws = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val auth = JSONObject()
                    .put("type", "auth")
                    .put("pin", cleanPin)
                    .put("device", deviceName)
                    .put("transport", transport)
                    .put("remember", true)
                if (cleanKey.isNotEmpty()) {
                    auth.put("device_key", cleanKey)
                }
                webSocket.send(auth.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = JSONObject(text)
                    when (obj.optString("type")) {
                        "auth_ok" -> {
                            sessionToken = obj.optString("token", "")
                            val pcName = obj.optString("pc_name", cleanHost)
                            currentPcName = pcName
                            wasConnectedInSession = true
                            reconnectJob?.cancel()
                            reconnectJob = null

                            val monsArr = obj.optJSONArray("monitors")
                            val parsedMons = buildList {
                                if (monsArr != null) {
                                    for (i in 0 until monsArr.length()) {
                                        val m = monsArr.optJSONObject(i) ?: continue
                                        add(MonitorInfo(m.optInt("index", i + 1), m.optInt("width", 1920), m.optInt("height", 1080)))
                                    }
                                }
                            }
                            _monitors.value = parsedMons
                            _virtualPadConnected.value = !obj.optBoolean("virtual_pad_suspended", false)

                            val issuedKey = obj.optString("device_key", "").ifBlank { cleanKey }
                            if (issuedKey.isNotBlank()) {
                                currentDeviceKey = issuedKey
                            }

                            val ed = prefs.edit()
                                .putString("last_conn_host", cleanHost)
                                .putInt("last_conn_port", port)
                                .putString("last_conn_pin", cleanPin)
                                .putString("last_conn_name", pcName)
                                .putString("last_conn_transport", transport)
                            if (issuedKey.isNotBlank()) {
                                ed.putString("last_conn_device_key", issuedKey)
                            }
                            ed.apply()

                            upsertSavedHost(
                                SavedHost(
                                    id = SavedHost.buildId(cleanHost, port, transport),
                                    host = cleanHost,
                                    port = port,
                                    pin = cleanPin,
                                    pcName = pcName,
                                    transport = transport,
                                    deviceKey = issuedKey,
                                    lastConnectedAt = System.currentTimeMillis()
                                )
                            )

                            val remotePresetsArr = obj.optJSONArray("custom_race_presets")
                            if (remotePresetsArr != null) {
                                val remoteList = buildList {
                                    for (i in 0 until remotePresetsArr.length()) {
                                        val pObj = remotePresetsArr.optJSONObject(i) ?: continue
                                        jsonToCustomPreset(pObj)?.let(::add)
                                    }
                                }
                                val localList = _customRacePresets.value
                                val mergedById = LinkedHashMap<String, RacePreset>()
                                localList.forEach { mergedById[it.id] = it }
                                remoteList.forEach { if (!mergedById.containsKey(it.id)) mergedById[it.id] = it }
                                val merged = mergedById.values.toList().takeLast(16)
                                persistCustomRacePresets(merged, syncMode = null)
                                val remoteIds = remoteList.map { it.id }.toSet()
                                if (merged.any { it.id !in remoteIds }) {
                                    sendCustomRacePresets(merged, mode = "merge")
                                }
                            } else if (_customRacePresets.value.isNotEmpty()) {
                                sendCustomRacePresets(_customRacePresets.value, mode = "merge")
                            }

                            val uPort = obj.optInt("udp_port", 0)
                            val uKeyHex = obj.optString("udp_key", "")
                            serverSupportsMouseState = obj.optBoolean("mouse_state", false)
                            resetMouseStreamState()
                            _uipiBlocked.value = false
                            _secureDesktopActive.value = false
                            _secureDesktopLive.value = false
                            obj.optJSONObject("shutdown")?.let { sd ->
                                _shutdownTimer.value = ShutdownTimerState(
                                    active = sd.optBoolean("active", false),
                                    remainingSeconds = sd.optInt("remaining_seconds", 0).coerceAtLeast(0),
                                    receivedAtElapsedMs = SystemClock.elapsedRealtime()
                                )
                            }
                            _sessionId.value = _sessionId.value + 1
                            if (transport == "wifi" && uPort in 1..65535 && uKeyHex.length == 8) {
                                setupUdpFastPath(cleanHost, uPort, uKeyHex)
                            } else {
                                udpVerified = false
                                _controlTransportPath.value = ControlTransportPath.WS_TCP
                            }
                            _status.value = ConnectionStatus.Connected(pcName, cleanHost, transport)
                            applyLowLatencyWifiState()
                            if (_telemetryHudEnabled.value) {
                                sendTelemetryConfig(true, 5300)
                            }
                            startPingLoop(webSocket)
                        }
                        "pong" -> {
                            val sentTs = obj.optLong("ts", 0L)
                            if (sentTs > 0L) {
                                val rtt = (System.currentTimeMillis() - sentTs).toInt().coerceIn(0, 9999)
                                _pingMs.value = rtt
                            }
                        }
                        "race_settings" -> {
                            val base = loadRaceProfile()
                            val parsed = RaceProfile(
                                presetId = obj.optString("preset", base.presetId).ifBlank { base.presetId },
                                steering = SteeringConfig(
                                    sensitivity = obj.optDouble("sensitivity", base.steering.sensitivity.toDouble()).toFloat().coerceIn(0.5f, 2.0f),
                                    maxAngleDeg = obj.optDouble("max_angle", base.steering.maxAngleDeg.toDouble()).toFloat().coerceIn(25f, 90f),
                                    deadzone = obj.optDouble("deadzone", base.steering.deadzone.toDouble()).toFloat().coerceIn(0f, 0.20f),
                                    linearity = obj.optDouble("linearity", base.steering.linearity.toDouble()).toFloat().coerceIn(0.7f, 2.5f),
                                    smoothing = obj.optDouble("smoothing", base.steering.smoothing.toDouble()).toFloat().coerceIn(0f, 0.65f),
                                    invert = obj.optBoolean("invert", base.steering.invert),
                                    customCurveEnabled = obj.optBoolean("custom_curve_enabled", base.steering.customCurveEnabled),
                                    customCurve = parseCurveJson(obj.optJSONArray("custom_curve"), base.steering.customCurve),
                                    sensorSource = base.steering.sensorSource
                                ),
                                pedalMode = PedalMode.fromWire(obj.optString("pedal_mode", base.pedalMode.wireName)),
                                pedalSteps = if (obj.has("pedal_steps")) parsePedalStepsJson(obj.optJSONArray("pedal_steps")) else base.pedalSteps,
                                layout = RaceLayout.fromWire(obj.optString("layout", base.layout.wireName)),
                                buttonSlots = base.buttonSlots
                            )
                            saveRaceProfile(parsed, syncToPc = false)
                            _remoteRaceProfile.tryEmit(parsed)
                        }
                        "custom_race_presets" -> {
                            val arr = obj.optJSONArray("presets")
                            if (arr != null) {
                                val list = buildList {
                                    for (i in 0 until arr.length()) {
                                        val pObj = arr.optJSONObject(i) ?: continue
                                        jsonToCustomPreset(pObj)?.let(::add)
                                    }
                                }
                                persistCustomRacePresets(list, syncMode = null)
                            }
                        }
                        "telemetry" -> {
                            _telemetry.value = ForzaTelemetry(
                                isRaceOn = obj.optBoolean("is_race_on", false),
                                rpm = obj.optInt("rpm", 0),
                                maxRpm = obj.optInt("max_rpm", 0),
                                rpmRatio = obj.optDouble("rpm_ratio", 0.0).toFloat().coerceIn(0f, 1f),
                                speedKmh = obj.optDouble("speed_kmh", 0.0).toFloat().coerceAtLeast(0f),
                                gear = obj.optString("gear", "N"),
                                tireSlip = obj.optDouble("tire_slip", 0.0).toFloat().coerceAtLeast(0f)
                            )
                        }
                        "sys_stats" -> {
                            val d = obj.optJSONObject("data")
                            if (d != null) {
                                val gObj = d.optJSONObject("gpu")
                                val gpu = if (gObj != null) {
                                    GpuStats(
                                        name = gObj.optString("name", "GPU"),
                                        utilPct = gObj.optDouble("util_pct", 0.0).toFloat(),
                                        tempC = gObj.optDouble("temp_c", 0.0).toFloat(),
                                        vramUsedMb = gObj.optDouble("vram_used_mb", 0.0).toFloat(),
                                        vramTotalMb = gObj.optDouble("vram_total_mb", 0.0).toFloat()
                                    )
                                } else null
                                val pArr = d.optJSONArray("top_processes")
                                val procs = buildList {
                                    if (pArr != null) {
                                        for (i in 0 until pArr.length()) {
                                            val po = pArr.optJSONObject(i) ?: continue
                                            add(ProcessRamInfo(po.optString("name"), po.optDouble("ram_mb", 0.0).toFloat()))
                                        }
                                    }
                                }
                                _systemStats.value = SystemStats(
                                    cpuPct = d.optDouble("cpu_pct", 0.0).toFloat(),
                                    cpuMhz = d.optInt("cpu_mhz", 0),
                                    cpuCores = d.optInt("cpu_cores", 0),
                                    ramPct = d.optDouble("ram_pct", 0.0).toFloat(),
                                    ramUsedGb = d.optDouble("ram_used_gb", 0.0).toFloat(),
                                    ramTotalGb = d.optDouble("ram_total_gb", 0.0).toFloat(),
                                    diskPct = d.optDouble("disk_pct", 0.0).toFloat(),
                                    diskUsedGb = d.optDouble("disk_used_gb", 0.0).toFloat(),
                                    diskTotalGb = d.optDouble("disk_total_gb", 0.0).toFloat(),
                                    downMbps = d.optDouble("down_mbps", 0.0).toFloat(),
                                    upMbps = d.optDouble("up_mbps", 0.0).toFloat(),
                                    uptimeSec = d.optLong("uptime_sec", 0L),
                                    gpu = gpu,
                                    topProcesses = procs
                                )
                            }
                        }
                        "clipboard_text" -> {
                            _remoteClipboard.tryEmit(obj.optString("text", ""))
                        }
                        "audio_mixer" -> {
                            val d = obj.optJSONObject("data")
                            if (d != null) {
                                val m = d.optJSONObject("master")
                                val sArr = d.optJSONArray("sessions")
                                val sessions = buildList {
                                    if (sArr != null) {
                                        for (i in 0 until sArr.length()) {
                                            val so = sArr.optJSONObject(i) ?: continue
                                            add(
                                                AudioSessionInfo(
                                                    id = so.optString("id"),
                                                    name = so.optString("name"),
                                                    exe = so.optString("exe"),
                                                    volume = so.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f),
                                                    muted = so.optBoolean("muted", false),
                                                    active = so.optBoolean("active", false),
                                                    isSystem = so.optBoolean("is_system", false)
                                                )
                                            )
                                        }
                                    }
                                }
                                _audioMixer.value = AudioMixerState(
                                    available = d.optBoolean("available", false),
                                    masterVolume = (m?.optDouble("volume", 1.0)?.toFloat() ?: 1f).coerceIn(0f, 1f),
                                    masterMuted = m?.optBoolean("muted", false) ?: false,
                                    sessions = sessions
                                )
                            }
                        }
                        "action_feedback" -> {
                            val msg = obj.optString("message", "")
                            if (msg.isNotBlank()) _actionFeedback.tryEmit(msg)
                        }
                        "shutdown_status" -> {
                            _shutdownTimer.value = ShutdownTimerState(
                                active = obj.optBoolean("active", false),
                                remainingSeconds = obj.optInt("remaining_seconds", 0).coerceAtLeast(0),
                                receivedAtElapsedMs = SystemClock.elapsedRealtime()
                            )
                        }
                        "input_notice" -> {
                            when (obj.optString("code")) {
                                "uipi_blocked" -> _uipiBlocked.value = obj.optBoolean("blocked", false)
                                "secure_desktop" -> {
                                    _secureDesktopActive.value = obj.optBoolean("active", false)
                                    _secureDesktopLive.value = obj.optBoolean("uac_live", false)
                                }
                            }
                        }
                        "cursor_pos" -> {
                            _remoteCursor.value = RemoteCursorPosition(
                                nx = obj.optDouble("nx", 0.5).toFloat().coerceIn(0f, 1f),
                                ny = obj.optDouble("ny", 0.5).toFloat().coerceIn(0f, 1f),
                                monitor = obj.optInt("monitor", 1)
                            )
                        }
                        "virtual_state" -> {
                            val gap = obj.optJSONObject("gamepad")
                            val suspended = gap?.optBoolean("suspended", false) ?: false
                            _virtualPadConnected.value = !suspended
                            val msg = obj.optString("message", "")
                            if (msg.isNotBlank()) _actionFeedback.tryEmit(msg)
                        }
                        "phone_fs_list" -> {
                            val reqId = obj.optString("req_id", "")
                            val path = obj.optString("path", "")
                            scope.launch(Dispatchers.IO) {
                                handlePhoneFsList(reqId, path)
                            }
                        }
                        "phone_fs_pull" -> {
                            val transferId = obj.optString("transfer_id", "")
                            val path = obj.optString("path", "")
                            scope.launch(Dispatchers.IO) {
                                handlePhoneFsPull(transferId, path)
                            }
                        }
                        "phone_fs_push" -> {
                            val transferId = obj.optString("transfer_id", "")
                            val dir = obj.optString("dir", "")
                            val name = obj.optString("name", "file.bin")
                            scope.launch(Dispatchers.IO) {
                                handlePhoneFsPush(transferId, dir, name)
                            }
                        }
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (controlWs.get() === webSocket) {
                    cleanupSockets()
                    if (code == 4429) {
                        wasConnectedInSession = false
                        _status.value = ConnectionStatus.Error("Too many wrong PIN attempts. Wait 1 minute.")
                    } else if (code == 4401 || code == 4403) {
                        wasConnectedInSession = false
                        if (cleanKey.isNotEmpty()) {
                            currentDeviceKey = ""
                            prefs.edit().remove("last_conn_device_key").apply()
                        }
                        _status.value = ConnectionStatus.Error(
                            if (cleanKey.isNotEmpty()) {
                                "Device pairing was removed or is invalid. Reconnect with QR/PIN."
                            } else {
                                "Wrong PIN or session expired."
                            }
                        )
                    } else if (!userInitiatedDisconnect && wasConnectedInSession && !isReconnect) {
                        scheduleAutoReconnect()
                    } else if (!isReconnect) {
                        _status.value = ConnectionStatus.Disconnected
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (controlWs.get() === webSocket) {
                    cleanupSockets()
                    if (!userInitiatedDisconnect && wasConnectedInSession && !isReconnect) {
                        scheduleAutoReconnect()
                    } else if (!isReconnect) {
                        val msg = if (transport == "usb") {
                            "USB bridge is not open. Press 'Connect USB (ADB)' on the PC."
                        } else {
                            "Could not connect to PC (${t.localizedMessage ?: "Network error"})."
                        }
                        _status.value = ConnectionStatus.Error(msg)
                    }
                }
            }
        })
        controlWs.set(ws)
    }

    private fun scheduleAutoReconnect() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            val delays = longArrayOf(1000L, 2000L, 3000L, 5000L, 5000L)
            for (idx in delays.indices) {
                if (userInitiatedDisconnect) return@launch
                _status.value = ConnectionStatus.Reconnecting(idx + 1, currentPcName.ifBlank { currentHost })
                delay(delays[idx])
                if (userInitiatedDisconnect) return@launch
                connect(
                    currentHost,
                    currentPort,
                    currentPin,
                    currentTransport,
                    isReconnect = true,
                    deviceKey = currentDeviceKey
                )
                delay(1800L)
                if (_status.value is ConnectionStatus.Connected) return@launch
            }
            wasConnectedInSession = false
            _status.value = ConnectionStatus.Error("Connection lost and could not reconnect.")
        }
    }

    private fun closeCurrentControlOnly() {
        val ws = controlWs.getAndSet(null)
        cleanupSockets()
        ws?.close(1000, "Replacing connection")
    }

    private fun startPingLoop(ws: WebSocket) {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive && controlWs.get() === ws) {
                val msg = JSONObject()
                    .put("type", "ping")
                    .put("ts", System.currentTimeMillis())
                    .put("rtt_ms", _pingMs.value)
                ws.send(msg.toString())
                delay(1500)
            }
        }
    }

    fun setMode(mode: DeckMode) {
        val msg = JSONObject()
            .put("type", "mode")
            .put("mode", mode.wireName)
        controlWs.get()?.send(msg.toString())
        if (mode != DeckMode.HOME) {
            prefs.edit().putString("last_used_mode", mode.wireName).apply()
            _lastMode.value = mode
        }
    }

    fun supportsMouseStatePacket(): Boolean = serverSupportsMouseState

    fun setUdpCursorListener(listener: ((CursorPacket) -> Unit)?) {
        onUdpCursorListener = listener
    }

    fun setLowLatencyWifi(enabled: Boolean) {
        lowLatencyWifiDesired = enabled
        applyLowLatencyWifiState()
    }

    private fun applyLowLatencyWifiState() {
        val lock = wifiLock ?: return
        val shouldAcquire = lowLatencyWifiDesired &&
            currentTransport == "wifi" &&
            _status.value is ConnectionStatus.Connected
        runCatching {
            if (shouldAcquire) {
                if (!lock.isHeld) lock.acquire()
            } else if (lock.isHeld) {
                lock.release()
            }
        }
    }

    private fun resetMouseStreamState() {
        synchronized(udpPendingLock) {
            mouseEpoch = ((mouseEpoch + 1) and 0xFF).let { if (it == 0) 1 else it }
            mouseSeq = 0
            absSeq = 0
            mouseCumDx10 = 0
            mouseCumDy10 = 0
            mouseCumSx10 = 0
            mouseCumSy10 = 0
            mouseFracDx = 0f
            mouseFracDy = 0f
            mouseFracSx = 0f
            mouseFracSy = 0f
            mouseHeldMask = 0
            mouseLeftTaps = 0
            mouseRightTaps = 0
            mouseMiddleTaps = 0
            mouseDirty = false
            mouseButtonChanged = false
            absMoveDirty = false
            pendingAbsEvents.clear()
        }
    }

    private fun setupUdpFastPath(host: String, port: Int, hexKey: String) {
        udpExecutor.execute {
            runCatching {
                udpVerified = false
                _controlTransportPath.value = ControlTransportPath.WS_TCP
                udpSocketRef.getAndSet(null)?.close()
                val key = ByteArray(4) { i ->
                    hexKey.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                }
                val addr = InetAddress.getByName(host)
                val sock = DatagramSocket()
                udpAddress = addr
                udpPort = port
                udpKeyBytes = key
                udpSocketRef.set(sock)

                // Verify UDP reachability with a short 3-probe handshake before enabling
                // the fast path; if blocked by firewall/router, stay safely on TCP.
                val nonce = (System.nanoTime() and 0x7FFFFFFFL).toInt()
                val probeBody = Protocol.packUdpPing(nonce)
                val probePkt = ByteArray(4 + probeBody.size)
                System.arraycopy(key, 0, probePkt, 0, 4)
                System.arraycopy(probeBody, 0, probePkt, 4, probeBody.size)
                val recvBuf = ByteArray(16)
                sock.soTimeout = 200
                var verified = false
                for (attempt in 0 until 3) {
                    if (udpSocketRef.get() !== sock) break
                    runCatching {
                        sock.send(DatagramPacket(probePkt, probePkt.size, addr, port))
                        val resp = DatagramPacket(recvBuf, recvBuf.size)
                        sock.receive(resp)
                        if (resp.length == 9 &&
                            recvBuf[0] == key[0] && recvBuf[1] == key[1] &&
                            recvBuf[2] == key[2] && recvBuf[3] == key[3] &&
                            recvBuf[4] == Protocol.PKT_UDP_PING &&
                            recvBuf[5] == probeBody[1] && recvBuf[6] == probeBody[2] &&
                            recvBuf[7] == probeBody[3] && recvBuf[8] == probeBody[4]
                        ) {
                            verified = true
                        }
                    }
                    if (verified) break
                    if (attempt < 2) Thread.sleep(120)
                }
                runCatching { sock.soTimeout = 0 }
                if (udpSocketRef.get() === sock && verified) {
                    udpVerified = true
                    _controlTransportPath.value = ControlTransportPath.UDP_FAST
                    startUdpCursorReader(sock, key)
                }
            }
        }
    }

    private fun startUdpCursorReader(sock: DatagramSocket, key: ByteArray) {
        Thread({
            val buf = ByteArray(32)
            val pkt = DatagramPacket(buf, buf.size)
            while (udpSocketRef.get() === sock && !sock.isClosed) {
                try {
                    sock.receive(pkt)
                    val cursor = Protocol.parseUdpCursorPacket(buf, pkt.length, key)
                    if (cursor != null) {
                        _remoteCursor.value = RemoteCursorPosition(
                            nx = cursor.x.coerceIn(0f, 1f),
                            ny = cursor.y.coerceIn(0f, 1f),
                            monitor = activeCursorMonitor
                        )
                        onUdpCursorListener?.invoke(cursor)
                    }
                } catch (_: Exception) {
                    if (udpSocketRef.get() !== sock || sock.isClosed) break
                }
            }
        }, "VeloDeckUdpRecv").apply { isDaemon = true }.start()
    }

    fun sendBinaryControl(bytes: ByteArray, length: Int = bytes.size) {
        val sock = udpSocketRef.get()
        val addr = udpAddress
        val key = udpKeyBytes
        val port = udpPort
        if (udpVerified && sock != null && addr != null && key != null && port > 0 && currentTransport == "wifi") {
            val packetBytes = ByteArray(4 + length)
            System.arraycopy(key, 0, packetBytes, 0, 4)
            System.arraycopy(bytes, 0, packetBytes, 4, length)
            synchronized(udpPendingLock) {
                val pending = udpPendingPacket
                val isMouseMove = packetBytes.size == 9 && packetBytes[4] == Protocol.PKT_MOUSE_MOVE
                if (pending != null && isMouseMove && pending.size == 9 && pending[4] == Protocol.PKT_MOUSE_MOVE) {
                    // Coalesce relative deltas so no mouse motion is lost.
                    val dx = readI16LE(pending, 5) + readI16LE(packetBytes, 5)
                    val dy = readI16LE(pending, 7) + readI16LE(packetBytes, 7)
                    writeI16LE(pending, 5, dx)
                    writeI16LE(pending, 7, dy)
                } else {
                    // Absolute state: newest packet wins, stale one is dropped.
                    udpPendingPacket = packetBytes
                }
                udpPendingLock.notify()
            }
            return
        }
        controlWs.get()?.send(bytes.toByteString(0, length))
    }

    private fun udpSenderLoop() {
        val mouseBody = ByteArray(20)
        val mouseUdpPacket = ByteArray(24)
        var lastButtonRetransmitPkt: ByteArray? = null
        var retransmitAtMs = 0L
        val absUdpPacket = ByteArray(14)
        var lastAbsRetransmitPkts: List<ByteArray> = emptyList()
        var absRetransmitAtMs = 0L

        while (!Thread.currentThread().isInterrupted) {
            var ctrlPkt: ByteArray? = null
            var sendMouseNow = false
            var btnChanged = false
            var doMouseRetransmit = false
            var doAbsRetransmit = false
            var absEvents: ArrayList<ByteArray>? = null
            var absMoveBody: ByteArray? = null

            synchronized(udpPendingLock) {
                while (true) {
                    if (mouseDirty || udpPendingPacket != null || pendingAbsEvents.isNotEmpty() || absMoveDirty) break
                    val nowMs = SystemClock.uptimeMillis()
                    val nextDueMs = when {
                        retransmitAtMs > 0L && absRetransmitAtMs > 0L -> minOf(retransmitAtMs, absRetransmitAtMs)
                        retransmitAtMs > 0L -> retransmitAtMs
                        absRetransmitAtMs > 0L -> absRetransmitAtMs
                        else -> 0L
                    }
                    if (nextDueMs > 0L) {
                        val rem = nextDueMs - nowMs
                        if (rem <= 0L) {
                            if (retransmitAtMs in 1L..nowMs) {
                                doMouseRetransmit = true
                                retransmitAtMs = 0L
                            }
                            if (absRetransmitAtMs in 1L..nowMs) {
                                doAbsRetransmit = true
                                absRetransmitAtMs = 0L
                            }
                            break
                        }
                        try {
                            udpPendingLock.wait(rem)
                        } catch (_: InterruptedException) {
                            return
                        }
                    } else {
                        try {
                            udpPendingLock.wait(1000)
                        } catch (_: InterruptedException) {
                            return
                        }
                    }
                }

                if (mouseDirty) {
                    mouseSeq = ((mouseSeq + 1) and 0xFFFF).let { if (it == 0) 1 else it }
                    Protocol.packMouseState(
                        epoch = mouseEpoch,
                        seq = mouseSeq,
                        cumDx10 = mouseCumDx10,
                        cumDy10 = mouseCumDy10,
                        cumSx10 = mouseCumSx10,
                        cumSy10 = mouseCumSy10,
                        heldMask = mouseHeldMask,
                        leftTaps = mouseLeftTaps,
                        rightTaps = mouseRightTaps,
                        middleTaps = mouseMiddleTaps,
                        out = mouseBody
                    )
                    mouseDirty = false
                    btnChanged = mouseButtonChanged
                    mouseButtonChanged = false
                    sendMouseNow = true
                }
                if (pendingAbsEvents.isNotEmpty()) {
                    absEvents = ArrayList<ByteArray>(pendingAbsEvents.size).apply {
                        while (pendingAbsEvents.isNotEmpty()) {
                            add(pendingAbsEvents.removeFirst())
                        }
                    }
                }
                if (absMoveDirty) {
                    absSeq = ((absSeq + 1) and 0xFFFF).let { if (it == 0) 1 else it }
                    absMoveBody = Protocol.packMouseAbs(
                        epoch = mouseEpoch,
                        seq = absSeq,
                        nx = absMoveNx,
                        ny = absMoveNy,
                        monitor = absMoveMonitor,
                        actionId = Protocol.ABS_ACTION_MOVE
                    )
                    absMoveDirty = false
                }
                if (udpPendingPacket != null) {
                    ctrlPkt = udpPendingPacket
                    udpPendingPacket = null
                }
            }

            val sock = udpSocketRef.get()
            val addr = udpAddress
            val port = udpPort
            val key = udpKeyBytes
            val udpReady = udpVerified && sock != null && addr != null && key != null && port > 0 && currentTransport == "wifi"

            if (sendMouseNow) {
                if (udpReady) {
                    System.arraycopy(key, 0, mouseUdpPacket, 0, 4)
                    System.arraycopy(mouseBody, 0, mouseUdpPacket, 4, 20)
                    try {
                        sock.send(DatagramPacket(mouseUdpPacket, 24, addr, port))
                        if (btnChanged) {
                            lastButtonRetransmitPkt = mouseUdpPacket.copyOf()
                            retransmitAtMs = SystemClock.uptimeMillis() + 7L
                        } else {
                            retransmitAtMs = 0L
                        }
                    } catch (_: Exception) {
                        udpVerified = false
                        _controlTransportPath.value = ControlTransportPath.WS_TCP
                        retransmitAtMs = 0L
                        controlWs.get()?.send(mouseBody.toByteString(0, 20))
                    }
                } else {
                    retransmitAtMs = 0L
                    val ws = controlWs.get()
                    if (ws != null) {
                        if (ws.queueSize() <= 4096L) {
                            ws.send(mouseBody.toByteString(0, 20))
                        } else {
                            // Backpressure active on TCP: keep coalescing deltas until queue drains.
                            synchronized(udpPendingLock) {
                                mouseDirty = true
                                try {
                                    udpPendingLock.wait(6L)
                                } catch (_: InterruptedException) {
                                    return
                                }
                            }
                        }
                    }
                }
            } else if (doMouseRetransmit) {
                val pktCopy = lastButtonRetransmitPkt
                if (pktCopy != null && udpReady) {
                    runCatching { sock.send(DatagramPacket(pktCopy, pktCopy.size, addr, port)) }
                }
                lastButtonRetransmitPkt = null
            }

            if (absEvents != null) {
                if (udpReady) {
                    val sentPkts = ArrayList<ByteArray>(absEvents.size)
                    var failedIdx = -1
                    for (idx in absEvents.indices) {
                        val ev = absEvents[idx]
                        System.arraycopy(key, 0, absUdpPacket, 0, 4)
                        System.arraycopy(ev, 0, absUdpPacket, 4, 10)
                        try {
                            sock.send(DatagramPacket(absUdpPacket, 14, addr, port))
                            sentPkts.add(absUdpPacket.copyOf())
                        } catch (_: Exception) {
                            udpVerified = false
                            _controlTransportPath.value = ControlTransportPath.WS_TCP
                            absRetransmitAtMs = 0L
                            lastAbsRetransmitPkts = emptyList()
                            failedIdx = idx
                            break
                        }
                    }
                    if (failedIdx >= 0) {
                        val ws = controlWs.get()
                        if (ws != null) {
                            for (idx in failedIdx until absEvents.size) {
                                ws.send(absEvents[idx].toByteString(0, 10))
                            }
                        }
                    } else if (sentPkts.isNotEmpty()) {
                        lastAbsRetransmitPkts = sentPkts
                        absRetransmitAtMs = SystemClock.uptimeMillis() + 7L
                    }
                } else {
                    absRetransmitAtMs = 0L
                    lastAbsRetransmitPkts = emptyList()
                    val ws = controlWs.get()
                    if (ws != null) {
                        for (ev in absEvents) {
                            ws.send(ev.toByteString(0, 10))
                        }
                    }
                }
            }

            if (absMoveBody != null) {
                if (udpReady) {
                    System.arraycopy(key, 0, absUdpPacket, 0, 4)
                    System.arraycopy(absMoveBody, 0, absUdpPacket, 4, 10)
                    try {
                        sock.send(DatagramPacket(absUdpPacket, 14, addr, port))
                    } catch (_: Exception) {
                        udpVerified = false
                        _controlTransportPath.value = ControlTransportPath.WS_TCP
                        controlWs.get()?.send(absMoveBody.toByteString(0, 10))
                    }
                } else {
                    val ws = controlWs.get()
                    if (ws != null) {
                        if (ws.queueSize() <= 4096L) {
                            ws.send(absMoveBody.toByteString(0, 10))
                        } else {
                            // Keep latest move target if TCP is briefly backpressured.
                            synchronized(udpPendingLock) {
                                absMoveDirty = true
                                try {
                                    udpPendingLock.wait(6L)
                                } catch (_: InterruptedException) {
                                    return
                                }
                            }
                        }
                    }
                }
            } else if (doAbsRetransmit && absEvents == null) {
                if (udpReady && lastAbsRetransmitPkts.isNotEmpty()) {
                    for (pktCopy in lastAbsRetransmitPkts) {
                        runCatching { sock.send(DatagramPacket(pktCopy, pktCopy.size, addr, port)) }
                    }
                }
                lastAbsRetransmitPkts = emptyList()
            }

            if (ctrlPkt != null) {
                if (udpReady) {
                    try {
                        sock.send(DatagramPacket(ctrlPkt, ctrlPkt.size, addr, port))
                    } catch (_: Exception) {
                        udpVerified = false
                        _controlTransportPath.value = ControlTransportPath.WS_TCP
                        if (ctrlPkt.size > 4) {
                            controlWs.get()?.send(ctrlPkt.toByteString(4, ctrlPkt.size - 4))
                        }
                    }
                } else if (ctrlPkt.size > 4) {
                    controlWs.get()?.send(ctrlPkt.toByteString(4, ctrlPkt.size - 4))
                }
            }
        }
    }

    private fun readI16LE(buf: ByteArray, offset: Int): Int {
        val v = (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)
        return if (v >= 32768) v - 65536 else v
    }

    private fun writeI16LE(buf: ByteArray, offset: Int, value: Int) {
        val clamped = value.coerceIn(-32768, 32767)
        buf[offset] = (clamped and 0xFF).toByte()
        buf[offset + 1] = ((clamped shr 8) and 0xFF).toByte()
    }

    fun sendJson(obj: JSONObject) {
        controlWs.get()?.send(obj.toString())
    }

    fun sendMouseMove(dx: Float, dy: Float) {
        val obj = JSONObject()
            .put("type", "mouse_move")
            .put("dx", dx.toDouble())
            .put("dy", dy.toDouble())
        sendJson(obj)
    }

    fun sendMouseMoveFast(dx: Float, dy: Float) {
        if (!serverSupportsMouseState) {
            val buf = Protocol.packMouseMove(dx, dy)
            sendBinaryControl(buf, buf.size)
            return
        }
        if (dx.isNaN() || dy.isNaN()) return
        synchronized(udpPendingLock) {
            mouseFracDx += dx * 10f
            mouseFracDy += dy * 10f
            val ix = mouseFracDx.toInt()
            val iy = mouseFracDy.toInt()
            if (ix != 0 || iy != 0) {
                mouseFracDx -= ix
                mouseFracDy -= iy
                mouseCumDx10 += ix
                mouseCumDy10 += iy
                mouseDirty = true
                udpPendingLock.notify()
            }
        }
    }

    fun sendMouseAbs(nx: Float, ny: Float, action: String = "move", monitor: Int = 1) {
        val obj = JSONObject()
            .put("type", "mouse_abs")
            .put("nx", nx.coerceIn(0f, 1f).toDouble())
            .put("ny", ny.coerceIn(0f, 1f).toDouble())
            .put("action", action)
            .put("monitor", monitor)
        sendJson(obj)
    }

    fun sendMouseAbsFast(nx: Float, ny: Float, action: String = "move", monitor: Int = 1) {
        if (!serverSupportsMouseState) {
            sendMouseAbs(nx, ny, action, monitor)
            return
        }
        if (nx.isNaN() || ny.isNaN()) return
        val clampedX = nx.coerceIn(0f, 1f)
        val clampedY = ny.coerceIn(0f, 1f)
        val mon = monitor.coerceAtLeast(1)
        synchronized(udpPendingLock) {
            if (action == "move") {
                absMoveNx = clampedX
                absMoveNy = clampedY
                absMoveMonitor = mon
                absMoveDirty = true
            } else {
                absMoveDirty = false
                absSeq = ((absSeq + 1) and 0xFFFF).let { if (it == 0) 1 else it }
                if (pendingAbsEvents.size >= 32) {
                    pendingAbsEvents.removeFirst()
                }
                pendingAbsEvents.addLast(
                    Protocol.packMouseAbs(
                        epoch = mouseEpoch,
                        seq = absSeq,
                        nx = clampedX,
                        ny = clampedY,
                        monitor = mon,
                        actionId = Protocol.absActionToId(action)
                    )
                )
            }
            udpPendingLock.notify()
        }
    }

    fun sendMouseClick(button: String, action: String = "click") {
        if (!serverSupportsMouseState) {
            val obj = JSONObject()
                .put("type", "mouse_click")
                .put("button", button)
                .put("action", action)
            sendJson(obj)
            return
        }
        val maskBit = when (button) {
            "left" -> Protocol.MOUSE_BTN_LEFT
            "right" -> Protocol.MOUSE_BTN_RIGHT
            "middle" -> Protocol.MOUSE_BTN_MIDDLE
            else -> return
        }
        synchronized(udpPendingLock) {
            when (action) {
                "down" -> mouseHeldMask = mouseHeldMask or maskBit
                "up" -> mouseHeldMask = mouseHeldMask and maskBit.inv()
                "click" -> when (button) {
                    "left" -> mouseLeftTaps = (mouseLeftTaps + 1) and 0xFF
                    "right" -> mouseRightTaps = (mouseRightTaps + 1) and 0xFF
                    "middle" -> mouseMiddleTaps = (mouseMiddleTaps + 1) and 0xFF
                }
                else -> return
            }
            mouseDirty = true
            mouseButtonChanged = true
            udpPendingLock.notify()
        }
    }

    fun sendMouseScroll(dx: Float, dy: Float) {
        if (!serverSupportsMouseState) {
            val obj = JSONObject()
                .put("type", "mouse_scroll")
                .put("dx", dx.toDouble())
                .put("dy", dy.toDouble())
            sendJson(obj)
            return
        }
        if (dx.isNaN() || dy.isNaN()) return
        synchronized(udpPendingLock) {
            mouseFracSx += dx * 10f
            mouseFracSy += dy * 10f
            val ix = mouseFracSx.toInt()
            val iy = mouseFracSy.toInt()
            if (ix != 0 || iy != 0) {
                mouseFracSx -= ix
                mouseFracSy -= iy
                mouseCumSx10 = (mouseCumSx10 + ix) and 0xFFFF
                mouseCumSy10 = (mouseCumSy10 + iy) and 0xFFFF
                mouseDirty = true
                udpPendingLock.notify()
            }
        }
    }

    fun sendKeyText(text: String) {
        if (text.isEmpty()) return
        val obj = JSONObject()
            .put("type", "key_text")
            .put("text", text)
        sendJson(obj)
    }

    fun sendKeyCombo(combo: String) {
        val obj = JSONObject()
            .put("type", "key_combo")
            .put("combo", combo)
        sendJson(obj)
    }

    fun sendKeyAction(key: String, action: String = "tap") {
        val obj = JSONObject()
            .put("type", "key_action")
            .put("key", key)
            .put("action", action)
        sendJson(obj)
    }

    /**
     * Hold/release an arbitrary key spec from custom-controller keyboard
     * buttons, e.g. ("shift+w", "down"). The PC allowlist-validates tokens.
     */
    fun sendKeyboardHold(keysSpec: String, action: String) {
        if (keysSpec.isBlank()) return
        val obj = JSONObject()
            .put("type", "key_hold")
            .put("keys", keysSpec)
            .put("action", action)
        sendJson(obj)
    }

    fun sendInputSettings(cfg: TouchpadConfig, precision: Boolean? = null) {
        activeCursorMonitor = cfg.cursorMonitor.coerceAtLeast(1)
        val obj = JSONObject()
            .put("type", "input_settings")
            .put("mouse_sensitivity", cfg.mouseSens.toDouble())
            .put("scroll_sensitivity", cfg.scrollSens.toDouble())
            .put("acceleration", cfg.acceleration)
            .put("natural_scroll", cfg.naturalScroll)
            .put("cursor_monitor", activeCursorMonitor)
        if (precision != null) {
            obj.put("precision", precision)
        }
        sendJson(obj)
    }

    fun sendPrecisionMode(enabled: Boolean) {
        sendJson(JSONObject().put("type", "input_settings").put("precision", enabled))
    }

    fun sendRaceSettings(profile: RaceProfile) {
        val curveArr = JSONArray()
        SteeringMath.sanitizeCustomCurve(profile.steering.customCurve).forEach { curveArr.put(it.toDouble()) }
        val stepsArr = JSONArray()
        SteeringMath.sanitizePedalSteps(profile.pedalSteps).forEach { stepsArr.put(it) }
        val obj = JSONObject()
            .put("type", "race_settings")
            .put("preset", profile.presetId)
            .put("sensitivity", profile.steering.sensitivity.toDouble())
            .put("max_angle", profile.steering.maxAngleDeg.toDouble())
            .put("deadzone", profile.steering.deadzone.toDouble())
            .put("linearity", profile.steering.linearity.toDouble())
            .put("smoothing", profile.steering.smoothing.toDouble())
            .put("invert", profile.steering.invert)
            .put("pedal_mode", profile.pedalMode.wireName)
            .put("pedal_steps", stepsArr)
            .put("layout", profile.layout.wireName)
            .put("custom_curve_enabled", profile.steering.customCurveEnabled)
            .put("custom_curve", curveArr)
        sendJson(obj)
    }

    fun sendSystemAction(action: String) {
        val obj = JSONObject()
            .put("type", "system_action")
            .put("action", action)
        sendJson(obj)
    }

    fun sendTelemetryConfig(enabled: Boolean, port: Int = 5300) {
        sendJson(
            JSONObject()
                .put("type", "telemetry_config")
                .put("enabled", enabled)
                .put("port", port)
        )
    }

    fun requestSystemStats() {
        sendJson(JSONObject().put("type", "sys_stats_req"))
    }

    fun requestAudioMixer() {
        sendJson(JSONObject().put("type", "audio_mixer_req"))
    }

    fun setMasterAudio(volume: Float? = null, muted: Boolean? = null) {
        val obj = JSONObject().put("type", "audio_set_master")
        if (volume != null) obj.put("volume", volume.coerceIn(0f, 1f).toDouble())
        if (muted != null) obj.put("muted", muted)
        sendJson(obj)
    }

    fun setAppAudio(sessionId: String, volume: Float? = null, muted: Boolean? = null) {
        val obj = JSONObject()
            .put("type", "audio_set_app")
            .put("id", sessionId)
        if (volume != null) obj.put("volume", volume.coerceIn(0f, 1f).toDouble())
        if (muted != null) obj.put("muted", muted)
        sendJson(obj)
    }

    fun sendClipboardText(text: String) {
        sendJson(JSONObject().put("type", "clipboard_set").put("text", text.take(16384)))
    }

    fun requestClipboardText() {
        sendJson(JSONObject().put("type", "clipboard_get"))
    }

    fun requestCursorPosition(monitor: Int = 1) {
        sendJson(
            JSONObject()
                .put("type", "cursor_req")
                .put("monitor", monitor.coerceAtLeast(1))
        )
    }

    fun setVirtualPadConnected(connected: Boolean) {
        _virtualPadConnected.value = connected
        sendJson(JSONObject().put("type", if (connected) "virtual_connect" else "virtual_disconnect"))
    }

    fun sendShutdownTimer(minutes: Int) {
        sendJson(JSONObject().put("type", "shutdown_timer").put("minutes", minutes))
    }

    fun requestShutdownStatus() {
        sendJson(JSONObject().put("type", "shutdown_status_req"))
    }

    fun checkGithubUpdate(currentVersion: String, repo: String = "kemaladlig/velodeck"): AppUpdateInfo {
        val fallbackUrl = "https://github.com/$repo/releases"
        return runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "VeloDeck-Android/$currentVersion")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) {
                    return AppUpdateInfo(true, currentVersion, currentVersion, false, fallbackUrl)
                }
                if (!resp.isSuccessful) {
                    return AppUpdateInfo(false, currentVersion, currentVersion, false, fallbackUrl, error = "HTTP ${resp.code}")
                }
                val obj = JSONObject(resp.body?.string() ?: "{}")
                val tag = obj.optString("tag_name", currentVersion).trimStart('v', 'V')
                val releaseUrl = obj.optString("html_url", fallbackUrl)
                var apkUrl = ""
                val assets = obj.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name", "").lowercase()
                        val dl = a.optString("browser_download_url", "")
                        if (name.endsWith(".apk") && dl.startsWith("https://")) {
                            apkUrl = dl
                            break
                        }
                    }
                }
                AppUpdateInfo(
                    ok = true,
                    currentVersion = currentVersion,
                    latestVersion = tag,
                    updateAvailable = compareSemver(tag, currentVersion) > 0,
                    releaseUrl = releaseUrl,
                    apkUrl = apkUrl
                )
            }
        }.getOrElse { err ->
            AppUpdateInfo(false, currentVersion, currentVersion, false, fallbackUrl, error = err.localizedMessage ?: "Connection error")
        }
    }

    private fun compareSemver(a: String, b: String): Int {
        val pa = Regex("\\d+").findAll(a).mapNotNull { it.value.toIntOrNull() }.take(3).toList()
        val pb = Regex("\\d+").findAll(b).mapNotNull { it.value.toIntOrNull() }.take(3).toList()
        for (i in 0 until 3) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun baseHttpUrl(): String = "http://$currentHost:$currentPort"

    fun fetchFileRoots(): List<FileRoot> {
        val req = Request.Builder()
            .url("${baseHttpUrl()}/api/files/roots")
            .header("x-velodeck-token", sessionToken)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Could not load folders (${resp.code})")
            val arr = JSONObject(resp.body?.string() ?: "{}").optJSONArray("roots") ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(FileRoot(o.optString("label"), o.optString("path")))
                }
            }
        }
    }

    fun listPcFiles(path: String?): FileListing {
        val enc = if (path.isNullOrBlank()) "" else "?path=${URLEncoder.encode(path, "UTF-8")}"
        val req = Request.Builder()
            .url("${baseHttpUrl()}/api/files/list$enc")
            .header("x-velodeck-token", sessionToken)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Could not read folder (${resp.code})")
            val obj = JSONObject(resp.body?.string() ?: "{}")
            val arr = obj.optJSONArray("entries")
            val entries = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val e = arr.optJSONObject(i) ?: continue
                        add(
                            FileEntry(
                                name = e.optString("name"),
                                path = e.optString("path"),
                                isDir = e.optBoolean("is_dir", false),
                                size = e.optLong("size", 0L),
                                mtime = e.optLong("mtime", 0L)
                            )
                        )
                    }
                }
            }
            return FileListing(obj.optString("path"), obj.optString("parent"), entries)
        }
    }

    fun openPcFile(path: String) {
        val body = JSONObject().put("path", path).toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url("${baseHttpUrl()}/api/files/open")
            .header("x-velodeck-token", sessionToken)
            .post(body)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Could not open file (${resp.code})")
        }
    }

    fun downloadPcFile(
        remotePath: String,
        destStream: OutputStream,
        onProgress: (Long, Long) -> Unit
    ) {
        val enc = URLEncoder.encode(remotePath, "UTF-8")
        val req = Request.Builder()
            .url("${baseHttpUrl()}/api/files/download?path=$enc")
            .header("x-velodeck-token", sessionToken)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Download error (${resp.code})")
            val body = resp.body ?: error("Empty response")
            val total = body.contentLength()
            val buf = ByteArray(64 * 1024)
            var downloaded = 0L
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    destStream.write(buf, 0, read)
                    downloaded += read
                    onProgress(downloaded, total)
                }
            }
        }
    }

    fun uploadFileToPc(
        dirPath: String?,
        fileName: String,
        contentLength: Long,
        inputStream: InputStream,
        onProgress: (Long, Long) -> Unit
    ): String {
        val encName = URLEncoder.encode(fileName, "UTF-8")
        val encDir = if (dirPath.isNullOrBlank()) "" else "&dir=${URLEncoder.encode(dirPath, "UTF-8")}"
        val streamingBody = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = contentLength
            override fun writeTo(sink: BufferedSink) {
                val buf = ByteArray(64 * 1024)
                var sent = 0L
                while (true) {
                    val read = inputStream.read(buf)
                    if (read == -1) break
                    sink.write(buf, 0, read)
                    sent += read
                    onProgress(sent, contentLength)
                }
            }
        }
        val req = Request.Builder()
            .url("${baseHttpUrl()}/api/files/upload?name=$encName$encDir")
            .header("x-velodeck-token", sessionToken)
            .post(streamingBody)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Upload error (${resp.code})")
            val obj = JSONObject(resp.body?.string() ?: "{}")
            return obj.optString("path", fileName)
        }
    }

    private fun sendPhoneFsError(reqId: String, errorMsg: String, needsPermission: Boolean = false) {
        sendJson(
            JSONObject()
                .put("type", "phone_fs_res")
                .put("req_id", reqId)
                .put("ok", false)
                .put("needs_permission", needsPermission)
                .put("error", errorMsg)
        )
    }

    private fun handlePhoneFsList(reqId: String, path: String) {
        if (!PhoneFileProvider.hasStoragePermission(appContext)) {
            _phoneFsPermissionRequested.value = true
            sendPhoneFsError(reqId, "File access permission was not granted on the phone.", needsPermission = true)
            return
        }
        runCatching {
            val listing = PhoneFileProvider.listDirectory(
                PhoneFileProvider.externalStorageRoot(),
                path.ifBlank { null }
            )
            val rootsArr = JSONArray()
            for (r in listing.roots) {
                rootsArr.put(JSONObject().put("label", r.label).put("path", r.path))
            }
            val entriesArr = JSONArray()
            for (e in listing.entries) {
                entriesArr.put(
                    JSONObject()
                        .put("name", e.name)
                        .put("path", e.path)
                        .put("is_dir", e.isDir)
                        .put("size", e.size)
                        .put("mtime", e.mtime)
                )
            }
            sendJson(
                JSONObject()
                    .put("type", "phone_fs_res")
                    .put("req_id", reqId)
                    .put("ok", true)
                    .put("needs_permission", false)
                    .put("path", listing.path)
                    .put("parent", listing.parent)
                    .put("roots", rootsArr)
                    .put("entries", entriesArr)
            )
        }.onFailure { err ->
            sendPhoneFsError(reqId, err.localizedMessage ?: "Could not read folder.")
        }
    }

    private fun handlePhoneFsPull(transferId: String, path: String) {
        if (!PhoneFileProvider.hasStoragePermission(appContext)) {
            _phoneFsPermissionRequested.value = true
            sendPhoneFsError(transferId, "File access permission was not granted on the phone.", needsPermission = true)
            return
        }
        runCatching {
            val file = PhoneFileProvider.resolveSafeTarget(PhoneFileProvider.externalStorageRoot(), path)
            if (!file.isFile || !file.canRead()) {
                error("Could not read file: ${file.name}")
            }
            val encTid = URLEncoder.encode(transferId, "UTF-8")
            val encName = URLEncoder.encode(file.name, "UTF-8")
            val body = object : RequestBody() {
                override fun contentType() = "application/octet-stream".toMediaType()
                override fun contentLength(): Long = file.length()
                override fun writeTo(sink: BufferedSink) {
                    val buf = ByteArray(64 * 1024)
                    FileInputStream(file).use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            sink.write(buf, 0, read)
                        }
                    }
                }
            }
            val req = Request.Builder()
                .url("${baseHttpUrl()}/api/phone-files/relay-upload?transfer_id=$encTid&name=$encName")
                .header("x-velodeck-token", sessionToken)
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("PC transfer error (${resp.code})")
            }
        }.onFailure { err ->
            sendPhoneFsError(transferId, err.localizedMessage ?: "File could not be transferred to the PC.")
        }
    }

    private fun handlePhoneFsPush(transferId: String, dir: String, fileName: String) {
        if (!PhoneFileProvider.hasStoragePermission(appContext)) {
            _phoneFsPermissionRequested.value = true
            sendPhoneFsError(transferId, "File access permission was not granted on the phone.", needsPermission = true)
            return
        }
        var tempFile: File? = null
        runCatching {
            val root = PhoneFileProvider.externalStorageRoot()
            val targetDir = if (dir.isBlank()) {
                File(root, "Download").apply { mkdirs() }
            } else {
                PhoneFileProvider.resolveSafeTarget(root, dir)
            }
            if (!targetDir.isDirectory) {
                error("Destination folder not found.")
            }
            val dest = PhoneFileProvider.resolveUniqueDest(targetDir, fileName)
            val part = File(targetDir, "${dest.name}.part")
            tempFile = part

            val encTid = URLEncoder.encode(transferId, "UTF-8")
            val req = Request.Builder()
                .url("${baseHttpUrl()}/api/phone-files/relay-download?transfer_id=$encTid")
                .header("x-velodeck-token", sessionToken)
                .build()
            var written = 0L
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Could not download file (${resp.code})")
                val respBody = resp.body ?: error("Empty response")
                val buf = ByteArray(64 * 1024)
                FileOutputStream(part).use { out ->
                    respBody.byteStream().use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            out.write(buf, 0, read)
                            written += read
                        }
                    }
                }
            }
            if (!part.renameTo(dest)) {
                error("File could not be saved.")
            }
            tempFile = null
            MediaScannerConnection.scanFile(appContext, arrayOf(dest.absolutePath), null, null)
            sendJson(
                JSONObject()
                    .put("type", "phone_fs_res")
                    .put("req_id", transferId)
                    .put("ok", true)
                    .put("path", dest.absolutePath)
                    .put("name", dest.name)
                    .put("size", written)
            )
        }.onFailure { err ->
            tempFile?.delete()
            sendPhoneFsError(transferId, err.localizedMessage ?: "File could not be saved to the phone.")
        }
    }

    fun startCameraStream(width: Int, height: Int, fps: Int) {
        stopCameraStream()
        if (sessionToken.isBlank() || currentHost.isBlank()) return

        sendJson(
            JSONObject()
                .put("type", "camera_config")
                .put("width", width)
                .put("height", height)
                .put("fps", fps)
                .put("active", true)
        )

        val request = Request.Builder()
            .url("ws://$currentHost:$currentPort/ws/camera?token=$sessionToken")
            .build()
        val ws = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (cameraWs.get() === webSocket) {
                    cameraWs.set(null)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (cameraWs.get() === webSocket) {
                    cameraWs.set(null)
                }
            }
        })
        cameraWs.set(ws)
    }

    fun cameraQueueSizeBytes(): Long = cameraWs.get()?.queueSize() ?: 0L

    fun sendCameraFrame(
        buffer: ByteArray,
        length: Int,
        maxQueueBytes: Long = 280L * 1024L
    ): Boolean {
        val ws = cameraWs.get() ?: return false
        if (ws.queueSize() > maxQueueBytes) {
            return false // Backpressure guard so latency never accumulates
        }
        return ws.send(buffer.toByteString(0, length))
    }

    fun sendCameraFrame(jpegBytes: ByteArray): Boolean =
        sendCameraFrame(jpegBytes, jpegBytes.size)

    fun stopCameraStream() {
        cameraWs.getAndSet(null)?.close(1000, "Camera stopped")
        sendJson(JSONObject().put("type", "camera_config").put("active", false))
    }

    fun startScreenStream(
        width: Int,
        height: Int,
        fps: Int,
        quality: Int,
        monitor: Int = 1,
        drawCursor: Boolean = true,
        onFrame: (ByteArray) -> Unit
    ) {
        screenCfgWidth = width
        screenCfgHeight = height
        screenCfgFps = fps
        screenCfgQuality = quality
        screenCfgMonitor = monitor
        screenCfgDrawCursor = drawCursor
        screenOnFrame = onFrame
        screenStreamDesired = true
        screenReconnectJob?.cancel()
        screenReconnectJob = null
        openScreenWebSocket(isReconnect = false)
    }

    private fun openScreenWebSocket(isReconnect: Boolean) {
        screenWs.getAndSet(null)?.close(1000, "Replacing screen stream")
        val callback = screenOnFrame
        if (!screenStreamDesired || callback == null || sessionToken.isBlank() || currentHost.isBlank()) {
            _screenStreamState.value = ScreenStreamState.IDLE
            return
        }
        _screenStreamState.value = if (isReconnect) ScreenStreamState.RECONNECTING else ScreenStreamState.CONNECTING

        val request = Request.Builder()
            .url("ws://$currentHost:$currentPort/ws/screen?token=$sessionToken")
            .build()
        val ws = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (screenWs.get() !== webSocket) return
                _screenStreamState.value = ScreenStreamState.STREAMING
                val cfg = JSONObject()
                    .put("width", screenCfgWidth)
                    .put("height", screenCfgHeight)
                    .put("fps", screenCfgFps)
                    .put("quality", screenCfgQuality)
                    .put("monitor", screenCfgMonitor)
                    .put("draw_cursor", screenCfgDrawCursor)
                webSocket.send(cfg.toString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                callback(bytes.toByteArray())
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (screenWs.get() === webSocket) {
                    screenWs.set(null)
                    scheduleScreenReconnect()
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (screenWs.get() === webSocket) {
                    screenWs.set(null)
                    if (code != 1000) {
                        scheduleScreenReconnect()
                    } else if (!screenStreamDesired) {
                        _screenStreamState.value = ScreenStreamState.IDLE
                    }
                }
            }
        })
        screenWs.set(ws)
    }

    private fun scheduleScreenReconnect() {
        if (!screenStreamDesired || sessionToken.isBlank() || currentHost.isBlank()) {
            _screenStreamState.value = ScreenStreamState.IDLE
            return
        }
        if (screenReconnectJob?.isActive == true) return
        _screenStreamState.value = ScreenStreamState.RECONNECTING
        screenReconnectJob = scope.launch {
            val delays = longArrayOf(500L, 1000L, 2000L, 3000L)
            var attempt = 0
            while (isActive && screenStreamDesired && sessionToken.isNotBlank()) {
                val waitMs = delays[attempt.coerceAtMost(delays.lastIndex)]
                delay(waitMs)
                if (!screenStreamDesired || sessionToken.isBlank()) break
                if (screenWs.get() == null) {
                    openScreenWebSocket(isReconnect = true)
                    delay(1400L)
                    if (_screenStreamState.value == ScreenStreamState.STREAMING) {
                        return@launch
                    }
                } else {
                    return@launch
                }
                attempt++
            }
        }
    }

    fun sendScreenAck() {
        screenWs.get()?.send(ByteString.of(Protocol.SCREEN_ACK_BYTE))
    }

    fun updateScreenConfig(width: Int, height: Int, fps: Int, quality: Int, monitor: Int = 1, drawCursor: Boolean = true) {
        screenCfgWidth = width
        screenCfgHeight = height
        screenCfgFps = fps
        screenCfgQuality = quality
        screenCfgMonitor = monitor
        screenCfgDrawCursor = drawCursor
        val cfg = JSONObject()
            .put("width", width)
            .put("height", height)
            .put("fps", fps)
            .put("quality", quality)
            .put("monitor", monitor)
            .put("draw_cursor", drawCursor)
        screenWs.get()?.send(cfg.toString())
    }

    fun stopScreenStream() {
        screenStreamDesired = false
        screenReconnectJob?.cancel()
        screenReconnectJob = null
        screenOnFrame = null
        screenWs.getAndSet(null)?.close(1000, "Screen stopped")
        stopScreenAudioStream()
        _screenStreamState.value = ScreenStreamState.IDLE
    }

    fun startScreenAudioStream(
        onPacket: (ByteArray) -> Unit,
        onClosed: (Int, String) -> Unit = { _, _ -> }
    ) {
        stopScreenAudioStream()
        if (sessionToken.isBlank() || currentHost.isBlank()) {
            onClosed(1000, "Not connected")
            return
        }
        val req = Request.Builder()
            .url("ws://$currentHost:$currentPort/ws/screen-audio?token=$sessionToken")
            .build()
        val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (screenAudioWs.get() === webSocket) {
                    onPacket(bytes.toByteArray())
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (screenAudioWs.get() === webSocket) {
                    screenAudioWs.set(null)
                    onClosed(code, reason)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (screenAudioWs.get() === webSocket) {
                    screenAudioWs.set(null)
                    onClosed(response?.code ?: 1006, t.localizedMessage ?: "Screen audio closed")
                }
            }
        })
        screenAudioWs.set(ws)
    }

    fun stopScreenAudioStream() {
        screenAudioWs.getAndSet(null)?.close(1000, "Screen audio stopped")
    }

    suspend fun fetchPcMediaDevices(): Result<PcMediaInventory> = withContext(Dispatchers.IO) {
        runCatching {
            if (sessionToken.isBlank() || currentHost.isBlank()) {
                error("Not connected to PC")
            }
            val req = Request.Builder()
                .url("${baseHttpUrl()}/api/pc-media/devices")
                .header("x-velodeck-token", sessionToken)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}")
                }
                val raw = resp.body?.string().orEmpty()
                val obj = JSONObject(raw)
                fun parseList(key: String): List<PcMediaDevice> {
                    val arr = obj.optJSONArray(key) ?: return emptyList()
                    return buildList(arr.length()) {
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            add(
                                PcMediaDevice(
                                    index = item.optInt("index", i),
                                    name = item.optString("name", "Device $i"),
                                    isVirtualCable = item.optBoolean("is_virtual_cable", false)
                                )
                            )
                        }
                    }
                }
                PcMediaInventory(
                    allowed = obj.optBoolean("allowed", false),
                    cameras = parseList("cameras"),
                    mics = parseList("mics"),
                    outputs = parseList("outputs")
                )
            }
        }
    }

    fun startPcCameraStream(
        cameraIndex: Int,
        width: Int,
        height: Int,
        fps: Int,
        quality: Int,
        onFrame: (ByteArray) -> Unit,
        onClosed: (Int, String) -> Unit
    ) {
        stopPcCameraStream()
        if (sessionToken.isBlank() || currentHost.isBlank()) {
            onClosed(1000, "Not connected")
            return
        }
        val req = Request.Builder()
            .url("ws://$currentHost:$currentPort/ws/pc-camera?token=$sessionToken")
            .build()
        val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val cfg = JSONObject()
                    .put("camera_index", cameraIndex)
                    .put("width", width)
                    .put("height", height)
                    .put("fps", fps)
                    .put("quality", quality)
                webSocket.send(cfg.toString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (pcCameraWs.get() === webSocket) {
                    onFrame(bytes.toByteArray())
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (pcCameraWs.get() === webSocket) {
                    pcCameraWs.set(null)
                    onClosed(code, reason)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (pcCameraWs.get() === webSocket) {
                    pcCameraWs.set(null)
                    val code = response?.code ?: 1006
                    onClosed(code, t.localizedMessage ?: "Camera stream closed")
                }
            }
        })
        pcCameraWs.set(ws)
    }

    fun updatePcCameraConfig(cameraIndex: Int, width: Int, height: Int, fps: Int, quality: Int) {
        val cfg = JSONObject()
            .put("camera_index", cameraIndex)
            .put("width", width)
            .put("height", height)
            .put("fps", fps)
            .put("quality", quality)
        pcCameraWs.get()?.send(cfg.toString())
    }

    fun stopPcCameraStream() {
        pcCameraWs.getAndSet(null)?.close(1000, "PC camera stopped")
    }

    fun startPcAudioStream(
        micIndex: Int,
        sampleRate: Int = 24000,
        onPacket: (ByteArray) -> Unit,
        onClosed: (Int, String) -> Unit
    ) {
        stopPcAudioStream()
        if (sessionToken.isBlank() || currentHost.isBlank()) {
            onClosed(1000, "Not connected")
            return
        }
        val req = Request.Builder()
            .url("ws://$currentHost:$currentPort/ws/pc-audio?token=$sessionToken")
            .build()
        val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val cfg = JSONObject()
                    .put("mic_index", micIndex)
                    .put("sample_rate", sampleRate)
                webSocket.send(cfg.toString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (pcAudioWs.get() === webSocket) {
                    onPacket(bytes.toByteArray())
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (pcAudioWs.get() === webSocket) {
                    pcAudioWs.set(null)
                    onClosed(code, reason)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (pcAudioWs.get() === webSocket) {
                    pcAudioWs.set(null)
                    val code = response?.code ?: 1006
                    onClosed(code, t.localizedMessage ?: "PC microphone stream closed")
                }
            }
        })
        pcAudioWs.set(ws)
    }

    fun stopPcAudioStream() {
        pcAudioWs.getAndSet(null)?.close(1000, "PC mic stopped")
    }

    fun startPhoneMicStream(onClosed: (Int, String) -> Unit) {
        stopPhoneMicStream()
        if (sessionToken.isBlank() || currentHost.isBlank()) {
            onClosed(1000, "Not connected")
            return
        }
        val req = Request.Builder()
            .url("ws://$currentHost:$currentPort/ws/phone-mic?token=$sessionToken")
            .build()
        val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (phoneMicWs.get() === webSocket) {
                    phoneMicWs.set(null)
                    onClosed(code, reason)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (phoneMicWs.get() === webSocket) {
                    phoneMicWs.set(null)
                    val code = response?.code ?: 1006
                    onClosed(code, t.localizedMessage ?: "Phone mic stream closed")
                }
            }
        })
        phoneMicWs.set(ws)
    }

    fun sendPhoneMicPcm(buffer: ByteArray, length: Int): Boolean {
        val ws = phoneMicWs.get() ?: return false
        if (ws.queueSize() > 48L * 1024L) {
            return false
        }
        return ws.send(buffer.toByteString(0, length))
    }

    fun stopPhoneMicStream() {
        phoneMicWs.getAndSet(null)?.close(1000, "Phone mic stopped")
    }

    private fun cleanupSockets() {
        pingJob?.cancel()
        pingJob = null
        screenReconnectJob?.cancel()
        screenReconnectJob = null
        udpVerified = false
        serverSupportsMouseState = false
        onUdpCursorListener = null
        runCatching { if (wifiLock?.isHeld == true) wifiLock.release() }
        _controlTransportPath.value = ControlTransportPath.WS_TCP
        _uipiBlocked.value = false
        _secureDesktopActive.value = false
        _secureDesktopLive.value = false
        _shutdownTimer.value = ShutdownTimerState()
        synchronized(udpPendingLock) {
            udpPendingPacket = null
            mouseDirty = false
            mouseButtonChanged = false
            absMoveDirty = false
            pendingAbsEvents.clear()
            udpPendingLock.notify()
        }
        udpSocketRef.getAndSet(null)?.close()
        udpKeyBytes = null
        udpAddress = null
        udpPort = 0
        cameraWs.getAndSet(null)?.close(1000, "Disconnected")
        screenWs.getAndSet(null)?.close(1000, "Disconnected")
        screenAudioWs.getAndSet(null)?.close(1000, "Disconnected")
        pcCameraWs.getAndSet(null)?.close(1000, "Disconnected")
        pcAudioWs.getAndSet(null)?.close(1000, "Disconnected")
        phoneMicWs.getAndSet(null)?.close(1000, "Disconnected")
        _screenStreamState.value = ScreenStreamState.IDLE
        controlWs.set(null)
        sessionToken = ""
        _pingMs.value = 0
    }

    fun cancelConnect() {
        userInitiatedDisconnect = true
        wasConnectedInSession = false
        pendingAutoLaunchMode = null
        reconnectJob?.cancel()
        reconnectJob = null
        val ws = controlWs.getAndSet(null)
        cleanupSockets()
        ws?.close(1000, "User cancelled")
        _status.value = ConnectionStatus.Disconnected
    }

    fun disconnect() {
        userInitiatedDisconnect = true
        wasConnectedInSession = false
        pendingAutoLaunchMode = null
        reconnectJob?.cancel()
        reconnectJob = null
        _remoteCursor.value = null
        val ws = controlWs.getAndSet(null)
        cleanupSockets()
        ws?.close(1000, "User disconnected")
        _status.value = ConnectionStatus.Disconnected
    }
}
