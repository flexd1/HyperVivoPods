package dev.hypervivopods.panel.pods

import android.annotation.SuppressLint
import android.app.Activity
import android.app.StatusBarManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.media.RouteDiscoveryPreference
import android.os.ResultReceiver
import android.os.SystemClock
import dev.hypervivopods.panel.hook.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import dev.hypervivopods.panel.BuildConfig
import dev.hypervivopods.panel.artwork.PodImagePrefs
import dev.hypervivopods.panel.artwork.PodImageResource
import dev.hypervivopods.panel.bluetooth.isVivoEarphoneName
import dev.hypervivopods.panel.config.ConfigManager
import dev.hypervivopods.panel.config.ConnectionPopupPreferences
import dev.hypervivopods.panel.utils.MediaControl
import dev.hypervivopods.panel.utils.SystemApisUtils
import dev.hypervivopods.panel.utils.SystemApisUtils.setIconVisibility
import dev.hypervivopods.panel.utils.miuiStrongToast.MiuiStrongToastUtil
import dev.hypervivopods.panel.utils.miuiStrongToast.MiuiStrongToastUtil.cancelPodsNotificationByMiuiBt
import dev.hypervivopods.panel.utils.miuiStrongToast.data.BatteryParams
import dev.hypervivopods.panel.utils.miuiStrongToast.data.HyperVivoPodsAction
import dev.hypervivopods.panel.utils.miuiStrongToast.data.PodParams
import java.io.IOException
import java.io.InputStream
import android.content.SharedPreferences
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

@SuppressLint("MissingPermission", "StaticFieldLeak")
object RfcommController {
    private const val TAG = "HyperVivoPods-RfcommController"
    private const val AUTO_RECONNECT_DELAY_MS = 120_000L
    private const val APP_UI_ACTIVE_TIMEOUT_MS = 75_000L
    /** How long after a Hi-Res write its bare 0x8403 ACK is still attributed to it. */
    private const val HI_RES_WRITE_WINDOW_MS = 2_000L
    /** Minimum spacing between two single-feature Hi-Res queries. */
    private const val HI_RES_QUERY_MIN_INTERVAL_MS = 300L
    private const val SPATIAL_HANDSHAKE_WAIT_MS = 750L
    /** vivo: pause between 0x0151 (SET) and 0x0251 (verify) so the buds finish switching codec. */
    private const val VIVO_LOW_LATENCY_VERIFY_DELAY_MS = 400L
    /** vivo: how long to wait for a 0x8151 / 0x8251 answer before calling the SET unanswered. */
    private const val VIVO_LOW_LATENCY_ACK_WAIT_MS = 800L
    /**
     * vivo gesture identities used on the wire between the watcher and the gesture page. They
     * match [GestureRow.wireAction]: 2 double tap, 5 long press, 6 triple press, 7 swipe volume.
     */
    private const val VIVO_TOUCH_UI_DOUBLE = 2
    private const val VIVO_TOUCH_UI_LONG = 5
    private const val VIVO_TOUCH_UI_TRIPLE = 6
    private const val VIVO_TOUCH_UI_SWIPE = 7
    /** Swipe is a per-ear on/off, expressed with the UI's OPPO-shaped ids (0 none / 7 volume). */
    private const val SWIPE_UI_OFF = 0
    private const val SWIPE_UI_ON = 7
    /** vivo gesture page row identities (`GestureRow.action`) used to pick the right command. */
    private const val GESTURE_ACTION_DOUBLE = 2
    private const val GESTURE_ACTION_TRIPLE = 3
    private const val GESTURE_ACTION_SWIPE = 5
    private const val CASE_BATTERY_REFRESH_DELAY_MS = 250L
    /**
     * How long a launched card counts as "on screen". Kept in sync with the popup's own
     * auto-dismiss timer (ConnectionPopupActivity.DISMISS_DELAY_MS = 8s) so that a lid open
     * right after the card faded out is treated as a fresh open instead of a refresh.
     */
    private const val CONNECTION_POPUP_VISIBLE_MS = 8_000L
    /**
     * Minimum gap between two card launches *while no card is on screen*. Only swallows the
     * multi-frame wiggle of a single physical flip; the real "one card per lid open" edge
     * detection lives in [VivoLidWatcher].
     *
     * This used to be 15s, which meant any second lid open within 15s was silently dropped and
     * the card had to fall back to the GAIA case-battery proxy (measured 3.0–3.7s later) — that
     * is exactly the lag seen on device.
     */
    private const val CONNECTION_POPUP_REFIRE_MS = 600L
    /**
     * vivo call touch has no query command, so the very first card has no value from the buds.
     * Show the factory default (both switches on: official ships 按一下接听/挂断 + 长按拒接
     * enabled) instead of "off", so that toggling one switch keeps the other bit as displayed.
     */
    private const val VIVO_CALL_DEFAULT_MODE = 0x03

    private class SpatialAudioSession(val socket: BluetoothSocket) {
        val supportsSpatialType = MutableStateFlow<Boolean?>(null)
    }

    // Basic Objects
    @Volatile
    private var socket: BluetoothSocket? = null
    @Volatile
    private var spatialAudioSession: SpatialAudioSession? = null
    @Volatile
    private var socketWithBattery: BluetoothSocket? = null
    @Volatile
    private var calibrationEngine: CalibrationEngine? = null
    @Volatile
    private var findEarbudsController: FindEarbudsController? = null
    private val writeLock = Any()
    private var mContext: Context? = null
    lateinit var mDevice: BluetoothDevice
    private lateinit var mPrefs: SharedPreferences

    private var scanToken: MediaRouter2.ScanToken? = null
    var routes: List<MediaRoute2Info> = listOf()
    private lateinit var mediaRouter: MediaRouter2
    // Accessed on the Bluetooth process's main thread.
    private var wearAudioRestoreRoute: MediaRoute2Info? = null

    // Status
    private var mShowedConnectedToast = false
    /** vivo: whether the last battery report carried a box (case) level. The box sleeps
     *  when the lid is closed, so absent -> present is a reliable GAIA-side lid-open proxy. */
    private var vivoCaseReporting = false
    /** Debounce so a flickering case reading cannot re-open the card repeatedly. */
    private var lastConnectionPopupAtMs = 0L
    /**
     * vivo only: timestamp of the last 0x8151 / 0x8251 answer to a low-latency SET.
     * 0 means "no answer yet", which lets [setGameMode] tell a silent buds from an accepted one.
     */
    private var vivoLowLatencyAckAtMs = 0L
    private var isConnected = false
    private var lastTempBatt = 0
    lateinit var currentBatteryParams: BatteryParams
    private var currentAnc: Int = 1
    /** -1 = unknown / not in smart mode; otherwise a [NoiseControlMode].ordinal of the
     *  level smart mode is currently auto-applying (light/medium/deep). */
    private var currentSmartAncLevel: Int = -1
    private var currentGameMode: Boolean = false
    /** vivo 0x0103 wear detection. Null until the buds report it, so the UI never shows a guess. */
    private var currentWearMonitor: Boolean? = null
    /** vivo 0x0152 hearing protection. Null until reported. */
    private var currentHearingProtection: Boolean? = null
    /** vivo 0x021C firmware / 0x021B model / 0x0215 serial. Queried once per connection
     *  because the buds never push them while idle. Null = not answered yet. */
    @Volatile
    private var vivoFirmwareVersion: String? = null
    @Volatile
    private var vivoModelName: String? = null
    @Volatile
    private var vivoSerialNumber: String? = null
    private var currentTransparencyVocalEnhancement: Boolean = false
    @Volatile
    private var currentSpatialAudioMode: Int = SpatialAudioMode.OFF
    /** -1 = unknown; otherwise the device protocol index of the selected preset. */
    private var currentEqPreset: Int = -1
    private var currentDeviceEqPresets: List<EqDevicePreset> = emptyList()
    private var currentDualDeviceConnection: Boolean = false
    @Volatile
    private var currentHiRes: Boolean = false
    /** True once the bud itself reported a Hi-Res state for this connection. */
    @Volatile
    private var hiResStateKnown: Boolean = false
    /** Throttle for the single-feature 0x010D Hi-Res query. */
    @Volatile
    private var lastHiResQueryMs: Long = 0L
    /** When the last Hi-Res write left; the bare 0x8403 ACK is matched against this window. */
    @Volatile
    private var lastHiResWriteMs: Long = 0L
    private var autoGameModeEnabled: Boolean = false
    private var gameModeFeatureId: Int = GameModeFeature.MAIN
    private var lastGameModeStatusUpdateMs: Long = 0L
    private var autoGameModeJob: kotlinx.coroutines.Job? = null
    private var lastKnownCaseBattery: Int = 0
    private var lastKnownCaseCharging: Boolean = false
    private var pendingInitialCaseBattery: BatteryParser.BatteryInfo? = null
    private var cachedDeviceName: String = ""
    @Volatile
    private var currentProductId: String? = null
    @Volatile
    private var artworkColor: Int? = null
    @Volatile
    private var artworkConnectedAt = 0L
    private var receiverRegistered = false
    private var routeScanStarted = false
    private var appUiActive = false
    private var appUiActiveUntilMs = 0L
    @Volatile
    private var connectionPopupUpdatesUntilMs = 0L

    data class StatusSnapshot(
        val battery: BatteryParams?,
        val anc: Int,
        val transparencyVocalEnhancement: Boolean,
        val address: String?,
        val deviceName: String?,
        val productId: String?,
        val connected: Boolean,
        val connecting: Boolean,
        val reconnectPending: Boolean,
    )

    // RFCOMM jobs
    private var connectionJob: kotlinx.coroutines.Job? = null
    private var reconnectJob: kotlinx.coroutines.Job? = null
    private var readerJob: kotlinx.coroutines.Job? = null
    private var caseBatteryRefreshJob: kotlinx.coroutines.Job? = null
    private val reconnectAttempts = AtomicInteger(0)
    private var reconnectPending = false
    private val OPPO_RFCOMM_UUID: UUID = UUID.fromString("0000079A-D102-11E1-9B23-00025B00A5A5")

    /** True while the tracked device is a vivo/iQOO TWS bud speaking GAIA, not OPPO AA frames. */
    @Volatile
    private var isVivoDevice: Boolean = false

    /** Paired/connected devices from the vivo multi-device (dual connection) report. */
    @Volatile
    private var vivoMultiDevices: List<VivoProtocol.MultiDevice> = emptyList()

    private fun detectVivo(device: BluetoothDevice? = null): Boolean {
        val dev = device ?: (if (::mDevice.isInitialized) mDevice else null) ?: return false
        return isVivoEarphoneName(dev.name ?: dev.alias ?: cachedDeviceName)
    }

