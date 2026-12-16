package dev.hypervivopods.panel.pods

import android.content.Context
import dev.hypervivopods.panel.bluetooth.isVivoEarphoneName
import java.util.UUID

data class DeviceCapabilities(
    val adaptiveSupported: Boolean,
    /** The model whitelist exposes the head-tracking option. */
    val spatialAudioSupported: Boolean,
    /** The model whitelist exposes spatial effects as a two-state control. */
    val spatialSoundSwitchSupported: Boolean,
    val ancImplementation: AncImplementation,
    val dualDeviceSupported: Boolean = false,
    val customEqSupported: Boolean = false,
    val eqPresets: List<EqPresetInfo> = emptyList(),
    val customEqFrequencies: List<Int> = emptyList(),
    val customEqMaxPresets: Int = 0,
    val gameModeFeatureId: Int = GameModeFeature.LOW_LATENCY,
    val gameModeSupported: Boolean = false,
    val hiResSupported: Boolean = false,
    val hiResLossless: Boolean = false,
    val spatialHiResMutex: Boolean = false,
    val calibration: CalibrationCapability = CalibrationCapability(),
    val findEarbudsSupported: Boolean = false,
    val gestures: GestureCapability = GestureCapability(),
    val preferredRfcommUuid: UUID? = null,
    val basicAncOnly: Boolean = false,
    /** False for vivo models whose feature mask reports no noise cancellation (e.g. TWS Air). */
    val ancSupported: Boolean = true,
    /** vivo models with `earphone_monitor` in the official config expose wear detection 0x0103. */
    val wearMonitorSupported: Boolean = false,
    /** vivo models with `hearing_protection` in the official config expose 0x0152. */
    val hearingProtectionSupported: Boolean = false,
)

@kotlinx.serialization.Serializable
data class EqPresetInfo(
    val id: Int,
    val name: String,
    val modeType: Int = -1,
    val summaryId: Int = 0,
    val tag: Int = 0,
)

@kotlinx.serialization.Serializable
data class EqDevicePreset(
    val id: Int,
    val name: String,
    val selected: Boolean = false,
    val minValue: Int = -6,
    val maxValue: Int = 6,
    val frequencies: List<Int> = emptyList(),
    val gains: List<Int> = emptyList(),
)

object EqDefaults {
    const val MAX_NAME_BYTES = 255
    val FREQUENCIES = listOf(62, 250, 1000, 4000, 8000, 16000)
}

