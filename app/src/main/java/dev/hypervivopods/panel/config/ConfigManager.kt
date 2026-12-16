package dev.hypervivopods.panel.config

import android.content.SharedPreferences
import android.util.Log
import io.github.libxposed.service.XposedService
import java.util.HashSet
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.json.JSONObject

@Serializable
data class AppConfig(
    val fakeDeviceId: String = ConfigManager.DEFAULT_FAKE_DEVICE_ID,
    val fakeSupportCaps: String = ConfigManager.DEFAULT_FAKE_SUPPORT_CAPS,
    val milinkEnabled: Boolean = true,
    val logLevel: Int = ConfigManager.LOG_LEVEL_BASIC,
    val showConnectionBatteryIsland: Boolean = true,
    val showIslandOnConnect: Boolean = true,
    val temporaryBatteryIslandDurationSeconds: Int = ConfigManager.DEFAULT_TEMPORARY_BATTERY_ISLAND_DURATION_SECONDS,
    val notificationClickAction: Int = ConfigManager.NOTIFICATION_CLICK_MODULE_POPUP,
    val moreClickAction: Int = ConfigManager.MORE_CLICK_MODULE,
    val milinkCardFeatures: Set<Int> = ConfigManager.DEFAULT_MILINK_CARD_FEATURES,
    val autoGameMode: Boolean = false,
    val focusNotification: Boolean = true,
    val showFocusOnConnect: Boolean = true,
    val showFocusWhenInEar: Boolean = false,
    val showIslandWhenInEar: Boolean = false,
    val forceHeadsetIcon: Boolean = true,
    val leAudio: LeAudioConfig = LeAudioConfig(),
    val focusNotificationQuickActions: Boolean = true,
    val autoSwitchAudioOutput: Boolean = false,
)

object ConfigManager {
    private const val TAG = "HyperVivoPods-Config"
    const val PREFS_NAME = "hypervivopods_settings"
    const val PREF_KEY_CONFIG_JSON = "config_json"
    const val PREF_KEY_FAKE_DEVICE_ID = "fake_device_id"
    const val PREF_KEY_FAKE_SUPPORT_CAPS = "fake_support_caps"
    const val PREF_KEY_MILINK_ENABLED = "milink_enabled"
    const val PREF_KEY_LOG_LEVEL = "log_level"
    const val PREF_KEY_SHOW_CONNECTION_BATTERY_ISLAND = "show_connection_battery_island"
    const val PREF_KEY_SHOW_ISLAND_ON_CONNECT = "show_island_on_connect"
    private const val PREF_KEY_TEMPORARY_BATTERY_ISLAND_DURATION_SECONDS = "temporary_battery_island_duration_seconds"
    private const val LEGACY_ISLAND_MODE = "island_mode"
    private const val LEGACY_ISLAND_SHOW_TIMINGS = "island_show_timings"
    const val PREF_KEY_NOTIFICATION_CLICK_ACTION = "notification_click_action"
    const val PREF_KEY_MORE_CLICK_ACTION = "more_click_action"
    const val PREF_KEY_MILINK_CARD_FEATURES = "milink_card_features"
    const val PREF_KEY_AUTO_GAME_MODE = "auto_game_mode"
    const val PREF_KEY_FOCUS_NOTIFICATION = "focus_notification"
    const val PREF_KEY_SHOW_FOCUS_ON_CONNECT = "show_focus_on_connect"
    const val PREF_KEY_SHOW_FOCUS_WHEN_IN_EAR = "show_focus_when_in_ear"
    const val PREF_KEY_SHOW_ISLAND_WHEN_IN_EAR = "show_island_when_in_ear"
    const val PREF_KEY_FORCE_HEADSET_ICON = "force_headset_icon"
    const val PREF_KEY_FOCUS_NOTIFICATION_QUICK_ACTIONS = "focus_notification_quick_actions"
    const val DEFAULT_TEMPORARY_BATTERY_ISLAND_DURATION_SECONDS = 4
    val TEMPORARY_BATTERY_ISLAND_DURATION_OPTIONS = listOf(1, 3, 4, 5, 10)
    const val DEFAULT_FAKE_DEVICE_ID = "01010607"
    const val DEFAULT_FAKE_SUPPORT_CAPS = "000000000000000010000000"
    const val LOG_LEVEL_OFF = 0
    const val LOG_LEVEL_BASIC = 1
    const val LOG_LEVEL_DEBUG = 2
    const val NOTIFICATION_CLICK_MODULE_POPUP = 0
    const val NOTIFICATION_CLICK_SYSTEM_SETTINGS = 1
    const val NOTIFICATION_CLICK_HEYTAP = 2
    const val MORE_CLICK_HEYTAP = 0
    const val MORE_CLICK_SYSTEM_SETTINGS = 1
    const val MORE_CLICK_MODULE = 2
    const val SPATIAL_AUDIO_OFF = 0
    const val SPATIAL_AUDIO_FIXED = 1
    const val SPATIAL_AUDIO_HEAD_TRACKING = 2
    const val MILINK_CARD_GAME_MODE = 0
    const val MILINK_CARD_SPATIAL_AUDIO = 1
    const val MILINK_CARD_FIND_EARBUDS = 2
    val DEFAULT_MILINK_CARD_FEATURES = setOf(MILINK_CARD_GAME_MODE, MILINK_CARD_SPATIAL_AUDIO)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var cachedConfig: AppConfig = AppConfig()