    /**
     * Install bundled, model-correct vivo earbud artwork into the shared EarphonePref so
     * every consumer (App hero, system settings island, MiLink, connection popup) shows
     * the right vivo image instead of the default OPPO one. Models without bundled art
     * fall back to Air3 Pro. Only fills slots that are still empty.
     */
    private fun installVivoBuiltinArtwork(
        context: Context,
        prefs: SharedPreferences,
        address: String,
        name: String,
    ) {
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val moduleContext = context.createPackageContext(
                    "dev.hypervivopods.panel", Context.CONTEXT_IGNORE_SECURITY,
                )
                fun bytes(resId: Int): ByteArray = moduleContext.resources.openRawResource(resId).use { it.readBytes() }
                val artwork = dev.hypervivopods.panel.artwork.VivoArtwork.resIdsFor(name)
                val images = mapOf(
                    PodImageResource.BOX to bytes(artwork.box),
                    PodImageResource.LEFT to bytes(artwork.left),
                    PodImageResource.RIGHT to bytes(artwork.right),
                )
                PodImagePrefs.saveImageBytes(
                    context = context,
                    prefs = prefs,
                    service = null,
                    address = address,
                    name = name,
                    images = images,
                    onlyMissing = true,
                )
                Log.i(TAG, "VIVO_ARTWORK_INSTALLED addr=$address")
            }.onFailure { e ->
                Log.w(TAG, "install vivo artwork failed: ${e.message}")
            }
        }
    }

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(p0: Context?, p1: Intent?) {
            handleUIEvent(p1!!)
        }
    }

    private fun changeUIAncStatus(status: Int) {
        if (status < 1 || status > 8) return
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_ANC_CHANGED) {
            if (::mDevice.isInitialized) this.putExtra("address", mDevice.address)
            this.putExtra("status", status)
        }
        sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_ANC_CHANGED) {
            putExtra("status", status)
        }
    }

    private fun changeUIBatteryStatus(status: BatteryParams) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_BATTERY_CHANGED, forConnectionPopup = true) {
            if (::mDevice.isInitialized) this.putExtra("address", mDevice.address)
            this.putExtra("status", status)
            putBatteryExtras(status)
        }
        sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_BATTERY_CHANGED) {
            putExtra("status", status)
            putBatteryExtras(status)
        }
    }

    private var currentWearStatus = WearStatus()

    /** vivo 查找耳机状态（0x0120 没有独立 controller 跟踪，由发送结果与 0x8120 上报维护）。 */
    @Volatile
    private var currentVivoFindState: FindEarbudsState = FindEarbudsState.IDLE

    private fun changeUIWearStatus(status: WearStatus, caseBatteryUnavailable: Boolean = false) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_WEAR_STATUS_CHANGED) {
            if (::mDevice.isInitialized) this.putExtra("address", mDevice.address)
            putWearStatusExtras(status)
        }
        sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_WEAR_STATUS_CHANGED) {
            putWearStatusExtras(status)
            if (caseBatteryUnavailable) putExtra(HyperVivoPodsAction.EXTRA_CASE_BATTERY_UNAVAILABLE, true)
        }
    }

    private fun changeUIGameModeStatus(enabled: Boolean) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_GAME_MODE_CHANGED) {
            if (::mDevice.isInitialized) putExtra("address", mDevice.address)
            this.putExtra("enabled", enabled)
        }
        sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_GAME_MODE_CHANGED) {
            putExtra("enabled", enabled)
        }
    }

    private fun changeUITransparencyVocalEnhancementStatus(enabled: Boolean) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED) {
            this.putExtra("enabled", enabled)
        }
        sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED) {
            putExtra("enabled", enabled)
        }
    }

    private fun changeUISpatialAudioStatus(mode: Int) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED, forConnectionPopup = true) {
            putExtra("mode", mode)
        }
        sendMiLinkStatus(HyperVivoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED) {
            putExtra("mode", mode)
        }
    }

    private fun broadcastSpatialAudioCapability() {
        if (!::mDevice.isInitialized) return
        val productId = currentProductId
        sendMiLinkStatus(HyperVivoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CAPABILITY_CHANGED) {
            putExtra(HyperVivoPodsAction.EXTRA_SUPPORTS_SPATIAL_AUDIO, currentCapabilities().spatialAudioSupported)
            putExtra("product_id", productId)
        }
    }

    private fun sendMiLinkStatus(action: String, fill: Intent.() -> Unit = {}) =
        sendExternalPodsStatusBroadcast(action, listOf("com.milink.service"), fill)

    private fun changeUIEqPreset(presetId: Int) {
        val fill: Intent.() -> Unit = {
            this.putExtra("preset", presetId)
            putExtra("preset_ids", currentCapabilities().eqPresets.map { it.id }.toIntArray())
            putExtra("preset_names", currentCapabilities().eqPresets.map { it.name }.toTypedArray())
            putExtra(
                HyperVivoPodsAction.EXTRA_EQ_ENTRIES_JSON,
                Json.encodeToString(ListSerializer(EqDevicePreset.serializer()), currentDeviceEqPresets),
            )
        }
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_EQ_PRESET_CHANGED, fill = fill)
        // 系统设置页的「DeepX 立体声效」也要跟随 App/耳机状态刷新。
        sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_EQ_PRESET_CHANGED, listOf("com.android.settings"), fill)
    }

    private fun changeUISmartAncLevel(ordinal: Int) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_SMART_ANC_LEVEL_CHANGED) {
            this.putExtra("ordinal", ordinal)
        }
    }

    private fun changeUIDualDeviceConnectionStatus(enabled: Boolean) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_DUAL_DEVICE_CONNECTION_CHANGED) {
            this.putExtra("enabled", enabled)
        }
        sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_DUAL_DEVICE_CONNECTION_CHANGED, listOf("com.android.settings")) {
            putExtra("enabled", enabled)
        }
    }

    private fun changeUIHiResStatus(enabled: Boolean) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_HI_RES_CHANGED) {
            if (::mDevice.isInitialized) putExtra("address", mDevice.address)
            this.putExtra("enabled", enabled)
        }
    }

    fun handleUIEvent(intent: Intent) {
        when (intent.action) {
            HyperVivoPodsAction.ACTION_PODS_UI_INIT -> {
                markAppUiActive()
                Log.i(TAG, "UI Init")
                changeUIConnectionState(currentConnectionState())
                if (::currentBatteryParams.isInitialized)
                    changeUIBatteryStatus(currentBatteryParams)
                changeUIWearStatus(currentWearStatus)
                changeUIAncStatus(currentAnc)
                changeUISmartAncLevel(currentSmartAncLevel)
                changeUIGameModeStatus(currentGameMode)
                changeUITransparencyVocalEnhancementStatus(currentTransparencyVocalEnhancement)
                changeUISpatialAudioStatus(currentSpatialAudioMode)
                broadcastSpatialAudioCapability()
                changeUIEqPreset(currentEqPreset)
                changeUIDualDeviceConnectionStatus(currentDualDeviceConnection)
                // 系统设置页镜像的 vivo 开关状态，打开页面时补发一次。
                currentWearMonitor?.let {
                    changeUIVivoSwitch(HyperVivoPodsAction.ACTION_PODS_WEAR_MONITOR_CHANGED, it)
                }
                currentHearingProtection?.let {
                    changeUIVivoSwitch(HyperVivoPodsAction.ACTION_PODS_HEARING_PROTECTION_CHANGED, it)
                }
                if (isVivoDevice) {
                    // Show the cached list immediately, then ask the buds for the real one:
                    // pairings can change on another phone while our UI is closed.
                    broadcastVivoMultiDevices()
                    refreshVivoMultiDevices("ui init")
                    // No query command exists for 0x0150, so replay what the last ACK told us
                    // (or the factory default) or the two call switches would start blank.
                    broadcastVivoCallTouch()
                }
                changeUIHiResStatus(currentHiRes)
                if (::mDevice.isInitialized) {
                    val findState = if (isVivoDevice) currentVivoFindState else findEarbudsController?.state ?: FindEarbudsState.IDLE
                    broadcastFindEarbudsState(mDevice.address, findState)
                }
                calibrationEngine?.let { broadcastCalibrationState(it.state.value) }
                if (::mDevice.isInitialized && currentConnectionState() == "connected") {
                    sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_CONNECTED) {
                        this.putExtra("address", mDevice.address)
                        this.putExtra("device_name", mDevice.name ?: cachedDeviceName)
                        this.putExtra("product_id", currentProductId)
                        this.putExtra("artwork_color", artworkColor ?: -1)
                    }
                    sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_CONNECTED) {
                        putExtra("device_name", mDevice.name ?: cachedDeviceName)
                    }
                }
            }
            HyperVivoPodsAction.ACTION_PODS_UI_CLOSED -> {
                appUiActive = false
                appUiActiveUntilMs = 0L
                Log.i(TAG, "UI Closed")
            }
            HyperVivoPodsAction.ACTION_CALIBRATION_COMMAND -> handleCalibrationCommand(intent)
            HyperVivoPodsAction.ACTION_ANC_SELECT -> {
                val status = intent.getIntExtra("status", 0)
                setANCMode(status)
            }
            HyperVivoPodsAction.ACTION_REFRESH_STATUS -> {
                if (isConnected) {
                    sendMiLinkStatus(HyperVivoPodsAction.ACTION_PODS_GAME_MODE_CHANGED) {
                        putExtra("enabled", currentGameMode)
                    }
                }
                broadcastSpatialAudioCapability()
                sendMiLinkStatus(HyperVivoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED) {
                    putExtra("mode", currentSpatialAudioMode)
                }
                if (::mDevice.isInitialized && currentConnectionState() == "connected") {
                    val findState = if (isVivoDevice) currentVivoFindState else findEarbudsController?.state ?: FindEarbudsState.IDLE
                    broadcastFindEarbudsState(mDevice.address, findState)
                }
                queryStatus(immediateReconnect = true)
            }
            HyperVivoPodsAction.ACTION_WEAR_MONITOR_SET -> {
                val address = intent.getStringExtra("address")
                if (address != null && (!::mDevice.isInitialized || !mDevice.address.equals(address, ignoreCase = true))) return
                if (intent.hasExtra("enabled")) setVivoWearMonitor(intent.getBooleanExtra("enabled", false))
            }
            HyperVivoPodsAction.ACTION_HEARING_PROTECTION_SET -> {
                val address = intent.getStringExtra("address")
                if (address != null && (!::mDevice.isInitialized || !mDevice.address.equals(address, ignoreCase = true))) return
                if (intent.hasExtra("enabled")) setVivoHearingProtection(intent.getBooleanExtra("enabled", false))
            }
            HyperVivoPodsAction.ACTION_VIVO_CALL_TOUCH_SET -> {
                val address = intent.getStringExtra("address")
                if (address != null && (!::mDevice.isInitialized || !mDevice.address.equals(address, ignoreCase = true))) return
                if (intent.hasExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_ANSWER)) {
                    setVivoCallTouch(
                        intent.getBooleanExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_ANSWER, false),
                        intent.getBooleanExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_REJECT, false),
                    )
                }
            }
            HyperVivoPodsAction.ACTION_GAME_MODE_SET -> {
                val address = intent.getStringExtra("address")
                if (address != null && (!::mDevice.isInitialized || !mDevice.address.equals(address, ignoreCase = true))) return
                if (intent.hasExtra("enabled")) {
                    setGameMode(intent.getBooleanExtra("enabled", false))
                } else if (intent.getBooleanExtra("toggle", false)) {
                    setGameMode(!currentGameMode)
                }
            }
            HyperVivoPodsAction.ACTION_AUTO_GAME_MODE_CHANGED -> {
                autoGameModeEnabled = intent.getBooleanExtra("enabled", autoGameModeEnabled)
                Log.d(TAG, "Auto game mode synced: $autoGameModeEnabled")
                if (autoGameModeEnabled) scheduleAutoGameModeOnConnect(waitForProductId = currentProductId == null)
                else autoGameModeJob?.cancel()
            }
            HyperVivoPodsAction.ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET -> {
                val enabled = intent.getBooleanExtra("enabled", false)
                setTransparencyVocalEnhancement(enabled)
            }
            HyperVivoPodsAction.ACTION_SPATIAL_AUDIO_SET -> {
                val address = intent.getStringExtra("address")
                if (address != null &&
                    (!::mDevice.isInitialized || !mDevice.address.equals(address, ignoreCase = true))
                ) return
                val mode = intent.getIntExtra("mode", SpatialAudioMode.OFF)
                setSpatialAudioMode(mode)
            }
            HyperVivoPodsAction.ACTION_EQ_PRESET_SET -> {
                val preset = intent.getIntExtra("preset", -1)
                if (preset >= 0) setEqPreset(preset)
            }
            HyperVivoPodsAction.ACTION_EQ_PRESET_SAVE -> {
                saveEqPreset(
                    id = intent.getIntExtra("id", 0),
                    name = intent.getStringExtra("name").orEmpty(),
                    frequencies = intent.getIntegerArrayListExtra("frequencies")?.toList().orEmpty(),
                    gains = intent.getIntegerArrayListExtra("gains")?.toList().orEmpty(),
                    minValue = intent.getIntExtra("min_value", -6),
                    maxValue = intent.getIntExtra("max_value", 6),
                )
            }
            HyperVivoPodsAction.ACTION_EQ_PRESET_DELETE -> {
                val entries = runCatching {
                    Json.decodeFromString(
                        ListSerializer(EqDevicePreset.serializer()),
                        intent.getStringExtra(HyperVivoPodsAction.EXTRA_EQ_ENTRIES_JSON).orEmpty(),
                    )
                }.getOrDefault(emptyList())
                entries.firstOrNull()?.let(::deleteEqPreset)
            }
            HyperVivoPodsAction.ACTION_GESTURE_COMMAND -> handleGestureCommand(intent)
            HyperVivoPodsAction.ACTION_DEVICE_INFO_REFRESH -> refreshVivoDeviceInfo()
            HyperVivoPodsAction.ACTION_FIND_EARBUDS_SET -> {
                val address = intent.getStringExtra("address")
                val reply = intent.getParcelableExtra(
                    HyperVivoPodsAction.EXTRA_FIND_EARBUDS_RESULT_RECEIVER, ResultReceiver::class.java,
                )
                val ring = if (intent.getBooleanExtra("toggle", false)) {
                    val state = if (isVivoDevice) {
                        currentVivoFindState
                    } else {
                        findEarbudsController?.state ?: FindEarbudsState.IDLE
                    }
                    state != FindEarbudsState.RINGING && state != FindEarbudsState.STARTING
                } else {
                    intent.getBooleanExtra("ring", false)
                }
                if (isVivoDevice) {
                    if (!::mDevice.isInitialized ||
                        !mDevice.address.equals(address, ignoreCase = true) ||
                        currentConnectionState() != "connected"
                    ) {
                        reply?.send(Activity.RESULT_CANCELED, null)
                        return
                    }
                    val vivoAddress = mDevice.address
                    val pendingState = if (ring) FindEarbudsState.STARTING else FindEarbudsState.STOPPING
                    currentVivoFindState = pendingState
                    broadcastFindEarbudsState(vivoAddress, pendingState)
                    CoroutineScope(Dispatchers.IO).launch {
                        val success = try {
                            sendPacketSafe(
                                VivoProtocol.setFind(ring, VivoProtocol.versionForModel(cachedDeviceName)),
                                "vivo find earbuds",
                            )
                            true
                        } catch (e: IOException) {
                            Log.e(TAG, "vivo find earbuds failed", e)
                            false
                        }
                        // The RX 0x0120 report will correct this state too; publish immediately
                        // so the UI button does not stay stuck in STARTING/STOPPING.
                        val finalState = if (success) {
                            if (ring) FindEarbudsState.RINGING else FindEarbudsState.IDLE
                        } else {
                            FindEarbudsState.IDLE
                        }
                        currentVivoFindState = finalState
                        broadcastFindEarbudsState(vivoAddress, finalState, failed = !success)
                        reply?.send(if (success) Activity.RESULT_OK else Activity.RESULT_CANCELED, null)
                    }
                    return
                }
                val controller = findEarbudsController?.takeIf {
                    ::mDevice.isInitialized && mDevice.address.equals(address, ignoreCase = true) &&
                    currentConnectionState() == "connected" && currentCapabilities().findEarbudsSupported
                }
                if (controller == null) {
                    reply?.send(Activity.RESULT_CANCELED, null)
                } else {
                    controller.setRinging(ring) { success ->
                        reply?.send(if (success) Activity.RESULT_OK else Activity.RESULT_CANCELED, null)
                    }
                }
            }
            HyperVivoPodsAction.ACTION_DUAL_DEVICE_CONNECTION_SET -> {
                val enabled = intent.getBooleanExtra("enabled", false)
                setDualDeviceConnection(enabled)
            }
            HyperVivoPodsAction.ACTION_MULTI_DEVICE_REMOVE -> {
                val address = intent.getStringExtra(HyperVivoPodsAction.EXTRA_MULTI_DEVICE_ADDRESS)
                if (isVivoDevice && !address.isNullOrBlank()) removeVivoMultiDevice(address)
            }
            HyperVivoPodsAction.ACTION_MULTI_DEVICE_CONNECT -> {
                val address = intent.getStringExtra(HyperVivoPodsAction.EXTRA_MULTI_DEVICE_ADDRESS)
                val connected = intent.getBooleanExtra(HyperVivoPodsAction.EXTRA_MULTI_DEVICE_CONNECTED, false)
                if (isVivoDevice && !address.isNullOrBlank()) setVivoDeviceConnectState(address, connected)
            }
            HyperVivoPodsAction.ACTION_MULTI_DEVICES_REFRESH -> {
                if (isVivoDevice) refreshVivoMultiDevices("ui request")
            }
            HyperVivoPodsAction.ACTION_HI_RES_SET -> {
                val enabled = intent.getBooleanExtra("enabled", false)
                setHiRes(enabled)
            }
            HyperVivoPodsAction.ACTION_CYCLE_ANC -> {
                cycleAnc()
            }
            HyperVivoPodsAction.ACTION_CONFIG_CHANGED -> {
                ConfigManager.refreshFromPrefs(mPrefs)
                if (!ConfigManager.current().autoSwitchAudioOutput) {
                    wearAudioRestoreRoute = null
                }
                Log.d(TAG, "Config synced")
                if (!currentCapabilities().adaptiveSupported && currentAnc == 4) {
                    setANCMode(2)
                }
            }
            HyperVivoPodsAction.ACTION_RFCOMM_LOG_CONNECT -> {
                if (!RfcommLog.isEnabled()) {
                    RfcommLog.setEnabled(true, mContext)
                }
            }
            HyperVivoPodsAction.ACTION_RFCOMM_LOG_DISCONNECT -> {
                RfcommLog.setEnabled(false)
            }
            HyperVivoPodsAction.ACTION_RFCOMM_LOG_CLEAR -> {
                RfcommLog.clear()
            }
            HyperVivoPodsAction.ACTION_RFCOMM_DEBUG_SEND -> {
                val hex = intent.getStringExtra("hex").orEmpty()
                sendDebugHex(hex)
            }
            // 调试：抓耳机开盖瞬间的 BLE 广播，结果以 BLE_ADV 前缀写入日志。
            HyperVivoPodsAction.ACTION_BLE_ADV_SNIFF -> {
                val durationMs = intent.getIntExtra("duration_ms", 60_000)
                BleAdvSniffer.start(durationMs.toLong().coerceIn(5_000L, 600_000L))
            }
        }
    }

    fun currentStatusSnapshot(): StatusSnapshot {
        return StatusSnapshot(
            battery = if (::currentBatteryParams.isInitialized) currentBatteryParams else null,
            anc = currentAnc,
            transparencyVocalEnhancement = currentTransparencyVocalEnhancement,
            address = if (::mDevice.isInitialized) mDevice.address else null,
            deviceName = if (::mDevice.isInitialized) mDevice.name ?: cachedDeviceName else cachedDeviceName.takeIf { it.isNotEmpty() },
            productId = currentProductId,
            connected = isConnected && socket != null,
            connecting = connectionJob?.isActive == true,
            reconnectPending = reconnectPending,
        )
    }

    private fun currentConnectionState(): String = when {
        isConnected && socket != null && socket === socketWithBattery -> "connected"
        connectionJob?.isActive == true || reconnectPending -> "connecting"
        isConnected && socket != null -> "connecting"
        else -> "disconnected"
    }

    private fun changeUIConnectionState(state: String) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_CONNECTION_STATE_CHANGED) {
            if (::mDevice.isInitialized) {
                putExtra("address", mDevice.address)
                putExtra("device_name", mDevice.name ?: cachedDeviceName)
            }
            putExtra("state", state)
        }
    }

    private fun sendAppStatusBroadcast(
        action: String,
        forConnectionPopup: Boolean = false,
        force: Boolean = false,
        fill: Intent.() -> Unit = {},
    ) {
        val ctx = mContext ?: return
        val popupNeedsUpdates = forConnectionPopup && SystemClock.elapsedRealtime() < connectionPopupUpdatesUntilMs
        if (!force && !isAppUiActive() && !popupNeedsUpdates) return
        Intent(action).apply {
            fill()
            this.`package` = BuildConfig.APPLICATION_ID
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            ctx.sendBroadcast(this)
        }
    }

    private fun isAppUiActive(): Boolean {
        if (!appUiActive) return false
        if (SystemClock.elapsedRealtime() <= appUiActiveUntilMs) return true
        appUiActive = false
        appUiActiveUntilMs = 0L
        Log.d(TAG, "app UI active timeout, stop app status broadcasts")
        return false
    }

    private fun markAppUiActive() {
        appUiActive = true
        appUiActiveUntilMs = SystemClock.elapsedRealtime() + APP_UI_ACTIVE_TIMEOUT_MS
    }


    fun miuiRefreshPayload(battery: BatteryParams?, anc: Int, transparencyVocalEnhancement: Boolean = false): String {
        val values = MutableList(16) { "" }
        values[0] = miuiBatteryValue(battery?.left)
        values[1] = miuiBatteryValue(battery?.right)
        values[2] = miuiBatteryValue(battery?.case)
        values[7] = miuiAncLevel(anc, transparencyVocalEnhancement)
        values[8] = "true"
        values[11] = "00"
        values[13] = "00"
        values[14] = "00"
        return values.joinToString(",")
    }

    private fun miuiBatteryValue(params: PodParams?): String {
        if (params?.isConnected != true) return "255"
        val value = params.battery.coerceIn(0, 100)
        return (if (params.isCharging) value or 128 else value).toString()
    }

    private fun miuiAncLevel(anc: Int, transparencyVocalEnhancement: Boolean): String {
        // MIUI level codes are not ordered like OPPO payloads:
        // 0103=Smart, 0101=Light, 0100=Medium, 0102=Deep, 0201=Transparency vocal enhancement.
        return when (anc) {
            5 -> "0103"
            6 -> "0101"
            7 -> "0100"
            8 -> "0102"
            3 -> if (transparencyVocalEnhancement) "0201" else "0200"
            else -> "0000"
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    fun handleBatteryChanged(result: BatteryParser.BatteryResult, partialReport: Boolean = false) {
        val initialToast = !mShowedConnectedToast
        val caseReading = result.case ?: pendingInitialCaseBattery.takeIf { initialToast && partialReport }
        // vivo GAIA has no explicit lid event. The box stops reporting (sleeps) while the
        // lid is shut and its level reappears on the next open, so absent -> present is a
        // reliable lid-open proxy. That lets us re-show the AirPods-style card on every
        // open even when the buds never dropped the RFCOMM link. A present -> absent
        // transition closes the card early.
        val nowMs = SystemClock.elapsedRealtime()
        // The BLE advertisement is the fast path; it already popped the card a few milliseconds
        // after the lid moved. Only treat the box-level edge as a lid open when nothing is on
        // screen, otherwise every GAIA report would re-launch the activity underneath the user.
        val popupVisible = connectionPopupUpdatesUntilMs > nowMs
        val vivoLidJustOpened = isVivoDevice && caseReading != null && !vivoCaseReporting &&
            !popupVisible &&
            (lastConnectionPopupAtMs == 0L ||
                nowMs - lastConnectionPopupAtMs >= CONNECTION_POPUP_REFIRE_MS)
        val vivoLidJustClosed = isVivoDevice && caseReading == null && vivoCaseReporting
        if (isVivoDevice) vivoCaseReporting = caseReading != null
        if (vivoLidJustClosed && connectionPopupUpdatesUntilMs > nowMs) {
            dismissConnectionPopup()
        }
        val shouldShowToast = initialToast || vivoLidJustOpened
        val left = PodParams(
            result.left?.level ?: 0,
            result.left?.isCharging == true,
            result.left != null,
            0
        )
        val right = PodParams(
            result.right?.level ?: 0,
            result.right?.isCharging == true,
            result.right != null,
            0
        )
        val case = if (caseReading != null) {
            lastKnownCaseBattery = caseReading.level
            lastKnownCaseCharging = caseReading.isCharging
            PodParams(
                caseReading.level,
                caseReading.isCharging,
                true,
                0
            )
        } else {
            PodParams(
                lastKnownCaseBattery,
                lastKnownCaseCharging,
                false,
                0
            )
        }

        Log.v(TAG, "batt left ${left.battery} ${left.isCharging} right ${right.battery} ${right.isCharging} case ${case.battery} ${case.isCharging}")

        if (shouldShowToast) {
            // Some buds report the box first when the lid opens, then send their own levels.
            val hasValidData = (left.isConnected && left.battery in 1..100) ||
                    (right.isConnected && right.battery in 1..100)
            if (!hasValidData) {
                pendingInitialCaseBattery = caseReading?.takeIf { it.level in 0..100 }
                return
            }
            pendingInitialCaseBattery = null
        }

        val batteryParams = BatteryParams(left, right, case)
        currentBatteryParams = batteryParams

        val activeSocket = socket
        if (activeSocket != null && socketWithBattery !== activeSocket) {
            socketWithBattery = activeSocket
            changeUIConnectionState("connected")
            sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_CONNECTED) {
                putExtra("address", mDevice.address)
                putExtra("device_name", mDevice.name ?: cachedDeviceName)
                putExtra("product_id", currentProductId)
                putExtra("artwork_color", artworkColor ?: -1)
            }
        }
        if (shouldShowToast) {
            sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_CONNECTED) {
                putExtra("device_name", mDevice.name ?: cachedDeviceName)
                putExtra("product_id", currentProductId)
            }
            if (vivoLidJustOpened) Log.i(TAG, "VIVO_LID_OPEN re-show connection popup")
            showConnectionPopup(batteryParams)
            mShowedConnectedToast = true
            lastConnectionPopupAtMs = nowMs
        }
        MiuiStrongToastUtil.showPodsNotificationByMiuiBt(
            mContext ?: return, batteryParams, mDevice, onConnection = shouldShowToast, partialReport = partialReport,
        )
        changeUIBatteryStatus(batteryParams)

        lastTempBatt = if (left.isConnected && right.isConnected)
            minOf(left.battery, right.battery)
        else if (left.isConnected)
            left.battery
        else if (right.isConnected)
            right.battery
        else SystemApisUtils.BATTERY_LEVEL_UNKNOWN

        setRegularBatteryLevel(lastTempBatt)
    }

    private val routeCallback = object : MediaRouter2.RouteCallback() {
        override fun onRoutesUpdated(routes: List<MediaRoute2Info>) {
            Log.v(TAG, "routes updated: $routes")
            this@RfcommController.routes = routes
        }
    }

    private fun startRoutesScan() {
        if (routeScanStarted) return
        val executor = Executor { p0 ->
            CoroutineScope(Dispatchers.IO).launch { p0?.run() }
        }
        val preferredFeature = listOf(MediaRoute2Info.FEATURE_LIVE_AUDIO, MediaRoute2Info.FEATURE_LIVE_VIDEO)
        mediaRouter.registerRouteCallback(executor, routeCallback, RouteDiscoveryPreference.Builder(preferredFeature, true).build())
        scanToken = mediaRouter.requestScan(MediaRouter2.ScanRequest.Builder().build())
        routeScanStarted = true
    }

    private fun stopRoutesScan() {
        scanToken?.let { mediaRouter.cancelScanRequest(it) }
        if (routeScanStarted) {
            mediaRouter.unregisterRouteCallback(routeCallback)
            routeScanStarted = false
        }
    }

    private fun updateWearAudioOutput(previous: WearStatus, current: WearStatus) {
        if (!ConfigManager.current().autoSwitchAudioOutput) return
        val wearing = current.left == WearState.WEARING || current.right == WearState.WEARING
        val previouslyWearing = previous.left == WearState.WEARING || previous.right == WearState.WEARING
        val bothOut = current.left != null && current.right != null && !wearing
        val previouslyBothOut = previous.left != null && previous.right != null && !previouslyWearing
        if (!(wearing && !previouslyWearing) && !(bothOut && !previouslyBothOut)) return

        val context = mContext ?: return
        val activeSocket = socket ?: return
        context.mainExecutor.execute {
            if (socket !== activeSocket || !ConfigManager.current().autoSwitchAudioOutput) return@execute
            runCatching {
                val controller = mediaRouter.systemController
                val selected = controller.selectedRoutes.singleOrNull() ?: return@execute
                val systemRoutes = (controller.transferableRoutes + mediaRouter.routes)
                    .filter { it.isSystemRoute }
                    .distinctBy { it.id }
                if (wearing) {
                    val original = wearAudioRestoreRoute ?: return@execute
                    // Respect manual transfers to another output while the earbuds are out.
                    if (selected.type == MediaRoute2Info.TYPE_BUILTIN_SPEAKER || selected.id == original.id) {
                        val headset = systemRoutes.firstOrNull { it.id == original.id }
                            ?: findWearHeadsetRoute(systemRoutes)
                            ?: return@execute
                        mediaRouter.transferTo(headset)
                    }
                    wearAudioRestoreRoute = null
                } else {
                    val headset = findWearHeadsetRoute(systemRoutes + selected) ?: return@execute
                    if (selected.id != headset.id) return@execute
                    val speaker = systemRoutes.firstOrNull { it.type == MediaRoute2Info.TYPE_BUILTIN_SPEAKER }
                        ?: return@execute
                    mediaRouter.transferTo(speaker)
                    wearAudioRestoreRoute = headset
                }
            }.onFailure { Log.w(TAG, "Unable to switch media output for wear status: ${it.message}") }
        }
    }

    private fun findWearHeadsetRoute(routes: List<MediaRoute2Info>): MediaRoute2Info? {
        val headsetRoutes = routes.filter {
            it.isSystemRoute && it.type in setOf(
                MediaRoute2Info.TYPE_BLUETOOTH_A2DP,
                MediaRoute2Info.TYPE_BLE_HEADSET,
                MediaRoute2Info.TYPE_HEARING_AID,
            )
        }.distinctBy { it.id }
        val byAddress = headsetRoutes.firstOrNull { route ->
            val address = runCatching { callMethod(route, "getAddress") as? String }.getOrNull()
            address.equals(mDevice.address, ignoreCase = true)
        }
        if (byAddress != null) return byAddress
        // A grouped LE Audio route can use a different address than the RFCOMM device.
        val names = listOfNotNull(mDevice.alias, mDevice.name).filter { it.isNotBlank() }
        return headsetRoutes.singleOrNull { it.name.toString() in names }
    }

    private suspend fun connectRfcommSocket(
        device: BluetoothDevice,
        preferredUuid: UUID?,
    ): Pair<BluetoothSocket, UUID> {
        val connectionContext = currentCoroutineContext()
        val candidates = if (isVivoDevice) {
            listOf(VivoProtocol.RFCOMM_UUID, preferredUuid).filterNotNull().distinct()
        } else {
            listOfNotNull(preferredUuid, OPPO_RFCOMM_UUID).distinct()
        }
        var previousFailure: IOException? = null
        for (uuid in candidates) {
            connectionContext.ensureActive()
            try {
                Log.d(TAG, "RFCOMM connecting via UUID $uuid")
                val candidate = device.createRfcommSocketToServiceRecord(uuid)
                try {
                    candidate.connect()
                    connectionContext.ensureActive()
                    return candidate to uuid
                } catch (failure: Exception) {
                    runCatching { candidate.close() }
                        .onFailure { closeFailure -> failure.addSuppressed(closeFailure) }
                    throw failure
                }
            } catch (failure: IOException) {
                connectionContext.ensureActive()
                Log.d(TAG, "RFCOMM failed via UUID $uuid: ${failure.message}")
                previousFailure?.let(failure::addSuppressed)
                previousFailure = failure
            }
        }
        throw checkNotNull(previousFailure)
    }

    fun isTrackingPod(device: BluetoothDevice? = null): Boolean =
        isConnected && (device == null || (::mDevice.isInitialized && mDevice.address == device.address))

    fun connectPod(context: Context, device: BluetoothDevice, prefs: SharedPreferences, appRequested: Boolean = false) {
        connectionJob?.cancel()
        reconnectJob?.cancel()
        readerJob?.cancel()
        closeSocketOnly()
        if (!::mDevice.isInitialized || mDevice.address != device.address) {
            currentSpatialAudioMode = SpatialAudioMode.OFF
            // Call touch is cached per buds because 0x0150 has no query; a different device must
            // not inherit the previous pair's switches.
            vivoCallMode = null
        }
        mContext = context
        mDevice = device
        mPrefs = prefs
        wearAudioRestoreRoute = null
        currentWearStatus = WearStatus()
        cachedDeviceName = device.name ?: device.alias.orEmpty()
        isVivoDevice = detectVivo(device)
        Log.i(TAG, "VIVO_PROTOCOL_MODE=${if (isVivoDevice) "GAIA" else "OPPO_AA"} name=$cachedDeviceName")
        // Persist a marker so PodImageProvider can serve built-in vivo artwork to system UI
        // instead of falling back to the default OPPO earbud image.
        runCatching {
            val key = "vivo_artwork_addresses"
            val existing = prefs.getString(key, "").orEmpty()
                .split(',').filter { it.isNotBlank() }.toMutableSet()
            if (isVivoDevice) existing.add(device.address.uppercase())
            else existing.remove(device.address.uppercase())
            prefs.edit().putString(key, existing.joinToString(",")).apply()
        }.getOrNull()
        if (isVivoDevice) installVivoBuiltinArtwork(context, prefs, device.address, cachedDeviceName)
        // vivo GAIA has no lid event. Watch the fast-pair BLE advertisement (company id 0x0837)
        // so a lid open is known the moment it happens, instead of waiting for GAIA's box level
        // to reappear. Scoped to the paired address, so the controller filters it for us.
        if (isVivoDevice) {
            VivoLidWatcher.onLidOpen = ::handleVivoAdvLidOpen
            VivoLidWatcher.onLidClose = ::handleVivoAdvLidClose
            VivoLidWatcher.start(device.address)
        } else {
            VivoLidWatcher.stop()
        }
        // A lid-open card may already have been shown from the BLE advertisement a moment before
        // the ACL link came up. Keeping the flag (and the card window) prevents the first GAIA
        // battery report from popping the same lid open a second time.
        val shownFromAdvertisement =
            connectionPopupUpdatesUntilMs > SystemClock.elapsedRealtime()
        mShowedConnectedToast = shownFromAdvertisement
        vivoCaseReporting = false
        if (!shownFromAdvertisement) {
            lastConnectionPopupAtMs = 0L
            currentBatteryParams = BatteryParams()
        }
        lastKnownCaseBattery = 0
        lastKnownCaseCharging = false
        pendingInitialCaseBattery = null
        currentProductId = null
        artworkColor = null
        artworkConnectedAt = System.currentTimeMillis()
        gameModeFeatureId = currentCapabilities().gameModeFeatureId
        if (appRequested) {
            markAppUiActive()
        }
        ConfigManager.refreshFromPrefs(mPrefs)
        autoGameModeEnabled = ConfigManager.autoGameMode()
        Log.d(TAG, "Adaptive support initial: ${currentCapabilities().adaptiveSupported}")
        Log.d(TAG, "Auto game mode initial: $autoGameModeEnabled")

        if (!receiverRegistered) {
            context.registerReceiver(broadcastReceiver, IntentFilter().apply {
                this.addAction(HyperVivoPodsAction.ACTION_ANC_SELECT)
                this.addAction(HyperVivoPodsAction.ACTION_CALIBRATION_COMMAND)
                this.addAction(HyperVivoPodsAction.ACTION_PODS_UI_INIT)
                this.addAction(HyperVivoPodsAction.ACTION_PODS_UI_CLOSED)
                this.addAction(HyperVivoPodsAction.ACTION_REFRESH_STATUS)
                this.addAction(HyperVivoPodsAction.ACTION_GAME_MODE_SET)
                this.addAction(HyperVivoPodsAction.ACTION_WEAR_MONITOR_SET)
                this.addAction(HyperVivoPodsAction.ACTION_HEARING_PROTECTION_SET)
                this.addAction(HyperVivoPodsAction.ACTION_VIVO_CALL_TOUCH_SET)
                this.addAction(HyperVivoPodsAction.ACTION_AUTO_GAME_MODE_CHANGED)
                this.addAction(HyperVivoPodsAction.ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET)
                this.addAction(HyperVivoPodsAction.ACTION_SPATIAL_AUDIO_SET)
                this.addAction(HyperVivoPodsAction.ACTION_EQ_PRESET_SET)
                this.addAction(HyperVivoPodsAction.ACTION_EQ_PRESET_SAVE)
                this.addAction(HyperVivoPodsAction.ACTION_EQ_PRESET_DELETE)
                this.addAction(HyperVivoPodsAction.ACTION_DUAL_DEVICE_CONNECTION_SET)
                this.addAction(HyperVivoPodsAction.ACTION_MULTI_DEVICE_REMOVE)
                this.addAction(HyperVivoPodsAction.ACTION_MULTI_DEVICE_CONNECT)
                this.addAction(HyperVivoPodsAction.ACTION_MULTI_DEVICES_REFRESH)
                this.addAction(HyperVivoPodsAction.ACTION_FIND_EARBUDS_SET)
                this.addAction(HyperVivoPodsAction.ACTION_GESTURE_COMMAND)
                this.addAction(HyperVivoPodsAction.ACTION_HI_RES_SET)
                this.addAction(HyperVivoPodsAction.ACTION_CYCLE_ANC)
                this.addAction(HyperVivoPodsAction.ACTION_CONFIG_CHANGED)
                this.addAction(HyperVivoPodsAction.ACTION_RFCOMM_LOG_CONNECT)
                this.addAction(HyperVivoPodsAction.ACTION_RFCOMM_LOG_DISCONNECT)
                this.addAction(HyperVivoPodsAction.ACTION_RFCOMM_LOG_CLEAR)
                this.addAction(HyperVivoPodsAction.ACTION_RFCOMM_DEBUG_SEND)
                this.addAction(HyperVivoPodsAction.ACTION_BLE_ADV_SNIFF)
                this.addAction(HyperVivoPodsAction.ACTION_DEVICE_INFO_REFRESH)
            }, Context.RECEIVER_EXPORTED)
            receiverRegistered = true
        }

        MediaControl.mContext = mContext
        mediaRouter = MediaRouter2.getInstance(mContext!!)
        startRoutesScan()

        isConnected = true
        broadcastSpatialAudioCapability()
        changeUIConnectionState("connecting")

        connectRfcomm(initialDelayMs = 500L)

    }

    private fun showConnectionPopup(battery: BatteryParams) {
        val context = mContext ?: return
        if (!ConnectionPopupPreferences.shouldShow(mPrefs, context.resources.configuration)) return
        val eventTime = SystemClock.elapsedRealtime()
        connectionPopupUpdatesUntilMs = eventTime + CONNECTION_POPUP_VISIBLE_MS
        val request = Intent(HyperVivoPodsAction.ACTION_PODS_CONNECTION_POPUP).apply {
            putExtra(HyperVivoPodsAction.EXTRA_CONNECTION_POPUP_EVENT_TIME, eventTime)
            putExtra("address", mDevice.address)
            putExtra("device_name", mDevice.name ?: cachedDeviceName)
            putExtra("product_id", currentProductId)
            putExtra("artwork_color", artworkColor ?: -1)
            putExtra("status", battery)
        }
        runCatching {
            context.startActivity(Intent(request).apply {
                setClassName(BuildConfig.APPLICATION_ID, "dev.hypervivopods.panel.ui.popup.ConnectionPopupActivity")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.onFailure { Log.w(TAG, "Could not launch connection popup from Bluetooth", it) }
        // Some ROMs silently block the background Activity launch. The receiver can use the app's own overlay grant.
        runCatching {
            context.sendBroadcast(Intent(request).apply {
                setClassName(BuildConfig.APPLICATION_ID, "dev.hypervivopods.panel.ui.popup.ConnectionPopupReceiver")
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }.onFailure { Log.w(TAG, "Could not deliver connection popup request", it) }
    }

    /** Close a currently shown connection card early (e.g. the vivo lid was shut again). */
    private fun dismissConnectionPopup() {
        val context = mContext ?: return
        connectionPopupUpdatesUntilMs = 0L
        runCatching {
            context.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_PODS_CONNECTION_POPUP_DISMISS).apply {
                `package` = BuildConfig.APPLICATION_ID
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }.onFailure { Log.w(TAG, "Could not dismiss connection popup", it) }
    }

    /**
     * vivo/iQOO lid opened — reported by the fast-pair BLE advertisement, which already carries
     * the three battery levels. The card is therefore shown before RFCOMM even connects, and
     * the later GAIA battery reports simply refresh it through [connectionPopupUpdatesUntilMs].
     */
    private fun handleVivoAdvLidOpen(adv: VivoAdv) {
        val context = mContext ?: return
        if (!::mPrefs.isInitialized) return
        val nowMs = SystemClock.elapsedRealtime()
        // The watcher already guarantees this is a real lid-open edge, so the only reason to stay
        // quiet is two edges inside the same finger movement. Note the old code also blocked for
        // 15s here, which is what pushed every follow-up lid open onto the slow GAIA path.
        val popupVisible = connectionPopupUpdatesUntilMs > nowMs
        if (!popupVisible && lastConnectionPopupAtMs != 0L &&
            nowMs - lastConnectionPopupAtMs < CONNECTION_POPUP_REFIRE_MS
        ) {
            return
        }
        if (!::mDevice.isInitialized || !mDevice.address.equals(adv.address, ignoreCase = true)) {
            val adapter = runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull() ?: return
            val device = runCatching { adapter.getRemoteDevice(adv.address) }.getOrNull() ?: return
            mDevice = device
            cachedDeviceName = device.name ?: cachedDeviceName
            isVivoDevice = true
            currentProductId = null
            artworkColor = null
        }
        val left = PodParams(adv.leftLevel, false, adv.leftLevel in 1..100, 0)
        val right = PodParams(adv.rightLevel, false, adv.rightLevel in 1..100, 0)
        val case = PodParams(adv.caseLevel, false, adv.caseLevel in 1..100, 0)
        val battery = BatteryParams(left, right, case)
        currentBatteryParams = battery
        if (popupVisible) {
            // Card is already on screen: push the advertisement levels into it instead of
            // re-launching the activity. BLE beats GAIA here, so the numbers snap in sooner.
            Log.i(
                TAG,
                "VIVO_LID_OPEN refresh visible card left=${adv.leftLevel} " +
                    "right=${adv.rightLevel} case=${adv.caseLevel}",
            )
            changeUIBatteryStatus(battery)
            return
        }
        Log.i(
            TAG,
            "VIVO_LID_OPEN card from BLE advertisement left=${adv.leftLevel} " +
                "right=${adv.rightLevel} case=${adv.caseLevel}",
        )
        showConnectionPopup(battery)
        mShowedConnectedToast = true
        lastConnectionPopupAtMs = nowMs
    }

    /** vivo/iQOO lid closed — take the card away immediately. */
    private fun handleVivoAdvLidClose(adv: VivoAdv) {
        if (connectionPopupUpdatesUntilMs > SystemClock.elapsedRealtime()) {
            Log.i(TAG, "VIVO_LID_CLOSED dismiss connection card state=0x${"%02x".format(adv.state)}")
            dismissConnectionPopup()
        }
    }

    private fun sendExternalPodsStatusBroadcast(
        action: String,
        targetPackages: List<String> = listOf("com.milink.service", "com.xiaomi.bluetooth", "com.android.settings"),
        fill: Intent.() -> Unit = {},
    ) {
        val ctx = mContext ?: return
        targetPackages.forEach { targetPackage ->
            Intent(action).apply {
                if (::mDevice.isInitialized) {
                    putExtra("address", mDevice.address)
                    putExtra("device_name", mDevice.name ?: cachedDeviceName)
                }
                fill()
                setPackage(targetPackage)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                ctx.sendBroadcast(this)
            }
        }
    }

    private fun Intent.putBatteryExtras(status: BatteryParams) {
        putExtra("left_battery", status.left?.battery ?: 0)
        putExtra("left_charging", status.left?.isCharging == true)
        putExtra("left_connected", status.left?.isConnected == true)
        putExtra("right_battery", status.right?.battery ?: 0)
        putExtra("right_charging", status.right?.isCharging == true)
        putExtra("right_connected", status.right?.isConnected == true)
        putExtra("case_battery", status.case?.battery ?: 0)
        putExtra("case_charging", status.case?.isCharging == true)
        putExtra("case_connected", status.case?.isConnected == true)
    }

    private fun Intent.putWearStatusExtras(status: WearStatus) {
        putExtra("left_wear_status", status.left?.value ?: -1)
        putExtra("right_wear_status", status.right?.value ?: -1)
        putExtra("case_wear_status", status.case?.value ?: -1)
    }

    private fun mergeWearStatus(current: WearStatus, update: WearStatus): WearStatus {
        return WearStatus(
            left = update.left ?: current.left,
            right = update.right ?: current.right,
            case = update.case ?: current.case
        )
    }

    private fun connectRfcomm(initialDelayMs: Long = 0L) {
        connectionJob?.cancel()
        connectionJob = CoroutineScope(Dispatchers.IO).launch {
            if (initialDelayMs > 0) delay(initialDelayMs)
            if (!isConnected || !::mDevice.isInitialized) return@launch
            closeSocketOnly()
            try {
                val device = mDevice
                val (newSocket, connectedUuid) = connectRfcommSocket(device, currentCapabilities().preferredRfcommUuid)
                val session = SpatialAudioSession(newSocket)
                spatialAudioSession = session
                socket = newSocket
                val address = device.address
                val connectedAt = artworkConnectedAt
                val engine = CalibrationEngine(
                    sender = { packet -> sendCalibrationPacket(newSocket, packet) },
                    capabilityProvider = { currentCapabilities().calibration },
                    onStateChanged = { state ->
                        if (socket === newSocket) broadcastCalibrationState(state, address)
                    },
                )
                val finder = FindEarbudsController(
                    send = { packet -> writePacket(newSocket, packet) },
                    onStateChanged = { state, failed ->
                        if (socket === newSocket) broadcastFindEarbudsState(address, state, failed)
                    },
                )
                findEarbudsController = finder
                calibrationEngine = engine
                broadcastCalibrationState(engine.state.value, address)
                reconnectAttempts.set(0)
                reconnectPending = false
                Log.i(TAG, "RFCOMM_CONNECTED uuid=$connectedUuid vivoMode=$isVivoDevice")
                RfcommLog.i(mContext, TAG, "connected uuid=$connectedUuid")
                changeUIConnectionState("connecting")

                startPacketReader(session)

                    // vivo GAIA handshake: 0x0300 (GAIA vendor) confirms this is a live GAIA
                    // channel, then a fire-and-forget notification chain makes the bud push
                    // battery / noise / wear reports. Finally query battery once for an
                    // immediate reading. No OPPO product-id / artwork / AA status queries.
                    val modelVersion = VivoProtocol.versionForModel(cachedDeviceName)
                    Log.i(TAG, "VIVO_GAIA_HANDSHAKE modelVersion=$modelVersion")
                    delay(300)
                    sendPacketSafe(VivoProtocol.handshake(), expectedSocket = newSocket)
                    delay(120)
                    for (cmd in intArrayOf(
                        VivoProtocol.CMD_REG_NOTIFY_START,
                        VivoProtocol.CMD_REG_NOTIFY_QUERY,
                        VivoProtocol.CMD_REG_NOTIFY_ENABLE,
                        VivoProtocol.CMD_REG_NOTIFY,
                        VivoProtocol.CMD_REG_NOTIFY_END,
                    )) {
                        sendPacketSafe(VivoProtocol.frame(cmd), expectedSocket = newSocket)
                        delay(40)
                    }
                    delay(80)
                    sendPacketSafe(VivoProtocol.queryBattery(), expectedSocket = newSocket)
                    delay(60)
                    sendPacketSafe(VivoProtocol.queryNoise(modelVersion), expectedSocket = newSocket)
                    delay(60)
                    // Query the current DeepX audio-effect preset (0x0218); buds answer 0x8218.
                    sendPacketSafe(VivoProtocol.queryAudioEffect(modelVersion), expectedSocket = newSocket)
                    delay(60)
                    // Query spatial audio state (0x0239); buds answer 0x8239 (app logic, uncaptured).
                    sendPacketSafe(VivoProtocol.querySpatialAudio(modelVersion), expectedSocket = newSocket)
                    delay(60)
                    // Query the paired multi-device list (0x0249); buds answer with 0x8249.
                    sendPacketSafe(VivoProtocol.queryMultiConnect(modelVersion), expectedSocket = newSocket)
                    delay(60)
                    // Query low-latency gaming (0x0251, answer 0x8251) so the card shows the
                    // state the buds actually hold instead of the local default.
                    sendPacketSafe(VivoProtocol.queryLowLatency(modelVersion), expectedSocket = newSocket)
                    delay(60)
                    // Real-time wear/in-case state (0x020D); pushed on every take-out too, but
                    // the very first card after connecting has no report yet.
                    sendPacketSafe(VivoProtocol.queryWearState(modelVersion), expectedSocket = newSocket)
                    delay(60)
                    // Wear-detection switch (0x0203 -> 0x8203 [..][state]). Sent AFTER the
                    // registration chain on purpose: the chain itself uses 0x0203 with an empty
                    // payload, and the buds answer that with an empty frame.
                    sendPacketSafe(VivoProtocol.queryWearMonitor(modelVersion), expectedSocket = newSocket)

                Log.d(TAG, "vivo GAIA connect setup complete")
            } catch (e: IOException) {
                ensureActive()
                Log.e(TAG, "RFCOMM connect failed", e)
                changeUIConnectionState("error")
                scheduleReconnect("connect failed")
            }
        }
    }

    private fun scheduleReconnect(reason: String, immediate: Boolean = false) {
        if (!isConnected || !::mDevice.isInitialized || mContext == null) return
        RfcommLog.w(mContext, TAG, "schedule reconnect reason=$reason immediate=$immediate")
        closeSocketOnly()
        reconnectPending = true
        if (immediate) {
            if (connectionJob?.isActive == true) {
                Log.d(TAG, "immediate RFCOMM reconnect skipped: connecting reason=$reason")
                return
            }
            Log.d(TAG, "immediate RFCOMM reconnect reason=$reason")
            reconnectJob?.cancel()
            reconnectJob = null
            reconnectPending = false
            connectRfcomm()
            return
        }
        if (reconnectJob?.isActive == true) {
            Log.d(TAG, "RFCOMM reconnect already scheduled reason=$reason")
            return
        }
        val attempt = reconnectAttempts.incrementAndGet()
        Log.d(TAG, "schedule RFCOMM reconnect reason=$reason attempt=$attempt delay=${AUTO_RECONNECT_DELAY_MS}ms")
        reconnectJob = CoroutineScope(Dispatchers.IO).launch {
            delay(AUTO_RECONNECT_DELAY_MS)
            reconnectJob = null
            reconnectPending = false
            connectRfcomm()
        }
    }

    private fun reconnectNowForRequest(reason: String) {
        if (socket != null && !reconnectPending) return
        scheduleReconnect(reason, immediate = true)
    }

    private fun closeSocketOnly() {
        readerJob?.cancel()
        readerJob = null
        caseBatteryRefreshJob?.cancel()
        caseBatteryRefreshJob = null
        pendingInitialCaseBattery = null
        val previousSocket = socket
        socket = null
        spatialAudioSession = null
        socketWithBattery = null
        findEarbudsController?.close()
        findEarbudsController = null
        calibrationEngine?.let { engine ->
            calibrationEngine = null
            engine.dispose()
            broadcastCalibrationState(null)
        }
        try {
            previousSocket?.close()
        } catch (_: IOException) {}
    }

    private fun startPacketReader(session: SpatialAudioSession) {
        val activeSocket = session.socket
        readerJob?.cancel()
        readerJob = CoroutineScope(Dispatchers.IO).launch {
            val buffer = ByteArray(1024)
            val vivoFramer = VivoPacketFramer()
            try {
                val inputStream = activeSocket.inputStream
                while (isConnected && socket === activeSocket) {
                    val bytesRead = inputStream.read(buffer)
                    if (bytesRead > 0) {
                        val packets = vivoFramer.append(buffer, bytesRead)
                        for (packet in packets) {
                            if (socket !== activeSocket) break
                            RfcommLog.d(mContext, "RFCOMM/RX", packet.toHexString(HexFormat.UpperCase))
                            handleVivoPacket(packet)
                        }
                    } else if (bytesRead == -1) {
                        Log.d(TAG, "RFCOMM stream ended")
                        RfcommLog.w(mContext, TAG, "stream ended")
                        if (socket === activeSocket) scheduleReconnect("stream ended")
                        break
                    }
                }
            } catch (e: IOException) {
                if (isConnected && socket === activeSocket) {
                    Log.e(TAG, "RFCOMM read error", e)
                    RfcommLog.e(mContext, TAG, "read error: ${e.message.orEmpty()}")
                    scheduleReconnect("read error")
                }
            }
        }
    }

    /**
     * Handle one vivo GAIA frame. Battery reports (0x8207) are converted into the OPPO
     * [BatteryParser.BatteryResult] shape and pushed through the identical
     * [handleBatteryChanged] path. Noise (0x0130), game mode (0x0151) and find (0x0120)
     * reports are mapped onto the existing OPPO UI broadcast hooks.
     */
    @OptIn(ExperimentalStdlibApi::class)
    private fun handleVivoPacket(packet: ByteArray) {
        val parsed = VivoProtocol.parse(packet) ?: run {
            Log.v(TAG, "vivo frame unparsable: ${packet.toHexString(HexFormat.UpperCase)}")
            return
        }
        Log.v(TAG, "vivo frame vendor=0x${"%04X".format(parsed.vendor)} cmd=0x${"%04X".format(parsed.cmd)} v${parsed.version} payload=${parsed.payload.toHexString(HexFormat.UpperCase)}")

        when (parsed.cmd) {
            VivoProtocol.CMD_REPORT_BATTERY -> {
                val result = VivoProtocol.parseBattery(parsed.payload) ?: return
                Log.i(TAG, "VIVO_BATTERY_OK L=${result.left?.level} R=${result.right?.level} case=${result.case?.level} raw=${parsed.payload.toHexString(HexFormat.UpperCase)}")
                val legacy = BatteryParser.BatteryResult(
                    left = result.left?.let { BatteryParser.BatteryInfo(it.level, it.charging) },
                    right = result.right?.let { BatteryParser.BatteryInfo(it.level, it.charging) },
                    case = result.case?.let { BatteryParser.BatteryInfo(it.level, it.charging) },
                )
                handleBatteryChanged(legacy)
            }
            VivoProtocol.CMD_REPORT_NOISE, VivoProtocol.CMD_ACK_NOISE -> {
                // payload = [status][mode][reduceModel...]; the current mode is at index 1.
                val vivoMode = (parsed.payload.getOrNull(1) ?: parsed.payload.getOrNull(0))?.toInt() ?: return
                if (vivoMode !in 0..2) return
                // vivo mode: 0=NC, 1=off, 2=transparency. UI: 1=off, 2=NC, 3=transparency.
                val uiStatus = when (vivoMode) {
                    VivoProtocol.NOISE_CANCELLATION -> 2
                    VivoProtocol.NOISE_TRANSPARENCY -> 3
                    else -> 1
                }
                Log.i(TAG, "VIVO_ANC_REPORT vivoMode=$vivoMode uiStatus=$uiStatus")
                currentAnc = uiStatus
                changeUIAncStatus(uiStatus)
            }
            VivoProtocol.CMD_ACK_LOW_LATENCY, VivoProtocol.CMD_REPORT_LOW_LATENCY -> {
                // Official layout is [status][value] (receiveLowGamingACK needs >= 2 bytes and
                // reads index 1). A few firmwares answer with the value byte alone; that form is
                // tolerated here but logged, so a wrong assumption is visible instead of silent.
                val state = VivoProtocol.parseLowLatency(parsed.payload)
                if (state == null) {
                    val single = parsed.payload.getOrNull(0)?.toInt()?.takeIf { it == 0 || it == 1 }
                    Log.w(
                        TAG,
                        "VIVO_GAME_MODE_SHORT payload=${parsed.payload.toHexString(HexFormat.UpperCase)} " +
                            "size=${parsed.payload.size} value=$single",
                    )
                    if (single == null) return
                    vivoLowLatencyAckAtMs = SystemClock.elapsedRealtime()
                    currentGameMode = single == 1
                    changeUIGameModeStatus(currentGameMode)
                    return
                }
                vivoLowLatencyAckAtMs = SystemClock.elapsedRealtime()
                Log.i(
                    TAG,
                    "VIVO_GAME_MODE_REPORT status=${state.status} enabled=${state.enabled} " +
                        "cmd=0x${"%04X".format(parsed.cmd)} raw=${parsed.payload.toHexString(HexFormat.UpperCase)}",
                )
                if (state.status != 0) {
                    // The buds rejected the change: keep showing the state they report, never the
                    // one we optimistically painted a moment ago.
                    Log.w(TAG, "VIVO_GAME_MODE_REJECTED status=${state.status}")
                    currentGameMode = state.enabled
                    changeUIGameModeStatus(state.enabled)
                    return
                }
                currentGameMode = state.enabled
                changeUIGameModeStatus(state.enabled)
            }
            VivoProtocol.CMD_ACK_DOUBLE_TAP -> {
                val report = VivoProtocol.parseDoubleTapReport(parsed.payload)
                if (report == null) {
                    Log.w(TAG, "VIVO_TOUCH_REPORT kind=double unparsed payload=${parsed.payload.toHexString(HexFormat.UpperCase)}")
                    return
                }
                // Air3 Pro answers a one-ear SET with [status][value] only, so an absent ear is
                // reported as -1 and the page leaves that side untouched.
                report.left?.let { vivoDoubleTap.left = it }
                report.right?.let { vivoDoubleTap.right = it }
                Log.i(TAG, "VIVO_TOUCH_REPORT kind=double L=${report.left} R=${report.right}")
                broadcastVivoTouch(
                    VIVO_TOUCH_UI_DOUBLE,
                    report.left?.let(VivoProtocol::wireToUiDoubleTap) ?: -1,
                    report.right?.let(VivoProtocol::wireToUiDoubleTap) ?: -1,
                )
            }
            VivoProtocol.CMD_ACK_LONG_PRESS -> {
                val report = VivoProtocol.parseTouchReport(parsed.payload)
                if (report == null) {
                    Log.w(TAG, "VIVO_TOUCH_REPORT kind=touch unparsed payload=${parsed.payload.toHexString(HexFormat.UpperCase)}")
                    return
                }
                val kindName = when (report.first) {
                    VivoProtocol.TOUCH_KIND_LONG_PRESS -> "long_press"
                    VivoProtocol.TOUCH_KIND_TRIPLE_PRESS -> "triple_press"
                    VivoProtocol.TOUCH_KIND_HEADWEAR -> "headwear"
                    else -> "kind${report.first}"
                }
                Log.i(TAG, "VIVO_TOUCH_REPORT kind=$kindName L=${report.second} R=${report.third}")
                when (report.first) {
                    VivoProtocol.TOUCH_KIND_LONG_PRESS -> broadcastVivoTouch(
                        VIVO_TOUCH_UI_LONG,
                        VivoProtocol.wireToUiLongPress(report.second),
                        VivoProtocol.wireToUiLongPress(report.third),
                    )
                    VivoProtocol.TOUCH_KIND_TRIPLE_PRESS -> broadcastVivoTouch(
                        VIVO_TOUCH_UI_TRIPLE,
                        VivoProtocol.wireToUiTriple(report.second),
                        VivoProtocol.wireToUiTriple(report.third),
                    )
                    else -> Unit
                }
            }
            VivoProtocol.CMD_ACK_SWIPE_VOLUME -> {
                val payload = parsed.payload
                val raw = (payload.getOrNull(1) ?: payload.getOrNull(0))?.toInt() ?: return
                // Official `getSlideValue`: volumeAdjustConfig is a two-bit field
                // (bit0 left, bit1 right) — 0 both off / 1 left / 2 right / 3 both.
                val bits = raw and 0x03
                Log.i(TAG, "VIVO_TOUCH_REPORT kind=swipe raw=$raw L=${bits and 1} R=${(bits shr 1) and 1}")
                broadcastVivoTouch(
                    VIVO_TOUCH_UI_SWIPE,
                    if (bits and 1 != 0) SWIPE_UI_ON else SWIPE_UI_OFF,
                    if (bits and 2 != 0) SWIPE_UI_ON else SWIPE_UI_OFF,
                )
            }
            VivoProtocol.CMD_REPORT_WEAR_STATE -> {
                val update = VivoProtocol.parseWearState(parsed.payload)
                if (update == null) {
                    Log.w(TAG, "VIVO_WEAR_STATE unparsed payload=${parsed.payload.toHexString(HexFormat.UpperCase)}")
                    return
                }
                val previousWearStatus = currentWearStatus
                currentWearStatus = mergeWearStatus(currentWearStatus, update)
                Log.i(
                    TAG,
                    "VIVO_WEAR_STATE payload=${parsed.payload.toHexString(HexFormat.UpperCase)} " +
                        "left=${update.left} right=${update.right}",
                )
                // Same fan-out as the OPPO wear frame: keep the find-my-earbuds auto-stop, the
                // audio-output switch, the detail card and the case battery refresh in sync.
                findEarbudsController?.onWearStatus(currentWearStatus)
                updateWearAudioOutput(previousWearStatus, currentWearStatus)
                changeUIWearStatus(currentWearStatus)
                socket?.let { refreshBatteryAfterCaseChange(previousWearStatus, currentWearStatus, it) }
            }
            VivoProtocol.CMD_ACK_WEAR_MONITOR, VivoProtocol.CMD_REPORT_WEAR_MONITOR -> {
                // SET ACK and the stored-value report share one shape: [..][state]. The
                // registration chain's reply to 0x0203 carries no payload and is rejected here,
                // so it can never be mistaken for "wear detection off".
                val enabled = VivoProtocol.parseSwitchReport(parsed.payload) ?: return
                Log.i(TAG, "VIVO_WEAR_MONITOR_REPORT enabled=$enabled cmd=0x${"%04X".format(parsed.cmd)}")
                currentWearMonitor = enabled
                changeUIVivoSwitch(HyperVivoPodsAction.ACTION_PODS_WEAR_MONITOR_CHANGED, enabled)
            }
            VivoProtocol.CMD_ACK_HEARING_PROTECTION, VivoProtocol.CMD_REPORT_HEARING_PROTECTION -> {
                val enabled = VivoProtocol.parseSwitchReport(parsed.payload) ?: return
                Log.i(TAG, "VIVO_HEARING_PROTECTION_REPORT enabled=$enabled cmd=0x${"%04X".format(parsed.cmd)}")
                currentHearingProtection = enabled
                changeUIVivoSwitch(HyperVivoPodsAction.ACTION_PODS_HEARING_PROTECTION_CHANGED, enabled)
            }
            VivoProtocol.CMD_ACK_TOUCH_CALL -> {
                // [status][0x03][mode]; the prefix check lives in the parser so a stale 0x8150
                // for some other feature cannot be read as a call-touch mode.
                val report = VivoProtocol.parseTouchCallReport(parsed.payload) ?: return
                Log.i(
                    TAG,
                    "VIVO_CALL_TOUCH_REPORT answer=${report.first} reject=${report.second} " +
                        "raw=${parsed.payload.toHexString(HexFormat.UpperCase)}",
                )
                vivoCallMode = VivoProtocol.callModeOf(report.first, report.second)
                broadcastVivoCallTouch()
            }
            VivoProtocol.CMD_REPORT_VERSION_A, VivoProtocol.CMD_REPORT_VERSION_B,
            VivoProtocol.CMD_QUERY_VERSION_A, VivoProtocol.CMD_QUERY_VERSION_B -> {
                val cmd = parsed.cmd
                val version = VivoProtocol.parseVersionInfo(cmd, parsed.payload)
                Log.i(
                    TAG,
                    "VIVO_DEVICE_INFO version cmd=0x${"%04X".format(cmd)} " +
                        "parsed=$version raw=${parsed.payload.toHexString(HexFormat.UpperCase)}",
                )
                if (version == null) return
                val firmware = version.softVersionString()
                Log.i(
                    TAG,
                    "VIVO_DEVICE_INFO version fields left=${version.leftSoft} right=${version.rightSoft} " +
                        "box=${version.boxSoft} display=$firmware",
                )
                if (firmware == null) return
                vivoFirmwareVersion = firmware
                changeUIDeviceInfo()
            }
            VivoProtocol.CMD_REPORT_FIRMWARE -> {
                // 0x021C 实际是 fetchSupportFeatures（能力位），不是固件版本，仅记录不覆盖版本。
                Log.i(
                    TAG,
                    "VIVO_DEVICE_INFO 0x821C feature payload=${parsed.payload.toHexString(HexFormat.UpperCase)}",
                )
            }
            VivoProtocol.CMD_REPORT_MODEL -> {
                val model = VivoProtocol.parseModel(parsed.payload)
                Log.i(TAG, "VIVO_DEVICE_INFO model=$model raw=${parsed.payload.toHexString(HexFormat.UpperCase)}")
                if (model == null) return
                vivoModelName = model
                changeUIDeviceInfo()
            }
            VivoProtocol.CMD_REPORT_SERIAL -> {
                val serial = VivoProtocol.parseSerial(parsed.payload)
                Log.i(TAG, "VIVO_DEVICE_INFO serial=$serial raw=${parsed.payload.toHexString(HexFormat.UpperCase)}")
                if (serial == null) return
                vivoSerialNumber = serial
                changeUIDeviceInfo()
            }
            VivoProtocol.CMD_PEER_TIME_REQUEST -> {
                // Buds own the request; the host answers once. Local time, 7 bytes, no ACK.
                val timeFrame = VivoProtocol.hostTimeResponse(VivoProtocol.versionForModel(cachedDeviceName))
                Log.i(TAG, "VIVO_PEER_TIME_REQUEST -> response=${timeFrame.size} bytes")
                sendPacketSafe(timeFrame, "vivo peer time")
            }
            VivoProtocol.CMD_ACK_FIND -> {
                val ringing = when (parsed.payload.getOrNull(1)?.toInt() ?: parsed.payload.getOrNull(0)?.toInt() ?: return) {
                    1 -> true
                    0 -> false
                    else -> return
                }
                Log.i(TAG, "VIVO_FIND_REPORT ringing=$ringing")
                currentVivoFindState = if (ringing) FindEarbudsState.RINGING else FindEarbudsState.IDLE
                if (::mDevice.isInitialized) {
                    broadcastFindEarbudsState(mDevice.address, currentVivoFindState)
                }
            }
            VivoProtocol.CMD_REPORT_AUDIO_EFFECT, VivoProtocol.CMD_ACK_AUDIO_EFFECT -> {
                val eqType = VivoProtocol.parseAudioEffect(parsed.payload)
                if (eqType == null) {
                    Log.w(TAG, "VIVO_AUDIO_EFFECT_REPORT unparsed payload=${parsed.payload.toHexString(HexFormat.UpperCase)}")
                    return
                }
                Log.i(TAG, "VIVO_AUDIO_EFFECT_REPORT eq=$eqType")
                currentEqPreset = eqType
                changeUIEqPreset(eqType)
            }
            VivoProtocol.CMD_REPORT_SPATIAL_AUDIO, VivoProtocol.CMD_ACK_SPATIAL_AUDIO -> {
                val mode = VivoProtocol.parseSpatialAudio(parsed.payload)
                if (mode == null) {
                    Log.w(TAG, "VIVO_SPATIAL_AUDIO_REPORT unparsed payload=${parsed.payload.toHexString(HexFormat.UpperCase)}")
                    return
                }
                Log.i(TAG, "VIVO_SPATIAL_AUDIO_REPORT mode=$mode")
                currentSpatialAudioMode = mode
                changeUISpatialAudioStatus(mode)
            }
            VivoProtocol.CMD_REPORT_MULTI_CONNECT -> {
                val devices = VivoProtocol.parseMultiDevices(parsed.payload)
                Log.i(TAG, "VIVO_MULTI_CONNECT_REPORT count=${devices.size} devices=$devices")
                handleVivoMultiDevices(devices)
            }
            else -> Unit
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    fun disconnectedPod(context: Context, device: BluetoothDevice) {
        isConnected = false
        wearAudioRestoreRoute = null
        connectionJob?.cancel()
        reconnectJob?.cancel()
        readerJob?.cancel()
        autoGameModeJob?.cancel()
        autoGameModeJob = null
        reconnectAttempts.set(0)
        reconnectPending = false

        closeSocketOnly()

        mContext?.let {
            stopRoutesScan()
            cancelPodsNotificationByMiuiBt(context, device)
            sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_DISCONNECTED, forConnectionPopup = true) {
                putExtra("address", device.address)
            }
            sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_DISCONNECTED) {
                putExtra("address", device.address)
            }
            connectionPopupUpdatesUntilMs = 0L
            if (receiverRegistered) {
                it.unregisterReceiver(broadcastReceiver)
                receiverRegistered = false
            }
        }

        mShowedConnectedToast = false
        vivoCaseReporting = false
        currentWearStatus = WearStatus()
        currentVivoFindState = FindEarbudsState.IDLE
        currentAnc = 1
        currentSmartAncLevel = -1
        currentGameMode = false
        currentWearMonitor = null
        currentHearingProtection = null
        vivoFirmwareVersion = null
        vivoModelName = null
        vivoSerialNumber = null
        vivoLowLatencyAckAtMs = 0L
        currentTransparencyVocalEnhancement = false
        currentSpatialAudioMode = SpatialAudioMode.OFF
        currentEqPreset = -1
        currentDeviceEqPresets = emptyList()
        currentDualDeviceConnection = false
        currentHiRes = false
        hiResStateKnown = false
        lastHiResWriteMs = 0L
        currentProductId = null
        artworkColor = null
        lastKnownCaseBattery = 0
        lastKnownCaseCharging = false
        changeUIConnectionState("disconnected")
        cachedDeviceName = ""
        mContext = null
        MediaControl.mContext = null
    }

    private fun broadcastFindEarbudsState(address: String, state: FindEarbudsState, failed: Boolean = false) {
        val fill: Intent.() -> Unit = {
            putExtra("address", address)
            putExtra("state", state.name)
            putExtra("failed", failed)
        }
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_FIND_EARBUDS_STATE, fill = fill)
        sendMiLinkStatus(HyperVivoPodsAction.ACTION_PODS_FIND_EARBUDS_STATE, fill)
        sendExternalPodsStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_FIND_EARBUDS_STATE, listOf("com.android.settings"), fill)
    }

    private fun broadcastCalibrationState(state: CalibrationState?, address: String = mDevice.address) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_CALIBRATION_STATE) {
            putExtra("address", address)
            putExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_JSON, state?.let {
                Json.encodeToString(CalibrationState.serializer(), it)
            })
        }
    }

    private fun handleGestureCommand(intent: Intent) {
        val activeSocket = socket ?: return
        if (currentConnectionState() != "connected" || !::mDevice.isInitialized ||
            !mDevice.address.equals(intent.getStringExtra("address"), ignoreCase = true)
        ) return

        // vivo quick-operation uses its own GAIA commands (0x0131 long press / 0x0150 call
        // touch / 0x0102 double tap), not the OPPO gesture protocol below.
        if (isVivoDevice) {
            handleVivoGestureCommand(intent, activeSocket)
            return
        }

        val capability = currentCapabilities().gestures
        if (capability.rows.isEmpty()) return
        val side = intent.getIntExtra("side", 0)
        val packets = when (intent.getStringExtra("command")) {
            "query" -> buildList {
                if (capability.rows.any { it.functions.isNotEmpty() }) add(GestureProtocol.queryFunctions())
                if (capability.noiseModes.isNotEmpty()) {
                    add(GestureProtocol.queryCycle(capability.cycleType(1)))
                    if (!capability.sharedCycle) add(GestureProtocol.queryCycle(capability.cycleType(2)))
                }
            }
            "function" -> {
                val action = intent.getIntExtra("action", 0)
                val isCall = intent.getBooleanExtra("call", false)
                val function = intent.getIntExtra("function", -1)
                val row = capability.rows.firstOrNull { it.action == action && it.isCall == isCall } ?: return
                if (side !in 1..2 || function !in row.functions) return
                listOf(GestureProtocol.setFunction(row, side, function), GestureProtocol.queryFunctions())
            }
            "cycle" -> {
                val mask = intent.getIntExtra("mask", 0)
                if (side !in 1..2 || !capability.supportsCycle(mask)) return
                val type = capability.cycleType(side)
                listOf(GestureProtocol.setCycle(type, mask), GestureProtocol.queryCycle(type))
            }
            else -> return
        }
        markAppUiActive()
        val isWrite = intent.getStringExtra("command") != "query"
        CoroutineScope(Dispatchers.IO).launch {
            packets.forEachIndexed { index, packet ->
                if (index > 0) delay(if (isWrite) 250L else 50L)
                sendPacketSafe(packet, expectedSocket = activeSocket)
            }
        }
    }

    /**
     * vivo quick operation. The UI reuses the gesture page and sends
     * command="function", action=<GestureRow.action>, side=<1|2>, function=<id>.
     * For vivo we map the two ears into the [left][right] payload of the official commands:
     *   0x0131 long press  = [0x05][leftFunc][rightFunc]
     *   0x0131 triple press= [0x06][leftFunc][rightFunc]
     *   0x0102 double tap  = [wire]  (one ear per write, right ear = value | 0x10)
     *   0x0106 swipe       = [bitfield: bit0 left, bit1 right]
     * We track the last chosen function per (gesture, side) so changing one ear keeps the other.
     *
     * Call touch is NOT a gesture any more: it is the global 0x0150 [0x03][mode] pair handled
     * by [setVivoCallTouch] / ACTION_VIVO_CALL_TOUCH_SET. A "query" still comes from the page
     * (it is how the page populates itself), so replay the cached call-touch state here.
     */
    private fun handleVivoGestureCommand(intent: Intent, activeSocket: BluetoothSocket) {
        if (intent.getStringExtra("command") == "query") {
            markAppUiActive()
            broadcastVivoCallTouch()
            return
        }
        if (intent.getStringExtra("command") != "function") return
        val side = intent.getIntExtra("side", 0)
        val function = intent.getIntExtra("function", -1)
        if (side !in 1..2 || function < 0) return
        val action = intent.getIntExtra("action", 0)
        val rightEar = side == 2
        val modelVersion = VivoProtocol.versionForModel(cachedDeviceName)
        // Each gesture family has its OWN value domain on the wire (official APK arrays), so the
        // UI id is translated per row instead of once up front. Reusing one table is what made a
        // long press store 6 (= "next track" in the long-press domain means nothing) and turned
        // a right-ear double tap into a left-ear write.
        val packets: List<ByteArray> = when {
            action == GESTURE_ACTION_DOUBLE -> {
                val wire = VivoProtocol.uiToWireDoubleTap(function, rightEar)
                if (rightEar) vivoDoubleTap.right = wire else vivoDoubleTap.left = wire
                // 0x0102 carries ONE byte; the right ear sets bit4 on that same byte.
                listOf(VivoProtocol.setDoubleTap(wire, modelVersion))
            }
            action == GESTURE_ACTION_TRIPLE -> {
                val wire = VivoProtocol.uiToWireTriple(function)
                if (rightEar) vivoTriplePress.right = wire else vivoTriplePress.left = wire
                listOf(VivoProtocol.setTriplePress(vivoTriplePress.left, vivoTriplePress.right, modelVersion))
            }
            action == GESTURE_ACTION_SWIPE -> {
                val on = function != 0
                if (rightEar) vivoSwipe.right = on else vivoSwipe.left = on
                listOf(VivoProtocol.setSwipeVolume(vivoSwipe.left, vivoSwipe.right, modelVersion))
            }
            else -> {
                val wire = VivoProtocol.uiToWireLongPress(function)
                if (rightEar) vivoLongPress.right = wire else vivoLongPress.left = wire
                listOf(VivoProtocol.setLongPress(vivoLongPress.left, vivoLongPress.right, modelVersion))
            }
        }
        Log.i(
            TAG,
            "VIVO_GESTURE_SET action=$action side=$side func=$function " +
                "packets=${packets.joinToString { it.toHexString(HexFormat.UpperCase) }}",
        )
        markAppUiActive()
        CoroutineScope(Dispatchers.IO).launch {
            packets.forEachIndexed { index, packet ->
                if (index > 0) delay(120)
                if (!isConnected) return@launch
                sendPacketSafe(packet, expectedSocket = activeSocket)
            }
        }
    }

    private data class VivoGestureSlot(var left: Int = 0, var right: Int = 0)
    private data class VivoSwipeSlot(var left: Boolean = false, var right: Boolean = false)
    private val vivoLongPress = VivoGestureSlot()
    private val vivoTriplePress = VivoGestureSlot()
    private val vivoDoubleTap = VivoGestureSlot()
    private val vivoSwipe = VivoSwipeSlot()

    /**
     * vivo call touch (0x0150) is ONE global two-bit mode, not a per-ear gesture:
     * bit1 = 按一下接听/挂断, bit0 = 长按拒接. The official app has no query command for it
     * (only SET exists), so this holds the last 0x8150 answer. Null means "never heard from
     * the buds yet"; the UI then shows [VIVO_CALL_DEFAULT_MODE] so that toggling one switch
     * cannot silently clear the other.
     */
    private var vivoCallMode: Int? = null

    private fun broadcastVivoCallTouch() {
        val known = vivoCallMode
        val mode = known ?: VIVO_CALL_DEFAULT_MODE
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_VIVO_CALL_TOUCH_CHANGED) {
            if (::mDevice.isInitialized) putExtra("address", mDevice.address)
            putExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_ANSWER, VivoProtocol.callAnswerEnabled(mode))
            putExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_REJECT, VivoProtocol.callRejectEnabled(mode))
            putExtra(HyperVivoPodsAction.EXTRA_VIVO_CALL_KNOWN, known != null)
        }
    }

    private fun setVivoCallTouch(doubleTapAnswer: Boolean, longPressReject: Boolean) {
        if (!isVivoDevice) return
        val socket = socket ?: return
        // The UI is the sender, so it is on screen: mark it first or the state broadcast below
        // is dropped by the "app UI active" gate.
        markAppUiActive()
        vivoCallMode = VivoProtocol.callModeOf(doubleTapAnswer, longPressReject)
        // Optimistic update: 0x8150 corrects it a moment later if the buds disagree.
        broadcastVivoCallTouch()
        val modelVersion = VivoProtocol.versionForModel(cachedDeviceName)
        Log.i(TAG, "VIVO_CALL_TOUCH_SET answer=$doubleTapAnswer reject=$longPressReject mode=${vivoCallMode}")
        CoroutineScope(Dispatchers.IO).launch {
            if (!isConnected) return@launch
            sendPacketSafe(
                VivoProtocol.setTouchCall(doubleTapAnswer, longPressReject, modelVersion),
                expectedSocket = socket,
            )
        }
    }

    private fun handleCalibrationCommand(intent: Intent) {
        if (!::mDevice.isInitialized ||
            !mDevice.address.equals(intent.getStringExtra("address"), ignoreCase = true)
        ) return
        val engine = calibrationEngine ?: return
        val capability = currentCapabilities().calibration
        if (!capability.canCalibrate) return
        with(HyperVivoPodsAction) {
            when (intent.getStringExtra(EXTRA_CALIBRATION_COMMAND)) {
                CalibrationCommand.START_FIT -> if (capability.fitDetection) engine.startFit() else Unit
                CalibrationCommand.CANCEL -> engine.cancel()
                else -> if (capability.hearingEnhancement) dispatchHearingCommand(intent, engine)
            }
        }
    }

    private fun dispatchHearingCommand(intent: Intent, engine: CalibrationEngine) = with(HyperVivoPodsAction) {
        when (intent.getStringExtra(EXTRA_CALIBRATION_COMMAND)) {
            CalibrationCommand.START_HEARING -> engine.startHearing()
            CalibrationCommand.ANSWER -> engine.answer(intent.getBooleanExtra(EXTRA_CALIBRATION_HEARD, false))
            CalibrationCommand.SET_LEVEL -> engine.setLevel(
                intent.getIntExtra(EXTRA_CALIBRATION_LEVEL, CalibrationState.V2_DEFAULT_LEVEL),
                intent.getBooleanExtra(EXTRA_CALIBRATION_RELEASED, true),
            )
            CalibrationCommand.NEXT -> engine.next()
            CalibrationCommand.PREVIOUS -> engine.previous()
            CalibrationCommand.SAVE -> engine.save(intent.getStringExtra(EXTRA_CALIBRATION_NAME).orEmpty())
            CalibrationCommand.SET_ENABLED -> engine.setHearingEnabled(intent.getBooleanExtra(EXTRA_CALIBRATION_ENABLED, false))
            CalibrationCommand.PREVIEW -> engine.setPreview(
                intent.getBooleanExtra(EXTRA_CALIBRATION_PREVIEW, false),
                decodeHearingProfile(intent),
            )
            CalibrationCommand.REFRESH -> engine.refresh()
            CalibrationCommand.APPLY_PROFILE -> decodeHearingProfile(intent)?.let(engine::applyProfile)
            else -> Unit
        }
    }

    private fun decodeHearingProfile(intent: Intent): HearingProfile? =
        intent.getStringExtra(HyperVivoPodsAction.EXTRA_CALIBRATION_PROFILE)?.let { json ->
            runCatching { Json.decodeFromString(HearingProfile.serializer(), json) }.getOrNull()
        }

    private fun sendCalibrationPacket(activeSocket: BluetoothSocket, packet: ByteArray) {
        try {
            writePacket(activeSocket, packet)
        } catch (error: IOException) {
            if (socket === activeSocket) scheduleReconnect("calibration send failed")
        }
    }

    private fun writePacket(activeSocket: BluetoothSocket, packet: ByteArray) = synchronized(writeLock) {
        if (socket !== activeSocket) return@synchronized
        RfcommLog.d(mContext, "RFCOMM/TX", packet.toHexString(HexFormat.UpperCase))
        activeSocket.outputStream.write(packet)
        activeSocket.outputStream.flush()
    }

    private fun sendPacketSafe(
        packet: ByteArray,
        requestReason: String? = null,
        expectedSocket: BluetoothSocket? = null,
    ) {
        if (expectedSocket != null && socket !== expectedSocket) return
        if (requestReason != null) reconnectNowForRequest(requestReason)
        try {
            val currentSocket = expectedSocket ?: socket ?: run {
                RfcommLog.w(mContext, "RFCOMM/TX", "socket null: ${packet.toHexString(HexFormat.UpperCase)}")
                scheduleReconnect("socket null before send", immediate = requestReason != null)
                return
            }
            writePacket(currentSocket, packet)
        } catch (e: IOException) {
            if (expectedSocket != null && socket !== expectedSocket) return
            Log.e(TAG, "Send packet failed", e)
            RfcommLog.e(mContext, TAG, "send failed: ${e.message.orEmpty()}")
            scheduleReconnect("send error", immediate = requestReason != null)
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    fun sendDebugHex(hex: String) {
        val normalized = hex.filterNot { it.isWhitespace() || it == ':' || it == '-' }
        if (normalized.isEmpty() || normalized.length % 2 != 0 || !normalized.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            RfcommLog.e(mContext, "RFCOMM/DEBUG", "invalid HEX: $hex")
            return
        }
        val packet = normalized.hexToByteArray()
        RfcommLog.i(mContext, "RFCOMM/DEBUG", "send ${packet.size} bytes")
        sendPacketSafe(packet, "rfcomm debug send")
    }

    fun setGameMode(enabled: Boolean) {
        Log.d(TAG, "setGameMode: $enabled vivo=$isVivoDevice")
        currentGameMode = enabled
        changeUIGameModeStatus(enabled)
        CoroutineScope(Dispatchers.IO).launch {
            if (isVivoDevice) {
                // vivo owns this switch through GAIA 0x0151. The optimistic UI update above is
                // only a placeholder: the buds answer 0x8151 and the state is then re-read with
                // 0x0251, so the card ends up showing what the buds actually accepted. Without
                // this round trip a refused SET leaves the card lying about the real state.
                val version = VivoProtocol.versionForModel(cachedDeviceName)
                vivoLowLatencyAckAtMs = 0L
                sendPacketSafe(
                    VivoProtocol.setLowLatency(enabled, version),
                    "vivo game mode control",
                )
                delay(VIVO_LOW_LATENCY_VERIFY_DELAY_MS)
                if (!isConnected) return@launch
                sendPacketSafe(
                    VivoProtocol.queryLowLatency(version),
                    "vivo game mode verify",
                )
                delay(VIVO_LOW_LATENCY_ACK_WAIT_MS)
                if (vivoLowLatencyAckAtMs == 0L) {
                    Log.w(
                        TAG,
                        "VIVO_GAME_MODE_SILENT set=$enabled v$version: buds never answered " +
                            "0x0151/0x0251 — the switch did not reach them",
                    )
                }
            } else {
                sendGameModePackets(enabled, "game mode control")
            }
        }
    }

    /**
     * vivo wear detection (in-ear detection), GAIA 0x0103. Single-byte payload, official app
     * maps `set_wear_monitor` -> 259. The buds' ACK carries the accepted value at payload[1],
     * so the card is corrected with whatever they actually stored.
     */
    fun setVivoWearMonitor(enabled: Boolean) {
        if (!isVivoDevice) return
        Log.d(TAG, "setVivoWearMonitor: $enabled")
        currentWearMonitor = enabled
        changeUIVivoSwitch(HyperVivoPodsAction.ACTION_PODS_WEAR_MONITOR_CHANGED, enabled)
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(
                VivoProtocol.setWearMonitor(enabled, VivoProtocol.versionForModel(cachedDeviceName)),
                "vivo wear monitor",
            )
        }
    }

    /** vivo hearing protection, GAIA 0x0152 (official `set_hearing_protection_switch` -> 338). */
    fun setVivoHearingProtection(enabled: Boolean) {
        if (!isVivoDevice) return
        Log.d(TAG, "setVivoHearingProtection: $enabled")
        currentHearingProtection = enabled
        changeUIVivoSwitch(HyperVivoPodsAction.ACTION_PODS_HEARING_PROTECTION_CHANGED, enabled)
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(
                VivoProtocol.setHearingProtection(enabled, VivoProtocol.versionForModel(cachedDeviceName)),
                "vivo hearing protection",
            )
        }
    }

    private fun changeUIVivoSwitch(action: String, enabled: Boolean) {
        sendAppStatusBroadcast(action) {
            if (::mDevice.isInitialized) putExtra("address", mDevice.address)
            putExtra("enabled", enabled)
        }
        sendExternalPodsStatusBroadcast(action, listOf("com.android.settings")) {
            putExtra("enabled", enabled)
        }
    }

    /**
     * Publish the vivo device identity (firmware / model / serial) so the device-info card can
     * paint. Each value is nullable: the buds answer the three queries independently and the UI
     * shows "Unknown" for whichever has not come back yet.
     */
    private fun changeUIDeviceInfo() {
        val fill: Intent.() -> Unit = {
            if (::mDevice.isInitialized) putExtra("address", mDevice.address)
            putExtra(HyperVivoPodsAction.EXTRA_DEVICE_FIRMWARE, vivoFirmwareVersion)
            putExtra(HyperVivoPodsAction.EXTRA_DEVICE_MODEL, vivoModelName)
            putExtra(HyperVivoPodsAction.EXTRA_DEVICE_SERIAL, vivoSerialNumber)
        }
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_DEVICE_INFO_CHANGED, force = true, fill = fill)
        // 系统耳机设置页的「检查更新」卡片要显示耳机固件版本，settings 进程也需要收到。
        sendExternalPodsStatusBroadcast(
            HyperVivoPodsAction.ACTION_PODS_DEVICE_INFO_CHANGED,
            listOf("com.android.settings"),
            fill,
        )
    }

    /**
     * Re-run the vivo device-info queries (0x021C / 0x021B / 0x0215). Called when the user opens
     * the device-info card: the connect-time query result is not cached anywhere durable, and
     * the buds never push these on their own.
     */
    fun refreshVivoDeviceInfo() {
        if (!isVivoDevice) return
        Log.d(TAG, "refreshVivoDeviceInfo")
        // Push whatever is already known so the card does not flash empty.
        changeUIDeviceInfo()
        CoroutineScope(Dispatchers.IO).launch {
            val version = VivoProtocol.versionForModel(cachedDeviceName)
            sendPacketSafe(VivoProtocol.queryVersionA(version), "vivo device info")
            delay(80)
            sendPacketSafe(VivoProtocol.queryVersionB(version), "vivo device info")
            delay(80)
            sendPacketSafe(VivoProtocol.queryModel(version), "vivo device info")
            delay(80)
            sendPacketSafe(VivoProtocol.querySerial(version), "vivo device info")
        }
    }

    /** Publish a vivo touch ACK so the gesture page can mirror the buds' real assignment. */
    private fun broadcastVivoTouch(kind: Int, left: Int, right: Int) {
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_VIVO_TOUCH_CHANGED) {
            if (::mDevice.isInitialized) putExtra("address", mDevice.address)
            putExtra(HyperVivoPodsAction.EXTRA_VIVO_TOUCH_KIND, kind)
            putExtra(HyperVivoPodsAction.EXTRA_VIVO_TOUCH_LEFT, left)
            putExtra(HyperVivoPodsAction.EXTRA_VIVO_TOUCH_RIGHT, right)
        }
    }

    private suspend fun enableGameModeOnConnect() {
        if (isVivoDevice) return // vivo low latency is explicitly controlled by the user
        repeat(3) { attempt ->
            if (!isConnected || mContext == null) return

            val attemptStartedMs = SystemClock.elapsedRealtime()
            Log.d(TAG, "Auto game mode: enabling after connect, attempt=${attempt + 1}, feature=$gameModeFeatureId")
            currentGameMode = true
            changeUIGameModeStatus(true)
            sendGameModePackets(true, "auto game mode")

            delay(300)
            if (!isConnected) return
            sendPacketSafe(Enums.QUERY_STATUS)

            delay(if (attempt == 0) 700 else 1_500)
            if (lastGameModeStatusUpdateMs >= attemptStartedMs && currentGameMode) {
                return
            }
            Log.d(TAG, "Auto game mode: attempt ${attempt + 1} did not verify, retrying")
        }
    }

    private suspend fun sendGameModePackets(enabled: Boolean, requestReason: String? = null) {
        sendPacketSafe(Enums.gameModePacket(enabled, gameModeFeatureId), requestReason)
    }

    fun setTransparencyVocalEnhancement(enabled: Boolean) {
        if (currentCapabilities().basicAncOnly) return
        Log.d(TAG, "setTransparencyVocalEnhancement: $enabled")
        currentTransparencyVocalEnhancement = enabled
        changeUITransparencyVocalEnhancementStatus(enabled)
        val packet = if (enabled) {
            Enums.TRANSPARENCY_VOCAL_ENHANCEMENT_ON
        } else {
            Enums.TRANSPARENCY_VOCAL_ENHANCEMENT_OFF
        }
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(packet, "transparency vocal enhancement control")
            delay(350)
            sendStatusQueryPackets(immediateReconnect = false)
        }
    }

    fun setSpatialAudioMode(mode: Int) {
        val normalizedMode = mode.coerceIn(SpatialAudioMode.OFF, SpatialAudioMode.HEAD_TRACKING)
        val session = spatialAudioSession ?: run {
            reconnectNowForRequest("spatial audio control")
            changeUISpatialAudioStatus(currentSpatialAudioMode)
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            // vivo: space audio is a GAIA private command (0x0139), no OPPO spatial-type
            // handshake. Send [mode][0][0] byte-exact per the official app and echo the state.
            if (isVivoDevice) {
                val vivoMode = normalizedMode.coerceIn(VivoProtocol.SPATIAL_OFF, VivoProtocol.SPATIAL_HEAD_TRACKING)
                val packet = VivoProtocol.setSpatialAudio(vivoMode, VivoProtocol.versionForModel(cachedDeviceName))
                currentSpatialAudioMode = vivoMode
                changeUISpatialAudioStatus(vivoMode)
                Log.i(TAG, "VIVO_SPATIAL_AUDIO_SET mode=$vivoMode packet=${packet.joinToString(" ") { "%02X".format(it) }}")
                sendPacketSafe(packet, expectedSocket = session.socket)
                return@launch
            }
            val supportsSpatialType = withTimeoutOrNull(SPATIAL_HANDSHAKE_WAIT_MS) {
                session.supportsSpatialType.filterNotNull().first()
            } == true
            if (socket !== session.socket) return@launch
            val capabilities = currentCapabilities()
            val effectiveMode = SpatialAudioMode.forControl(
                normalizedMode, supportsSpatialType, capabilities.spatialAudioSupported,
            )
            val packet = if (supportsSpatialType) {
                Enums.spatialAudioPacket(effectiveMode)
            } else {
                Enums.spatialSoundSwitchPacket(effectiveMode != SpatialAudioMode.OFF)
            }
            Log.i(TAG, "setSpatialAudioMode: requested=$normalizedMode effective=$effectiveMode")
            currentSpatialAudioMode = effectiveMode
            changeUISpatialAudioStatus(effectiveMode)
            // Models with the spatial/Hi-Res mutex drop Hi-Res when spatial audio is enabled.
            val dropHiRes = effectiveMode != SpatialAudioMode.OFF && capabilities.spatialHiResMutex && currentHiRes
            if (dropHiRes) {
                currentHiRes = false
                changeUIHiResStatus(false)
            }
            sendPacketSafe(packet, expectedSocket = session.socket)
            if (dropHiRes) {
                delay(150)
                if (socket === session.socket && currentSpatialAudioMode != SpatialAudioMode.OFF) {
                    writeHiRes(false, session.socket)
                    delay(350)
                }
                if (socket === session.socket) queryHiRes(force = true, expectedSocket = session.socket)
            }
        }
    }

    private fun applyLegacySpatialSound(session: SpatialAudioSession, enabled: Boolean) {
        if (session.supportsSpatialType.value == true || socket !== session.socket) return
        currentSpatialAudioMode = if (enabled) SpatialAudioMode.FIXED else SpatialAudioMode.OFF
        changeUISpatialAudioStatus(currentSpatialAudioMode)
    }

    fun setEqPreset(presetId: Int) {
        if (presetId < 0) {
            Log.w(TAG, "setEqPreset ignored: invalid preset $presetId")
            return
        }
        if (!VivoProtocol.isAudioEffectPreset(presetId)) {
            Log.w(TAG, "setEqPreset ignored: unsupported vivo audio effect $presetId")
            return
        }
        val modelVersion = VivoProtocol.versionForModel(cachedDeviceName)
        val packet = VivoProtocol.setAudioEffect(presetId, modelVersion)
        Log.i(TAG, "setEqPreset: $presetId vivoMode=true, packet=${packet.toHexString(HexFormat.UpperCase)}")
        currentEqPreset = presetId
        changeUIEqPreset(presetId)
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(packet, "eq preset control")
        }
    }

    private fun scheduleAutoGameModeOnConnect(waitForProductId: Boolean) {
        if (!autoGameModeEnabled || !isConnected) return
        autoGameModeJob?.cancel()
        autoGameModeJob = CoroutineScope(Dispatchers.IO).launch {
            if (waitForProductId && currentProductId == null) delay(1_200)
            if (!isConnected || !autoGameModeEnabled) return@launch
            gameModeFeatureId = currentCapabilities().gameModeFeatureId
            enableGameModeOnConnect()
        }
    }

    // vivo earbuds expose fixed "音效" presets over 0x0118; they have no custom-EQ
    // save/delete protocol, so these are intentional no-ops.
    @Suppress("UNUSED_PARAMETER")
    private fun saveEqPreset(
        id: Int,
        name: String,
        frequencies: List<Int>,
        gains: List<Int>,
        minValue: Int,
        maxValue: Int,
    ) = Unit

    @Suppress("UNUSED_PARAMETER")
    private fun deleteEqPreset(entry: EqDevicePreset) = Unit

    fun setDualDeviceConnection(enabled: Boolean) {
        if (!currentCapabilities().dualDeviceSupported) return
        if (isVivoDevice) {
            // vivo's GAIA protocol has NO global multi-device on/off command over RFCOMM.
            // The official app toggles it through a vivo-system databus call
            // (settings_feature/set_dual_connection_enable) that only exists on OriginOS,
            // not HyperOS. What GAIA CAN do is disconnect a device (0x014C [MAC6][0]), which
            // is exactly what the official master switch does when turned off. Turning it
            // back on cannot force the other phone to connect, so that direction only
            // re-reads the list and the switch follows reality instead of lying.
            val secondDevices = vivoMultiDevices.filter { it.connected && !it.isLocal }
            Log.i(
                TAG,
                "setVivoMultiDeviceConnection(enabled=$enabled) second=${secondDevices.size}",
            )
            if (!enabled) {
                currentDualDeviceConnection = false
                changeUIDualDeviceConnectionStatus(false)
                CoroutineScope(Dispatchers.IO).launch {
                    val modelVersion = VivoProtocol.versionForModel(cachedDeviceName)
                    secondDevices.forEach { device ->
                        VivoProtocol.setDeviceConnectState(device.address, false, modelVersion)
                            ?.let { sendPacketSafe(it, "vivo multi-device disconnect") }
                        delay(120)
                    }
                    delay(150)
                    sendPacketSafe(
                        VivoProtocol.queryMultiConnect(modelVersion),
                        "vivo multi-device query",
                    )
                }
            }
            broadcastVivoMultiDevices()
            CoroutineScope(Dispatchers.IO).launch {
                delay(200)
                sendPacketSafe(
                    VivoProtocol.queryMultiConnect(VivoProtocol.versionForModel(cachedDeviceName)),
                    "vivo multi-device query",
                )
            }
            return
        }
        val packet = Enums.dualDeviceConnectionPacket(enabled)
        Log.i(TAG, "setDualDeviceConnection: $enabled, packet=${packet.toHexString(HexFormat.UpperCase)}")
        currentDualDeviceConnection = enabled
        changeUIDualDeviceConnectionStatus(enabled)
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(packet, "dual-device connection control")
        }
    }

    /**
     * Connect or disconnect one remembered multi-device. Uses 0x014C with the correct
     * [MAC6][state] payload, matching the official app's DualConnectionManager.
     * The currently connected bud is never addressed here, so it cannot be dropped.
     */
    fun setVivoDeviceConnectState(mac: String, connected: Boolean) {
        if (!isVivoDevice) return
        val modelVersion = VivoProtocol.versionForModel(cachedDeviceName)
        val packet = VivoProtocol.setDeviceConnectState(mac, connected, modelVersion)
        if (packet == null) {
            Log.w(TAG, "setVivoDeviceConnectState: bad MAC $mac")
            return
        }
        Log.i(TAG, "setVivoDeviceConnectState mac=$mac connected=$connected isConnected=$isConnected")
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(packet, "vivo device connect state")
            // 耳机回 0x8249 可能晚于 250ms，多点回读提高拿到最新列表的概率。
            for (delayMs in longArrayOf(250L, 900L, 1600L)) {
                delay(delayMs)
                if (!isConnected) {
                    Log.w(TAG, "setVivoDeviceConnectState: skip verify query, not connected")
                    break
                }
                sendPacketSafe(VivoProtocol.queryMultiConnect(modelVersion), "vivo multi-device query")
            }
        }
    }

    /**
     * Ask the buds for a fresh 0x0249 multi-device list. Called when the UI becomes visible and
     * when the detail page is opened, because the cached list only reflects the pairing state at
     * connect time — pairings can be changed from the other phone in the meantime.
     */
    fun refreshVivoMultiDevices(reason: String) {
        if (!isVivoDevice || !isConnected) {
            Log.i(TAG, "refreshVivoMultiDevices skipped ($reason) isVivo=$isVivoDevice connected=$isConnected")
            return
        }
        Log.i(TAG, "refreshVivoMultiDevices ($reason)")
        val modelVersion = VivoProtocol.versionForModel(cachedDeviceName)
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(
                VivoProtocol.queryMultiConnect(modelVersion),
                "vivo multi-device refresh ($reason)",
            )
        }
    }

    /** Broadcast the cached vivo multi-device list to the UI (and MiLink). */
    private fun broadcastVivoMultiDevices() {
        val json = Json.encodeToString(
            ListSerializer(VivoProtocol.MultiDevice.serializer()), vivoMultiDevices,
        )
        sendAppStatusBroadcast(HyperVivoPodsAction.ACTION_PODS_MULTI_DEVICES_CHANGED) {
            putExtra(HyperVivoPodsAction.EXTRA_MULTI_DEVICES_JSON, json)
        }
        // 系统设置页（com.android.settings）也要刷新它的「双连接管理」入口和弹窗，
        // 该广播不受 App UI 活跃门控影响（Settings 自己只接受发往 com.android.settings 的包）。
        sendExternalPodsStatusBroadcast(
            HyperVivoPodsAction.ACTION_PODS_MULTI_DEVICES_CHANGED,
            listOf("com.android.settings"),
        ) {
            putExtra(HyperVivoPodsAction.EXTRA_MULTI_DEVICES_JSON, json)
        }
    }

    /** Handle a vivo 0x8249 multi-device list report and broadcast it to the UI. */
    private fun handleVivoMultiDevices(devices: List<VivoProtocol.MultiDevice>) {
        // The official app marks the phone that currently hosts the buds as the HOST entry
        // (and keeps it first in the list). Match against the local adapter address; if the
        // buds report different MACs we leave the list untouched rather than mislabel one.
        // BluetoothAdapter.address is redacted to 02:00:00:00:00:00 in some hook contexts, so
        // fall back to the secure setting which system processes (this hook / Settings) can read.
        val adapter = runCatching { android.bluetooth.BluetoothAdapter.getDefaultAdapter() }.getOrNull()
        val adapterName = runCatching { adapter?.name }.getOrNull()
        val localMac = runCatching {
            val adapterMac = adapter?.address?.uppercase()
            val usable = !adapterMac.isNullOrBlank() && adapterMac != "02:00:00:00:00:00" && adapterMac != "00:00:00:00:00:00"
            if (usable) adapterMac else {
                android.provider.Settings.Secure.getString(
                    mContext?.contentResolver, "bluetooth_address",
                )?.uppercase()
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
        Log.i(TAG, "VIVO_MULTI_CONNECT local resolve adapterMac=${runCatching { adapter?.address }.getOrNull()} adapterName=$adapterName secureMac=$localMac")
        val marked = if (localMac == null && adapterName.isNullOrBlank()) {
            devices
        } else {
            devices.map {
                val localByMac = localMac != null && it.address.equals(localMac, ignoreCase = true)
                val localByName = !adapterName.isNullOrBlank() && it.name == adapterName
                it.copy(isLocal = localByMac || localByName)
            }
        }
        vivoMultiDevices = marked
        // The host phone is always "connected" in the report, so counting it would pin the
        // switch on forever; only a SECOND device makes multi-connection actually active.
        currentDualDeviceConnection = marked.any { it.connected && !it.isLocal }
        broadcastVivoMultiDevices()
        changeUIDualDeviceConnectionStatus(currentDualDeviceConnection)
    }

    /** Remove one paired device from the vivo multi-device list (0x014D). */
    fun removeVivoMultiDevice(address: String) {
        if (!isVivoDevice) return
        val modelVersion = VivoProtocol.versionForModel(cachedDeviceName)
        val packet = VivoProtocol.removeMultiConnect(address, modelVersion)
        if (packet == null) {
            Log.w(TAG, "removeVivoMultiDevice: bad MAC $address")
            return
        }
        Log.i(TAG, "removeVivoMultiDevice: $address")
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(packet, "vivo multi-device remove")
            delay(250)
            sendPacketSafe(
                VivoProtocol.queryMultiConnect(modelVersion),
                "vivo multi-device query",
            )
        }
    }

    fun setHiRes(enabled: Boolean) {
        val capabilities = currentCapabilities()
        if (!capabilities.hiResSupported) {
            Log.w(TAG, "setHiRes ignored: device does not advertise Hi-Res support")
            RfcommLog.w(mContext, TAG, "setHiRes ignored: model has no Hi-Res capability")
            changeUIHiResStatus(currentHiRes)
            return
        }
        if (enabled && capabilities.spatialHiResMutex &&
            currentSpatialAudioMode != SpatialAudioMode.OFF
        ) {
            Log.w(TAG, "setHiRes ignored: spatial audio is on and the model marks it mutually exclusive")
            RfcommLog.w(mContext, TAG, "setHiRes ignored: spatial audio on (mutex)")
            changeUIHiResStatus(currentHiRes)
            return
        }
        Log.i(TAG, "setHiRes: $enabled, packet=${Enums.hiResPacket(enabled).toHexString(HexFormat.UpperCase)}")
        RfcommLog.i(mContext, TAG, "setHiRes: $enabled")
        currentHiRes = enabled
        changeUIHiResStatus(enabled)
        CoroutineScope(Dispatchers.IO).launch {
            writeHiRes(enabled)
            // Verify against the bud's own state: corrects the optimistic UI when the write
            // was refused or the bud flipped something else (e.g. spatial audio).
            delay(350)
            queryHiRes(force = true)
        }
    }

    private fun writeHiRes(enabled: Boolean, expectedSocket: BluetoothSocket? = null) {
        lastHiResWriteMs = SystemClock.elapsedRealtime()
        sendPacketSafe(Enums.hiResPacket(enabled), "hi-res audio control", expectedSocket)
    }

    /** Single-feature 0x010D query for Hi-Res; only sent for models that advertise it. */
    private suspend fun queryHiRes(force: Boolean, expectedSocket: BluetoothSocket? = null) {
        if (!currentCapabilities().hiResSupported) return
        val now = SystemClock.elapsedRealtime()
        if (!force && hiResStateKnown) return
        if (now - lastHiResQueryMs < HI_RES_QUERY_MIN_INTERVAL_MS) return
        lastHiResQueryMs = now
        sendPacketSafe(Enums.hiResQueryPacket(), expectedSocket = expectedSocket)
    }

    private fun applyHiResState(enabled: Boolean, source: String) {
        hiResStateKnown = true
        if (currentHiRes != enabled) {
            Log.i(TAG, "Hi-Res state: $enabled (from $source)")
            RfcommLog.i(mContext, TAG, "Hi-Res state=$enabled (from $source)")
        }
        currentHiRes = enabled
        changeUIHiResStatus(enabled)
    }

    fun cycleAnc() {
        val cycle = if (currentCapabilities().adaptiveSupported) {
            listOf(2, 4, 3, 1)
        } else {
            listOf(2, 3, 1)
        }
        val currentIndex = cycle.indexOf(if (currentAnc in 5..8) 2 else currentAnc)
        val next = cycle[(currentIndex + 1).floorMod(cycle.size)]
        setANCMode(next)
    }

    private fun currentCapabilities(): DeviceCapabilities {
        return detectDeviceCapabilities(
            context = mContext,
            deviceName = if (::mDevice.isInitialized) mDevice.name ?: cachedDeviceName else cachedDeviceName,
            productId = currentProductId,
        )
    }

    private fun Int.floorMod(divisor: Int): Int = ((this % divisor) + divisor) % divisor

    fun setANCMode(mode: Int) {
        val vivoMode = if (isVivoDevice) {
            // UI: 1=off, 2=NC, 3=transparency. Collapse unsupported levels to NC.
            when (mode) {
                1 -> VivoProtocol.NOISE_OFF
                3 -> VivoProtocol.NOISE_TRANSPARENCY
                else -> VivoProtocol.NOISE_CANCELLATION
            }
        } else {
            null
        }
        val packet = if (isVivoDevice) {
            VivoProtocol.setNoise(vivoMode!!, cachedDeviceName)
        } else {
            currentCapabilities().ancModePacket(mode) ?: return
        }
        Log.d(TAG, "setANCMode: $mode${if (isVivoDevice) " vivoMode=$vivoMode" else ""}")
        currentAnc = mode
        changeUIAncStatus(mode)
        CoroutineScope(Dispatchers.IO).launch {
            sendPacketSafe(packet, "anc control")
            if (!isVivoDevice) {
                delay(350)
                sendStatusQueryPackets(immediateReconnect = false)
            }
        }
    }

    private fun refreshBatteryAfterCaseChange(previous: WearStatus, current: WearStatus, activeSocket: BluetoothSocket) {
        val leftChanged = (previous.left == WearState.IN_CASE) != (current.left == WearState.IN_CASE)
        val rightChanged = (previous.right == WearState.IN_CASE) != (current.right == WearState.IN_CASE)
        val caseChanged = previous.case != current.case
        if (leftChanged || rightChanged || caseChanged) scheduleCaseBatteryRefresh(activeSocket)
    }

    private fun scheduleCaseBatteryRefresh(activeSocket: BluetoothSocket) {
        if (!ConfigManager.showConnectionBatteryIsland()) return
        // Let the earbuds settle before checking the complete battery state.
        caseBatteryRefreshJob?.cancel()
        caseBatteryRefreshJob = CoroutineScope(Dispatchers.IO).launch {
            delay(CASE_BATTERY_REFRESH_DELAY_MS)
            if (ConfigManager.showConnectionBatteryIsland()) {
                if (isVivoDevice) {
                    sendPacketSafe(VivoProtocol.queryBattery(), expectedSocket = activeSocket)
                } else {
                    sendPacketSafe(Enums.QUERY_BATTERY, expectedSocket = activeSocket)
                }
            }
        }
    }

    fun queryBattery() {
        CoroutineScope(Dispatchers.IO).launch {
            if (isVivoDevice) {
                Log.d(TAG, "vivo battery query")
                sendPacketSafe(VivoProtocol.queryBattery(), "battery query")
            } else {
                sendPacketSafe(Enums.QUERY_BATTERY, "battery query")
            }
        }
    }

    /**
     * Combo query strategy: send batch query (wake + game mode), then battery, then ANC.
     */
    fun queryStatus(immediateReconnect: Boolean = true) {
        CoroutineScope(Dispatchers.IO).launch {
            sendStatusQueryPackets(immediateReconnect)
        }
    }

    private suspend fun sendStatusQueryPackets(immediateReconnect: Boolean = true) {
            val reason = "vivo status query"
            val modelVersion = VivoProtocol.versionForModel(cachedDeviceName)
            sendPacketSafe(VivoProtocol.queryBattery(), reason)
            delay(60)
            sendPacketSafe(VivoProtocol.queryNoise(modelVersion), reason)
            delay(60)
            sendPacketSafe(VivoProtocol.queryAudioEffect(modelVersion), reason)
            delay(60)
            sendPacketSafe(VivoProtocol.querySpatialAudio(modelVersion), reason)
            delay(60)
            sendPacketSafe(VivoProtocol.queryMultiConnect(modelVersion), reason)
            delay(60)
            sendPacketSafe(VivoProtocol.queryLowLatency(modelVersion), reason)
            delay(60)
            // Real-time wear/in-case state (0x020D -> 0x820D). The buds also push this on every
            // take-out/put-back, but the first card after connecting has no report yet, and the
            // battery frame's charging bits are not a wear source.
            sendPacketSafe(VivoProtocol.queryWearState(modelVersion), reason)
            delay(60)
            // Hearing protection is a stored switch: without this query the card shows "off"
            // even when the buds booted with it enabled.
            sendPacketSafe(VivoProtocol.queryHearingProtection(modelVersion), reason)
            delay(60)
            // Wear detection is also a stored switch, and the registration chain's own 0x0203 is
            // payload-less, so a value report only ever arrives from this query.
            sendPacketSafe(VivoProtocol.queryWearMonitor(modelVersion), reason)
            delay(60)
            // Device identity (never pushed while idle). Kept last so the UI-state queries above
            // are not delayed by firmware/model/serial round trips.
            sendPacketSafe(VivoProtocol.queryVersionA(modelVersion), reason)
            delay(80)
            sendPacketSafe(VivoProtocol.queryVersionB(modelVersion), reason)
            delay(80)
            sendPacketSafe(VivoProtocol.queryModel(modelVersion), reason)
            delay(80)
            sendPacketSafe(VivoProtocol.querySerial(modelVersion), reason)
    }

    fun disconnectAudio(context: Context, device: BluetoothDevice?) {
        val bluetoothAdapter = context.getSystemService(BluetoothManager::class.java).adapter

        MediaControl.sendPause()

        bluetoothAdapter?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile == BluetoothProfile.HEADSET) {
                    try {
                        val method = proxy.javaClass.getMethod("disconnect", BluetoothDevice::class.java)
                        method.invoke(proxy, device)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        bluetoothAdapter.closeProfileProxy(BluetoothProfile.HEADSET, proxy)
                    }
                }
            }
            override fun onServiceDisconnected(profile: Int) { }
        }, BluetoothProfile.HEADSET)

        CoroutineScope(Dispatchers.Default).launch {
            delay(500)
            for (route in routes) {
                if (route.type == MediaRoute2Info.TYPE_BUILTIN_SPEAKER) {
                    Log.d(TAG, "found speaker route $route")
                    mediaRouter.transferTo(route)
                }
            }
        }

        setRegularBatteryLevel(lastTempBatt)
    }

    fun connectAudio(context: Context, device: BluetoothDevice?) {
        val bluetoothAdapter = context.getSystemService(BluetoothManager::class.java).adapter

        bluetoothAdapter?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile == BluetoothProfile.HEADSET) {
                    try {
                        val method = proxy.javaClass.getMethod("connect", BluetoothDevice::class.java)
                        method.invoke(proxy, device)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        bluetoothAdapter.closeProfileProxy(BluetoothProfile.HEADSET, proxy)
                    }
                }
            }
            override fun onServiceDisconnected(profile: Int) { }
        }, BluetoothProfile.HEADSET)

        for (route in routes) {
            if ((route.type == MediaRoute2Info.TYPE_BLUETOOTH_A2DP || route.type == MediaRoute2Info.TYPE_BLE_HEADSET) && route.name == device!!.name) {
                Log.d(TAG, "found bt route $route")
                mediaRouter.transferTo(route)
            }
        }

        val statusBarManager = context.getSystemService("statusbar") as StatusBarManager
        statusBarManager.setIconVisibility("wireless_headset", true)
        setRegularBatteryLevel(lastTempBatt)
    }

    fun setRegularBatteryLevel(level: Int) {
        if (!::mDevice.isInitialized) return
        runCatching {
            callMethod(mDevice, "setBatteryLevel", level)
        }.recoverCatching {
            val service = listOf("mAdapterService", "mService")
                .firstNotNullOfOrNull { field -> runCatching { getObjectField(mContext, field) }.getOrNull() }
                ?: throw it
            callMethod(service, "setBatteryLevel", mDevice, level, false)
        }.onFailure {
            Log.w(TAG, "setRegularBatteryLevel unsupported on this Bluetooth stack: ${it.message}")
        }
    }

    private fun getObjectField(instance: Any?, fieldName: String): Any? {
        if (instance == null) return null
        var cls: Class<*>? = instance.javaClass
        while (cls != null) {
            runCatching {
                return cls.getDeclaredField(fieldName).apply { isAccessible = true }.get(instance)
            }
            cls = cls.superclass
        }
        throw NoSuchFieldException(fieldName)
    }

    private fun callMethod(instance: Any?, methodName: String, vararg args: Any?): Any? {
        if (instance == null) return null
        var cls: Class<*>? = instance.javaClass
        while (cls != null) {
            cls.declaredMethods.firstOrNull { it.name == methodName && it.parameterTypes.size == args.size }?.let {
                it.isAccessible = true
                return it.invoke(instance, *args)
            }
            cls = cls.superclass
        }
        throw NoSuchMethodException(methodName)
    }
}