fun detectDeviceCapabilities(
    context: Context? = null,
    deviceName: String,
    productId: String? = null,
): DeviceCapabilities {
    // vivo/iQOO TWS buds are not in the OPPO model whitelist, but they support the same
    // core controls over GAIA: ANC, game low latency, find earbuds and multi-device (dual)
    // connection. Official tws_config.json declares these features per model; nearly all
    // recent models (Air3/Air3 Pro/TWS 3 family) expose dual_connection.
    if (isVivoEarphoneName(deviceName)) {
        // Resolve the concrete model from the official vivo TWS app's tws_config.json (43 unique
        // models) so each model only exposes the features it actually supports. Unknown vivo/iQOO
        // names fall back to a modern full-featured v4 spec instead of being dropped entirely.
        val spec = VivoModelRegistry.match(deviceName)

        // vivo "音效" (DeepX) presets use GAIA 0x0118; ids equal the wire eq_type byte so the
        // existing EqualizerPage can select them directly. IDs intentionally match the values
        // verified against the official app capture (0/1/2/3/5). Only models whose feature mask
        // has audio_effect > 0 expose the sound-effect entry.
        val vivoEqPresets = if (spec?.eq != false) {
            VivoProtocol.AUDIO_EFFECT_PRESETS.map { preset ->
                EqPresetInfo(id = preset.id, name = preset.name, modeType = preset.id)
            }
        } else {
            emptyList()
        }
        // vivo "快捷操作" is exposed through the existing gesture page. Function ids are UI ids
        // (VivoProtocol.UI_FUNC_*, rendered by GestureControlPage's label table); the controller
        // maps them to the wire value domain of each gesture before sending.
        //
        // Every row has its OWN option set, taken from the official APK's preference arrays:
        //   double tap  (0x0102)      play/pause, prev, next, voice, translate, none
        //   triple      (0x0131[06])  prev, next, voice, translate, none
        //   long press  (0x0131[05])  开/关降噪, 开/关通透, 降噪<->通透, 三态循环, none
        //   swipe       (0x0106)      volume on/off
        // Sharing one list (what an earlier build did) offered "next track" on a long press,
        // where the same byte means "降噪<->通透".
        //
        // wireAction carries the vivo gesture KIND so RfcommController can route each row to the
        // right command: 2 = double tap (0x0102), 5 = long press (0x0131 [0x05]), 6 = triple
        // press (0x0131 [0x06]), 7 = swipe volume (0x0106). `action` stays the UI row identity
        // used for labels/preview (2 double, 3 triple, 5 swipe, 6 long press).
        val vivoDoubleTapFunctions = VivoProtocol.UI_DOUBLE_TAP_FUNCTIONS
        val vivoTripleFunctions = VivoProtocol.UI_TRIPLE_FUNCTIONS
        val vivoLongPressFunctions = VivoProtocol.UI_LONG_PRESS_FUNCTIONS
        // Swipe only has an on/off meaning: 0 = none, 7 = "volume" (the OPPO-shaped id that
        // functionLabel maps to gesture_volume).
        val vivoSwipeFunctions = listOf(0, 7)
        val vivoGestures = if (spec?.gesture != false) {
            GestureCapability(
                rows = listOf(
                    GestureRow(action = 2, button = 1, wireAction = 2, functions = vivoDoubleTapFunctions, shared = true, isCall = false),
                    GestureRow(action = 3, button = 1, wireAction = 6, functions = vivoTripleFunctions, shared = true, isCall = false),
                    // action = 11 (not 6) so the row reads 长按: vivo's own wording
                    // ("Press and hold actions") instead of OPPO's 超长按.
                    GestureRow(action = 11, button = 1, wireAction = 5, functions = vivoLongPressFunctions, shared = true, isCall = false),
                    GestureRow(action = 5, button = 1, wireAction = 7, functions = vivoSwipeFunctions, shared = true, isCall = false),
                ),
                reportSupported = false,
                // Call touch is a pair of GLOBAL switches (0x0150 [0x03][mode]), not per-ear
                // rows: the official "操作控制" page renders them as two SwitchPreferences in
                // its long-press / custom-action sections. A single dropdown row could only
                // ever express one of the two bits.
                callTouch = true,
            )
        } else {
            GestureCapability()
        }
        val ancSupported = spec?.anc ?: true
        // Spatial audio (GAIA 0x0139) is not HCI-captured, but the official vivo app's logic is
        // fully reverse-engineered (set_spatial_audio -> cmd 313, payload [mode][0][0], mode
        // 0=off/1=fixed/2=head-tracking). Per the user's directive we implement the app logic for
        // uncaptured features, so expose the 3-way dropdown for models whose official feature
        // flag (spatial_audio / spatial_audio_3d) is set (TWS 5 / Headphones / Buds Clip family).
        val spatialSupported = spec?.spatial == true
        return DeviceCapabilities(
            adaptiveSupported = false,
            spatialAudioSupported = spatialSupported,
            spatialSoundSwitchSupported = false,
            ancImplementation = AncImplementation.STANDARD,
            ancSupported = ancSupported,
            dualDeviceSupported = spec?.dual ?: true,
            gameModeSupported = spec?.game ?: true,
            findEarbudsSupported = spec?.find ?: true,
            eqPresets = vivoEqPresets,
            gestures = vivoGestures,
            preferredRfcommUuid = VivoProtocol.RFCOMM_UUID,
            basicAncOnly = true,
            wearMonitorSupported = VivoModelRegistry.supportsWearDetection(spec?.key),
            hearingProtectionSupported = VivoModelRegistry.supportsHearingProtection(spec?.key),
        )
    }
    // This module only supports vivo / iQOO TWS earbuds, all of which are handled above.
    // Non-vivo devices get a conservative default so UI code never crashes on an unknown name.
    return DeviceCapabilities(
        adaptiveSupported = false,
        spatialAudioSupported = false,
        spatialSoundSwitchSupported = false,
        ancImplementation = AncImplementation.STANDARD,
        basicAncOnly = true,
    )
}

internal fun DeviceCapabilities.ancModePacket(mode: Int): ByteArray? {
    if (basicAncOnly && mode !in 1..3) return null
    val wireMode = if (ancImplementation == AncImplementation.COMPATIBLE) {
        when (mode) {
            1 -> 2
            2 -> 1
            else -> mode
        }
    } else {
        mode
    }
    return when (wireMode) {
        1 -> Enums.ANC_OFF
        2 -> Enums.ANC_NOISE_CANCEL
        3 -> Enums.ANC_TRANSPARENCY
        4 -> Enums.ANC_ADAPTIVE
        5 -> Enums.ANC_NOISE_CANCEL_SMART
        6 -> Enums.ANC_NOISE_CANCEL_LIGHT
        7 -> Enums.ANC_NOISE_CANCEL_MEDIUM
        8 -> Enums.ANC_NOISE_CANCEL_DEEP
        else -> null
    }
}