    fun init(prefs: SharedPreferences) {
        val oldConfig = cachedConfig
        cachedConfig = readConfig(prefs, "init")
        logConfigChange("init", oldConfig, cachedConfig)
    }

    fun refreshFromPrefs(prefs: SharedPreferences): AppConfig {
        val oldConfig = cachedConfig
        return readConfig(prefs, "refreshFromPrefs").also {
            cachedConfig = it
            logConfigChange("refreshFromPrefs", oldConfig, it)
        }
    }

    fun current(): AppConfig = cachedConfig

    fun fakeDeviceId(): String = current().fakeDeviceId.normalizedFakeDeviceId()

    fun fakeSupportCaps(): String = current().fakeSupportCaps.normalizedFakeSupportCaps()

    fun milinkEnabled(): Boolean = current().milinkEnabled

    fun logLevel(): Int = current().logLevel.coerceIn(LOG_LEVEL_OFF, LOG_LEVEL_DEBUG)

    fun showConnectionBatteryIsland(): Boolean = current().showConnectionBatteryIsland

    fun showIslandOnConnect(): Boolean = current().showIslandOnConnect

    fun notificationClickAction(): Int = current().notificationClickAction.coerceIn(NOTIFICATION_CLICK_MODULE_POPUP, NOTIFICATION_CLICK_HEYTAP)

    fun moreClickAction(): Int = current().moreClickAction.coerceIn(MORE_CLICK_HEYTAP, MORE_CLICK_MODULE)

    fun milinkCardFeatures(): Set<Int> = current().milinkCardFeatures.normalizedMilinkCardFeatures()

    fun autoGameMode(): Boolean = current().autoGameMode

    fun focusNotification(): Boolean = current().focusNotification

    fun showFocusOnConnect(): Boolean = current().showFocusOnConnect

    fun showFocusWhenInEar(): Boolean = current().showFocusWhenInEar

    fun showIslandWhenInEar(): Boolean = current().showIslandWhenInEar

    fun forceHeadsetIcon(): Boolean = current().forceHeadsetIcon

    fun fakeSupport(): String = "${fakeDeviceId()},${fakeSupportCaps()}"

    fun updateFakeDeviceId(prefs: SharedPreferences, fakeDeviceId: String) {
        val config = current().copy(fakeDeviceId = fakeDeviceId.normalizedFakeDeviceId())
        save(prefs, config)
    }

    fun updateFakeDeviceId(prefs: SharedPreferences, service: XposedService?, fakeDeviceId: String) {
        val config = current().copy(fakeDeviceId = fakeDeviceId.normalizedFakeDeviceId())
        save(prefs, service, config)
    }

    fun updateFakeSupportCaps(prefs: SharedPreferences, service: XposedService?, caps: String) {
        val config = current().copy(fakeSupportCaps = caps.normalizedFakeSupportCaps())
        save(prefs, service, config)
    }

