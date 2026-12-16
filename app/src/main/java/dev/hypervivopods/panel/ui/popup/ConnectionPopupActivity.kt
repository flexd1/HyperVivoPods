package dev.hypervivopods.panel.ui.popup

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import dev.hypervivopods.panel.MainActivity
import dev.hypervivopods.panel.artwork.PodImagePrefs
import dev.hypervivopods.panel.config.ConfigManager
import dev.hypervivopods.panel.config.ConnectionPopupPreferences
import dev.hypervivopods.panel.ui.AppLocale
import dev.hypervivopods.panel.ui.AppTheme
import dev.hypervivopods.panel.ui.AppearanceSettings
import dev.hypervivopods.panel.ui.LocalAppearance
import dev.hypervivopods.panel.utils.AppVisibility
import dev.hypervivopods.panel.utils.miuiStrongToast.data.BatteryParams
import dev.hypervivopods.panel.utils.miuiStrongToast.data.HyperVivoPodsAction
import top.yukonga.miuix.kmp.theme.ColorSchemeMode

private const val DISMISS_DELAY_MS = 8_000L
private const val BLUETOOTH_SENDER_PERMISSION = "android.permission.BLUETOOTH_PRIVILEGED"
private var mostRecentConnection = 0L

class ConnectionPopupActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE) }
    private var earphone by mutableStateOf<PopupEarphone?>(null)
    private var connectedAt by mutableLongStateOf(0L)
    private var dismissRequested by mutableStateOf(false)
    private var receiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent) {
            if (intent.action == HyperVivoPodsAction.ACTION_PODS_CONNECTION_POPUP_DISMISS) {
                // vivo lid shut again while the card is up: close it right away.
                dismissRequested = true
                return
            }
            val device = earphone ?: return
            if (!device.address.equals(intent.getStringExtra("address"), ignoreCase = true)) return
            when (intent.action) {
                HyperVivoPodsAction.ACTION_PODS_BATTERY_CHANGED -> {
                    intent.getParcelableExtra("status", BatteryParams::class.java)?.let {
                        earphone = device.copy(battery = it)
                    }
                }
                HyperVivoPodsAction.ACTION_PODS_CONNECTED,
                HyperVivoPodsAction.ACTION_PODS_ARTWORK_COLOR -> {
                    earphone = device.copy(
                        name = intent.getStringExtra("device_name")?.takeIf { it.isNotBlank() } ?: device.name,
                        productId = intent.popupProductId() ?: device.productId,
                        color = intent.popupColor() ?: device.color,
                    )
                }
                HyperVivoPodsAction.ACTION_PODS_DISCONNECTED -> dismissRequested = true
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val restoredConnection = savedInstanceState?.getLong(HyperVivoPodsAction.EXTRA_CONNECTION_POPUP_EVENT_TIME)
        if (!acceptRequest(intent, restoredConnection)) {
            finish()
            return
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        registerReceiver(
            receiver,
            IntentFilter().apply {
                addAction(HyperVivoPodsAction.ACTION_PODS_BATTERY_CHANGED)
                addAction(HyperVivoPodsAction.ACTION_PODS_CONNECTED)
                addAction(HyperVivoPodsAction.ACTION_PODS_ARTWORK_COLOR)
                addAction(HyperVivoPodsAction.ACTION_PODS_DISCONNECTED)
                addAction(HyperVivoPodsAction.ACTION_PODS_CONNECTION_POPUP_DISMISS)
            },
            BLUETOOTH_SENDER_PERMISSION,
            null,
            Context.RECEIVER_EXPORTED,
        )
        receiverRegistered = true

        val appearance = AppearanceSettings(prefs)
        val themeMode = when (prefs.getInt("theme_mode", 0)) {
            1 -> ColorSchemeMode.Light
            2 -> ColorSchemeMode.Dark
            else -> ColorSchemeMode.System
        }
        setContent {
            val settings = rememberConnectionPopupSettings(prefs)
            var artwork by remember(prefs) { mutableStateOf(PodImagePrefs.load(prefs)) }
            DisposableEffect(prefs) {
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key == PodImagePrefs.PREF_KEY_EARPHONES) artwork = PodImagePrefs.load(prefs)
                }
                prefs.registerOnSharedPreferenceChangeListener(listener)
                onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
            }
            LaunchedEffect(connectedAt) {
                delay((connectedAt + DISMISS_DELAY_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                dismissRequested = true
            }
            LaunchedEffect(dismissRequested, connectedAt) {
                if (dismissRequested) {
                    delay(600L)
                    finish()
                }
            }

            AppLocale.Provider(language = prefs.getInt("app_language", AppLocale.SYSTEM)) {
                CompositionLocalProvider(LocalAppearance provides appearance) {
                    AppTheme(
                        colorSchemeMode = themeMode,
                        accentMode = prefs.getInt("accent_mode", 0),
                        seedColor = Color(appearance.seedColor),
                    ) {
                        // Do not gate the whole card on the (possibly large) wallpaper bitmap
                        // being decoded — that added a few hundred ms to every lid open. The
                        // surface already handles a null background, so the card slides in right
                        // away and the wallpaper simply appears once loaded.
                        EarphonePopupBackdrop(window, settings, show = !dismissRequested) {
                            earphone?.let { device ->
                                ConnectionPopup(
                                    device = device,
                                    resources = artwork.firstOrNull { it.address.equals(device.address, ignoreCase = true) },
                                    settings = settings,
                                    show = !dismissRequested,
                                    onOpenSettings = ::openEarphones,
                                    onDismiss = { dismissRequested = true },
                                    onDismissFinished = { if (dismissRequested) finish() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openEarphones() {
        val address = earphone?.address
        val btDevice = runCatching {
            if (address.isNullOrBlank()) null
            else getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)
        }.getOrNull()
        val openedSystemSettings = btDevice != null && runCatching {
            startActivity(
                Intent().apply {
                    setClassName("com.android.settings", "com.android.settings.bluetooth.MiuiHeadsetActivity")
                    putExtra("android.bluetooth.device.extra.DEVICE", btDevice)
                    putExtra("bluetoothaddress", btDevice.address)
                    putExtra("MIUI_HEADSET_SUPPORT", ConfigManager.fakeSupport())
                    putExtra("COME_FROM", "MIUI_BLUETOOTH_SETTINGS")
                    putExtra("DEVICE_ID", ConfigManager.fakeDeviceId())
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }.isSuccess
        if (openedSystemSettings) {
            finish()
            return
        }
        // Fallback: if the system headset page cannot be opened, go to the module UI instead.
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .setAction(MainActivity.ACTION_OPEN_EARPHONES)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onSuccess { finish() }
            .onFailure { Log.w("HyperVivoPods-Popup", "Could not open earphone settings", it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (acceptRequest(intent)) {
            setIntent(intent)
        } else if (AppVisibility.isAppVisible) {
            // The user is now inside the module UI, so a lingering popup makes no sense.
            finish()
        }
    }

    override fun onStop() {
        super.onStop()
        // Same idea: once one of our own screens takes over, the popup should go away.
        if (AppVisibility.isAppVisible) finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong(HyperVivoPodsAction.EXTRA_CONNECTION_POPUP_EVENT_TIME, connectedAt)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (receiverRegistered) unregisterReceiver(receiver)
        super.onDestroy()
    }

    private fun acceptRequest(intent: Intent, restoredConnection: Long? = null): Boolean {
        val event = intent.freshConnectionEvent() ?: return false
        if (event <= mostRecentConnection && event != restoredConnection) return false
        val debug = intent.getBooleanExtra(HyperVivoPodsAction.EXTRA_CONNECTION_POPUP_DEBUG, false)
        if (!debug) {
            if (!ConnectionPopupPreferences.shouldShow(prefs, resources.configuration)) return false
            // Falls back to the in-process state in case the preference was not synced yet.
            if (AppVisibility.isAppVisible) return false
        }
        val address = intent.getStringExtra("address")?.takeIf { it.isNotBlank() } ?: return false
        val battery = intent.getParcelableExtra("status", BatteryParams::class.java) ?: return false
        mostRecentConnection = event
        connectedAt = event
        earphone = PopupEarphone(
            address = address,
            name = intent.getStringExtra("device_name").orEmpty(),
            productId = intent.popupProductId(),
            color = intent.popupColor(),
            battery = battery,
        )
        dismissRequested = false
        return true
    }
}

class ConnectionPopupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = intent.freshConnectionEvent() ?: return
        if (event <= mostRecentConnection || !Settings.canDrawOverlays(context)) return
        val prefs = context.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
        if (!ConnectionPopupPreferences.shouldShow(prefs, context.resources.configuration)) return
        if (AppVisibility.isAppVisible) return
        runCatching {
            context.startActivity(
                Intent(intent).setClass(context, ConnectionPopupActivity::class.java)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { Log.w("HyperVivoPods-Popup", "Could not launch connection popup", it) }
    }
}

private fun Intent.freshConnectionEvent(): Long? {
    if (action != HyperVivoPodsAction.ACTION_PODS_CONNECTION_POPUP) return null
    val receivedAt = getLongExtra(HyperVivoPodsAction.EXTRA_CONNECTION_POPUP_EVENT_TIME, 0L)
    return receivedAt.takeIf { it > 0L && SystemClock.elapsedRealtime() - it in 0L until DISMISS_DELAY_MS }
}

private fun Intent.popupProductId(): String? =
    getStringExtra("product_id")?.takeIf { it.isNotBlank() && it != "000000" }

private fun Intent.popupColor(): Int? =
    getIntExtra("artwork_color", -1).takeIf { it in 0..15 }