    fun updateMilinkEnabled(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(milinkEnabled = enabled))
    }

    fun updateLogLevel(prefs: SharedPreferences, service: XposedService?, logLevel: Int) {
        val config = current().copy(logLevel = logLevel.coerceIn(LOG_LEVEL_OFF, LOG_LEVEL_DEBUG))
        save(prefs, service, config)
    }

    fun updateShowConnectionBatteryIsland(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(showConnectionBatteryIsland = enabled))
    }

    fun updateShowIslandOnConnect(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(showIslandOnConnect = enabled))
    }

    fun updateTemporaryBatteryIslandDuration(prefs: SharedPreferences, service: XposedService?, durationSeconds: Int) {
        val seconds = normalizeTemporaryBatteryIslandDuration(durationSeconds)
        save(prefs, service, current().copy(temporaryBatteryIslandDurationSeconds = seconds))
    }

    fun updateNotificationClickAction(prefs: SharedPreferences, service: XposedService?, action: Int) {
        val config = current().copy(notificationClickAction = action.coerceIn(NOTIFICATION_CLICK_MODULE_POPUP, NOTIFICATION_CLICK_HEYTAP))
        save(prefs, service, config)
    }

    fun updateMoreClickAction(prefs: SharedPreferences, service: XposedService?, action: Int) {
        val config = current().copy(moreClickAction = action.coerceIn(MORE_CLICK_HEYTAP, MORE_CLICK_MODULE))
        save(prefs, service, config)
    }

    fun updateMilinkCardFeatures(prefs: SharedPreferences, service: XposedService?, features: Set<Int>) {
        save(prefs, service, current().copy(milinkCardFeatures = features.normalizedMilinkCardFeatures()))
    }

    fun updateAutoGameMode(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(autoGameMode = enabled))
    }

    fun updateAutoSwitchAudioOutput(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(autoSwitchAudioOutput = enabled))
    }

    fun updateFocusNotification(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(focusNotification = enabled))
    }

    fun updateShowFocusOnConnect(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(showFocusOnConnect = enabled))
    }

    fun updateShowFocusWhenInEar(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(showFocusWhenInEar = enabled))
    }

    fun updateShowIslandWhenInEar(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(showIslandWhenInEar = enabled))
    }

    fun updateFocusNotificationQuickActions(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(focusNotificationQuickActions = enabled))
    }

    fun updateForceHeadsetIcon(prefs: SharedPreferences, service: XposedService?, enabled: Boolean) {
        save(prefs, service, current().copy(forceHeadsetIcon = enabled))
    }

    fun updateLeAudio(prefs: SharedPreferences, service: XposedService?, config: LeAudioConfig) {
        save(prefs, service, current().copy(leAudio = config.normalized()))
    }

    fun save(prefs: SharedPreferences, config: AppConfig) {
        val oldConfig = cachedConfig
        val normalized = config.copy(fakeDeviceId = config.fakeDeviceId.normalizedFakeDeviceId(), leAudio = config.leAudio.normalized())
        cachedConfig = normalized
        writePrefs(prefs, normalized)
        logConfigChange("save", oldConfig, normalized)
    }

    fun save(prefs: SharedPreferences, service: XposedService?, config: AppConfig) {
        val oldConfig = cachedConfig
        val normalized = config.copy(fakeDeviceId = config.fakeDeviceId.normalizedFakeDeviceId(), leAudio = config.leAudio.normalized())
        cachedConfig = normalized
        writePrefs(prefs, normalized)
        service?.getRemotePreferences(PREFS_NAME)?.let { remotePrefs ->
            writePrefs(remotePrefs, normalized)
            Log.d(TAG, "save remote prefs class=${remotePrefs.javaClass.name} fakeDeviceId=${normalized.fakeDeviceId}")
        } ?: Log.w(TAG, "save remote prefs skipped: LSPosed service is null")
        logConfigChange("save", oldConfig, normalized)
    }

    private fun writePrefs(prefs: SharedPreferences, config: AppConfig) {
        prefs.edit()
            .putString(PREF_KEY_CONFIG_JSON, json.encodeToString(AppConfig.serializer(), config))
            .putString(PREF_KEY_FAKE_DEVICE_ID, config.fakeDeviceId)
            .putString(PREF_KEY_FAKE_SUPPORT_CAPS, config.fakeSupportCaps)
            .putBoolean(PREF_KEY_MILINK_ENABLED, config.milinkEnabled)
            .putInt(PREF_KEY_LOG_LEVEL, config.logLevel)
            .putBoolean(PREF_KEY_SHOW_CONNECTION_BATTERY_ISLAND, config.showConnectionBatteryIsland)
            .putBoolean(PREF_KEY_SHOW_ISLAND_ON_CONNECT, config.showIslandOnConnect)
            .putInt(PREF_KEY_TEMPORARY_BATTERY_ISLAND_DURATION_SECONDS, config.temporaryBatteryIslandDurationSeconds)
            .remove(LEGACY_ISLAND_MODE)
            .remove(LEGACY_ISLAND_SHOW_TIMINGS)
            .putInt(PREF_KEY_NOTIFICATION_CLICK_ACTION, config.notificationClickAction)
            .putInt(PREF_KEY_MORE_CLICK_ACTION, config.moreClickAction)
            .putStringSet(PREF_KEY_MILINK_CARD_FEATURES, remoteStringSet(config.milinkCardFeatures))
            .putBoolean(PREF_KEY_AUTO_GAME_MODE, config.autoGameMode)
            .putBoolean(PREF_KEY_FOCUS_NOTIFICATION, config.focusNotification)
            .putBoolean(PREF_KEY_SHOW_FOCUS_ON_CONNECT, config.showFocusOnConnect)
            .putBoolean(PREF_KEY_SHOW_FOCUS_WHEN_IN_EAR, config.showFocusWhenInEar)
            .putBoolean(PREF_KEY_SHOW_ISLAND_WHEN_IN_EAR, config.showIslandWhenInEar)
            .putBoolean(PREF_KEY_FOCUS_NOTIFICATION_QUICK_ACTIONS, config.focusNotificationQuickActions)
            .putBoolean(PREF_KEY_FORCE_HEADSET_ICON, config.forceHeadsetIcon)
            .commit()
    }

    internal fun remoteStringSet(values: Set<Int>): HashSet<String> =
        HashSet<String>(values.size).apply { values.forEach { add(it.toString()) } }

    private fun readConfig(prefs: SharedPreferences, source: String): AppConfig {
        val directFakeDeviceId = prefs.getString(PREF_KEY_FAKE_DEVICE_ID, null)
        val directFakeSupportCaps = prefs.getString(PREF_KEY_FAKE_SUPPORT_CAPS, null)
        val directMilinkEnabled = prefs.takeIf { it.contains(PREF_KEY_MILINK_ENABLED) }
            ?.getBoolean(PREF_KEY_MILINK_ENABLED, true)
        val directLogLevel = prefs.getInt(PREF_KEY_LOG_LEVEL, Int.MIN_VALUE)
        val directNotificationClickAction = prefs.getInt(PREF_KEY_NOTIFICATION_CLICK_ACTION, Int.MIN_VALUE)
        val directMoreClickAction = prefs.getInt(PREF_KEY_MORE_CLICK_ACTION, Int.MIN_VALUE)
        val directMilinkCardFeatures = prefs.getStringSet(PREF_KEY_MILINK_CARD_FEATURES, null)
            ?.mapNotNull(String::toIntOrNull)
            ?.toSet()
        val directAutoGameMode = prefs.takeIf { it.contains(PREF_KEY_AUTO_GAME_MODE) }
            ?.getBoolean(PREF_KEY_AUTO_GAME_MODE, false)
        val directFocusNotification = prefs.takeIf { it.contains(PREF_KEY_FOCUS_NOTIFICATION) }
            ?.getBoolean(PREF_KEY_FOCUS_NOTIFICATION, true)
        val directShowFocusOnConnect = prefs.takeIf { it.contains(PREF_KEY_SHOW_FOCUS_ON_CONNECT) }
            ?.getBoolean(PREF_KEY_SHOW_FOCUS_ON_CONNECT, true)
        val directShowIslandOnConnect = prefs.takeIf { it.contains(PREF_KEY_SHOW_ISLAND_ON_CONNECT) }
            ?.getBoolean(PREF_KEY_SHOW_ISLAND_ON_CONNECT, true)
        val directShowFocusWhenInEar = prefs.takeIf { it.contains(PREF_KEY_SHOW_FOCUS_WHEN_IN_EAR) }
            ?.getBoolean(PREF_KEY_SHOW_FOCUS_WHEN_IN_EAR, false)
        val directShowIslandWhenInEar = prefs.takeIf { it.contains(PREF_KEY_SHOW_ISLAND_WHEN_IN_EAR) }
            ?.getBoolean(PREF_KEY_SHOW_ISLAND_WHEN_IN_EAR, false)
        val directQuickActions = prefs.takeIf { it.contains(PREF_KEY_FOCUS_NOTIFICATION_QUICK_ACTIONS) }
            ?.getBoolean(PREF_KEY_FOCUS_NOTIFICATION_QUICK_ACTIONS, true)
        val directForceHeadsetIcon = prefs.takeIf { it.contains(PREF_KEY_FORCE_HEADSET_ICON) }
            ?.getBoolean(PREF_KEY_FORCE_HEADSET_ICON, true)
        val raw = prefs.getString(PREF_KEY_CONFIG_JSON, null)
        logPrefsSnapshot(source, prefs, directFakeDeviceId, raw)
        val config = raw?.let {
            runCatching { json.decodeFromString(AppConfig.serializer(), it) }.getOrNull()
        } ?: AppConfig()
        val temporaryBatteryIslandDurationSeconds = normalizeTemporaryBatteryIslandDuration(
            prefs.getInt(PREF_KEY_TEMPORARY_BATTERY_ISLAND_DURATION_SECONDS, config.temporaryBatteryIslandDurationSeconds),
        )
        val showConnectionBatteryIsland = if (prefs.contains(PREF_KEY_SHOW_CONNECTION_BATTERY_ISLAND)) {
            prefs.getBoolean(PREF_KEY_SHOW_CONNECTION_BATTERY_ISLAND, true)
        } else {
            val legacyMode = prefs.getInt(LEGACY_ISLAND_MODE, -1).takeIf { it in 0..2 }
                ?: raw?.let { runCatching { JSONObject(it).optInt("islandMode", -1) }.getOrNull() }
                    ?.takeIf { it in 0..2 }
            legacyMode?.let { it != 0 } ?: config.showConnectionBatteryIsland
        }
        val migratedMoreClickAction = if (prefs.getBoolean("open_heytap", false)) MORE_CLICK_HEYTAP else config.moreClickAction
        if (!directFakeDeviceId.isNullOrBlank()) {
            return config.copy(
                fakeDeviceId = directFakeDeviceId.normalizedFakeDeviceId(),
                fakeSupportCaps = directFakeSupportCaps?.normalizedFakeSupportCaps() ?: config.fakeSupportCaps,
                milinkEnabled = directMilinkEnabled ?: config.milinkEnabled,
                logLevel = directLogLevel.takeIf { it != Int.MIN_VALUE } ?: config.logLevel,
                showConnectionBatteryIsland = showConnectionBatteryIsland,
                temporaryBatteryIslandDurationSeconds = temporaryBatteryIslandDurationSeconds,
                notificationClickAction = directNotificationClickAction.takeIf { it != Int.MIN_VALUE } ?: config.notificationClickAction,
                moreClickAction = directMoreClickAction.takeIf { it != Int.MIN_VALUE } ?: migratedMoreClickAction,
                milinkCardFeatures = directMilinkCardFeatures ?: config.milinkCardFeatures,
                autoGameMode = directAutoGameMode ?: config.autoGameMode,
                focusNotification = directFocusNotification ?: config.focusNotification,
                showFocusOnConnect = directShowFocusOnConnect ?: config.showFocusOnConnect,
                showFocusWhenInEar = directShowFocusWhenInEar ?: config.showFocusWhenInEar,
                showIslandOnConnect = directShowIslandOnConnect ?: config.showIslandOnConnect,
                showIslandWhenInEar = directShowIslandWhenInEar ?: config.showIslandWhenInEar,
                focusNotificationQuickActions = directQuickActions ?: config.focusNotificationQuickActions,
                forceHeadsetIcon = directForceHeadsetIcon ?: config.forceHeadsetIcon,
            ).normalized()
        }
        return config.copy(
            fakeDeviceId = config.fakeDeviceId.normalizedFakeDeviceId(),
            fakeSupportCaps = directFakeSupportCaps?.normalizedFakeSupportCaps() ?: config.fakeSupportCaps,
            milinkEnabled = directMilinkEnabled ?: config.milinkEnabled,
            logLevel = directLogLevel.takeIf { it != Int.MIN_VALUE } ?: config.logLevel,
            showConnectionBatteryIsland = showConnectionBatteryIsland,
            temporaryBatteryIslandDurationSeconds = temporaryBatteryIslandDurationSeconds,
            notificationClickAction = directNotificationClickAction.takeIf { it != Int.MIN_VALUE } ?: config.notificationClickAction,
            moreClickAction = directMoreClickAction.takeIf { it != Int.MIN_VALUE } ?: migratedMoreClickAction,
            milinkCardFeatures = directMilinkCardFeatures ?: config.milinkCardFeatures,
            autoGameMode = directAutoGameMode ?: config.autoGameMode,
            focusNotification = directFocusNotification ?: config.focusNotification,
            showFocusOnConnect = directShowFocusOnConnect ?: config.showFocusOnConnect,
            showFocusWhenInEar = directShowFocusWhenInEar ?: config.showFocusWhenInEar,
            showIslandOnConnect = directShowIslandOnConnect ?: config.showIslandOnConnect,
            showIslandWhenInEar = directShowIslandWhenInEar ?: config.showIslandWhenInEar,
            focusNotificationQuickActions = directQuickActions ?: config.focusNotificationQuickActions,
            forceHeadsetIcon = directForceHeadsetIcon ?: config.forceHeadsetIcon,
        ).normalized()
    }

    private fun AppConfig.normalized(): AppConfig = copy(
        leAudio = leAudio.normalized(),
        fakeDeviceId = fakeDeviceId.normalizedFakeDeviceId(),
        fakeSupportCaps = fakeSupportCaps.normalizedFakeSupportCaps(),
        logLevel = logLevel.coerceIn(LOG_LEVEL_OFF, LOG_LEVEL_DEBUG),
        notificationClickAction = notificationClickAction.coerceIn(NOTIFICATION_CLICK_MODULE_POPUP, NOTIFICATION_CLICK_HEYTAP),
        moreClickAction = moreClickAction.coerceIn(MORE_CLICK_HEYTAP, MORE_CLICK_MODULE),
        milinkCardFeatures = milinkCardFeatures.normalizedMilinkCardFeatures(),
    )

    internal fun normalizeTemporaryBatteryIslandDuration(seconds: Int): Int =
        seconds.takeIf { it in TEMPORARY_BATTERY_ISLAND_DURATION_OPTIONS }
            ?: DEFAULT_TEMPORARY_BATTERY_ISLAND_DURATION_SECONDS

    private fun String.normalizedFakeDeviceId(): String = trim().takeIf { it.isNotEmpty() } ?: DEFAULT_FAKE_DEVICE_ID

    private fun String.normalizedFakeSupportCaps(): String = trim()
        .replace(",", "")
        .filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
        .takeIf { it.isNotEmpty() }
        ?.uppercase()
        ?: DEFAULT_FAKE_SUPPORT_CAPS

    private fun Set<Int>.normalizedMilinkCardFeatures(): Set<Int> = buildSet {
        if (MILINK_CARD_SPATIAL_AUDIO in this@normalizedMilinkCardFeatures) add(MILINK_CARD_SPATIAL_AUDIO)
        when {
            MILINK_CARD_FIND_EARBUDS in this@normalizedMilinkCardFeatures -> add(MILINK_CARD_FIND_EARBUDS)
            MILINK_CARD_GAME_MODE in this@normalizedMilinkCardFeatures -> add(MILINK_CARD_GAME_MODE)
        }
    }

    private fun logConfigChange(source: String, oldConfig: AppConfig, newConfig: AppConfig) {
        val changes = changedFields(oldConfig, newConfig)
        if (changes.isEmpty()) {
            Log.d(TAG, "$source config unchanged: $newConfig")
        } else {
            Log.d(TAG, "$source config changed: ${changes.joinToString()}")
        }
    }

    private fun logPrefsSnapshot(source: String, prefs: SharedPreferences, directFakeDeviceId: String?, rawConfig: String?) {
        val all = runCatching { prefs.all }.getOrElse { error -> mapOf("<getAllError>" to error.message) }
        Log.d(
            TAG,
            "$source prefs snapshot class=${prefs.javaClass.name} keys=${all.keys.sorted()} " +
                "$PREF_KEY_FAKE_DEVICE_ID=$directFakeDeviceId $PREF_KEY_CONFIG_JSON=$rawConfig all=$all"
        )
    }

    private fun changedFields(oldConfig: AppConfig, newConfig: AppConfig): List<String> {
        return buildList {
            if (oldConfig.leAudio != newConfig.leAudio) {
                add("leAudio=${oldConfig.leAudio}->${newConfig.leAudio}")
            }
            if (oldConfig.fakeDeviceId != newConfig.fakeDeviceId) {
                add("fakeDeviceId=${oldConfig.fakeDeviceId}->${newConfig.fakeDeviceId}")
            }
            if (oldConfig.fakeSupportCaps != newConfig.fakeSupportCaps) {
                add("fakeSupportCaps=${oldConfig.fakeSupportCaps}->${newConfig.fakeSupportCaps}")
            }
            if (oldConfig.milinkEnabled != newConfig.milinkEnabled) {
                add("milinkEnabled=${oldConfig.milinkEnabled}->${newConfig.milinkEnabled}")
            }
            if (oldConfig.logLevel != newConfig.logLevel) {
                add("logLevel=${oldConfig.logLevel}->${newConfig.logLevel}")
            }
            if (oldConfig.showConnectionBatteryIsland != newConfig.showConnectionBatteryIsland) {
                add("showConnectionBatteryIsland=${oldConfig.showConnectionBatteryIsland}->${newConfig.showConnectionBatteryIsland}")
            }
            if (oldConfig.showIslandOnConnect != newConfig.showIslandOnConnect) {
                add("showIslandOnConnect=${oldConfig.showIslandOnConnect}->${newConfig.showIslandOnConnect}")
            }
            if (oldConfig.temporaryBatteryIslandDurationSeconds != newConfig.temporaryBatteryIslandDurationSeconds) {
                add("temporaryBatteryIslandDurationSeconds=${oldConfig.temporaryBatteryIslandDurationSeconds}->${newConfig.temporaryBatteryIslandDurationSeconds}")
            }
            if (oldConfig.notificationClickAction != newConfig.notificationClickAction) {
                add("notificationClickAction=${oldConfig.notificationClickAction}->${newConfig.notificationClickAction}")
            }
            if (oldConfig.moreClickAction != newConfig.moreClickAction) {
                add("moreClickAction=${oldConfig.moreClickAction}->${newConfig.moreClickAction}")
            }
            if (oldConfig.milinkCardFeatures != newConfig.milinkCardFeatures) {
                add("milinkCardFeatures=${oldConfig.milinkCardFeatures}->${newConfig.milinkCardFeatures}")
            }
            if (oldConfig.autoGameMode != newConfig.autoGameMode) {
                add("autoGameMode=${oldConfig.autoGameMode}->${newConfig.autoGameMode}")
            }
            if (oldConfig.focusNotification != newConfig.focusNotification) {
                add("focusNotification=${oldConfig.focusNotification}->${newConfig.focusNotification}")
            }
            if (oldConfig.showFocusOnConnect != newConfig.showFocusOnConnect) {
                add("showFocusOnConnect=${oldConfig.showFocusOnConnect}->${newConfig.showFocusOnConnect}")
            }
            if (oldConfig.showFocusWhenInEar != newConfig.showFocusWhenInEar) {
                add("showFocusWhenInEar=${oldConfig.showFocusWhenInEar}->${newConfig.showFocusWhenInEar}")
            }
            if (oldConfig.showIslandWhenInEar != newConfig.showIslandWhenInEar) {
                add("showIslandWhenInEar=${oldConfig.showIslandWhenInEar}->${newConfig.showIslandWhenInEar}")
            }
            if (oldConfig.forceHeadsetIcon != newConfig.forceHeadsetIcon) {
                add("forceHeadsetIcon=${oldConfig.forceHeadsetIcon}->${newConfig.forceHeadsetIcon}")
            }
        }
    }
}
