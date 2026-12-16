package dev.hypervivopods.panel.pods

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * vivo TWS GAIA-over-RFCOMM protocol.
 *
 * Reverse engineered from live HCI snoops of the official `com.vivo.vivotws` app
 * driving a vivo TWS Air3 Pro (2026-12-13), cross-checked against
 * Zhaoyi-ya/HyperVivoPodsManager `Control/Brands/Vivo`.
 *
 * Frame layout (all multi-byte fields BIG endian, unlike OPPO's little endian AA frames):
 *   FF [version] [flags=00] [payloadLen] [vendor 2B] [cmd 2B] [payload ...]
 *
 * Notes from the captures (direction calibrated against the official app):
 *  - RFCOMM service UUID: 00000837-D102-11E1-9B23-00025B00A5A5 (plain SPP, not LE Audio).
 *  - vendor 0x000A = GAIA handshake; vendor 0x001B = vivo private commands.
 *  - version: handshake 0x0300 and battery 0x0207/0x8207 are ALWAYS v4;
 *    other commands are per-model (Air3 Pro = v3, TWS4/Air3 = v4).
 *  - Command byte is the GAIA logical id: SET uses the LOW id (e.g. 0x0130),
    QUERY the low id +0x10 (0x0230), ACK = SET|0x8000 (0x8130),
    and proactive state report = QUERY|0x8000 (0x8230).
 *    Confirmed by capture3: host sends `1b 01 30 [mode] 04 00` to switch ANC,
    and the buds answer `1b 81 30 [status][mode] ...` plus push `1b 82 30 ...`.
 *  - Some frames (notifications) are wrapped in a GAIA transport envelope:
 *      FF 13 01 [inner frame] chk   /   FF 11 01 [inner frame] chk
 *    The [inner frame] itself is a normal 8+len frame starting at FF.
 */
object VivoProtocol {
    const val TAG = "HyperVivoPods-VivoProtocol"

    /** vivo GAIA RFCOMM service UUID, confirmed in SDP during capture. */
    val RFCOMM_UUID: UUID = UUID.fromString("00000837-D102-11E1-9B23-00025B00A5A5")

    const val PREAMBLE: Int = 0xFF
    const val VENDOR_GAIA: Int = 0x000A
    const val VENDOR_VIVO: Int = 0x001B

    const val VERSION_V3: Int = 0x03
    const val VERSION_V4: Int = 0x04

    // ---- handshake / notification registration ----
    const val CMD_HANDSHAKE: Int = 0x0300       // vendor GAIA, v4, empty payload
    const val CMD_HANDSHAKE_RESPONSE: Int = 0x8300
    const val CMD_REG_NOTIFY_START: Int = 0x0202
    const val CMD_REG_NOTIFY_QUERY: Int = 0x0203
    const val CMD_REG_NOTIFY_ENABLE: Int = 0x0204
    const val CMD_REG_NOTIFY: Int = 0x0205
    const val CMD_REG_NOTIFY_END: Int = 0x0206

    // ---- battery ----
    const val CMD_QUERY_BATTERY: Int = 0x0207   // v4, empty payload
    const val CMD_REPORT_BATTERY: Int = 0x8207  // payload [00][left%][right%][case%][charging bits]

    // ---- noise control (0x30) ----
    // Direction-corrected from capture3.btsnoop (GAIA logical ids, see header):
    //   host->buds SET:   1b 01 30 [mode] 04 00        (payload [mode, reduceModel=0x04, 0x00])
    //   host->buds QUERY: 1b 02 30                     (empty / [0] depending on generation)
    //   buds->host ACK:   1b 81 30 [status][mode] ...
    //   buds->host REPORT:1b 82 30 [status][mode] ...
    // mode byte (all vivo models, from official APK reverse engineering):
    //   0 = noise cancellation, 1 = off, 2 = transparency
    const val CMD_SET_NOISE: Int = 0x0130
    const val CMD_QUERY_NOISE: Int = 0x0230
    const val CMD_ACK_NOISE: Int = 0x8130
    const val CMD_REPORT_NOISE: Int = 0x8230
    const val NOISE_CANCELLATION: Int = 0
    const val NOISE_OFF: Int = 1
    const val NOISE_TRANSPARENCY: Int = 2
    /** Air3 Pro SET suffix: [reduceModel=0x04, 0x00]. TWS3e: [0x03]. TWS4 family: [0x03, 0x01]. */
    fun noiseSetSuffix(modelVersion: Int): ByteArray =
        if (modelVersion == VERSION_V3) byteArrayOf(0x04, 0x00) else byteArrayOf(0x03, 0x01)

    /**
     * Model-aware noise SET suffix. Delegates to the official-app-derived registry so Air3 Pro
     * ([04,00]), TWS3e ([03]) and the v4 family ([03,01]) each get their byte-exact payload.
     */
    fun noiseSetSuffixForDevice(deviceName: String?): ByteArray =
        VivoModelRegistry.noiseSuffixFor(deviceName)

    // ---- low-latency game mode (0x51) ----
    // host->buds SET:    1b 01 51 [value]        (single byte, no reduceModel suffix)
    // host->buds QUERY:  1b 02 51               (empty payload)
    // buds->host ACK:    1b 81 51 [status][value]
    // buds->host REPORT: 1b 82 51 [status][value]
    //
    // Everything below is byte-exact against the official app:
    //  - EarbudSettingsFetcher.fetchEarbudsSettingsFromCommand maps "set_low_latency_gaming"
    //    to logical id 337 = 0x0151 (dexdump @0x5bebc0: const/16 v8, #int 337).
    //  - VivoDataHandlerHelper.d(337, value) falls through the packed-switch at @0x7ae3f4 to
    //    the 0x01d7 case, which returns new byte[]{ (byte) (value & 0xFF) } — a 1-byte payload.
    //  - handleEarbudResponse dispatches BOTH 0x8151 (337) and 0x8251 (593) to
    //    receiveLowGamingACK, which bails out when payload.length < 2 and then reads
    //    payload[1] as the switch state (@0x5bdb2a..0x5bdb62). payload[0] is the status byte.
    //    So the buds must report a *two*-byte ACK; a state byte alone is not accepted by the app.
    const val CMD_SET_LOW_LATENCY: Int = 0x0151
    const val CMD_QUERY_LOW_LATENCY: Int = 0x0251
    const val CMD_ACK_LOW_LATENCY: Int = 0x8151
    const val CMD_REPORT_LOW_LATENCY: Int = 0x8251

    // ---- find earbuds (0x20) ----
    // host->buds SET: 1b 01 20 [0/1]; buds->host ACK/REPORT: 1b 81 20 [status][0/1]
    const val CMD_SET_FIND: Int = 0x0120
    const val CMD_ACK_FIND: Int = 0x8120

    // ---- audio effect / DeepX stereo (0x18) ----
    // Official vivo TWS app "音效" (feature audio_effect, Air3 Pro = 12) switches the
    // in-ear DSP preset. Byte-exact from the official app HCI capture (VivoConstants.cs):
    //   host->buds SET:   1b 01 18 [eq_type]           (payload = 1 byte)
    //   host->buds QUERY: 1b 02 18                     (empty payload)
    //   buds->host ACK:   1b 81 18 [status][eq_type]
    //   buds->host REPORT:1b 82 18 [00][eq_type]
    // eq_type (all models): 0=标准 1=清澈人声 2=超重低音 3=清亮高音 5=悠扬听书
    const val CMD_SET_AUDIO_EFFECT: Int = 0x0118
    const val CMD_QUERY_AUDIO_EFFECT: Int = 0x0218
    const val CMD_ACK_AUDIO_EFFECT: Int = 0x8118
    const val CMD_REPORT_AUDIO_EFFECT: Int = 0x8218

    // ---- spatial audio / 空间音频 (0x39) ----
    // Reverse-engineered from the official vivo TWS app (no HCI capture; per user request we
    // implement the app logic). EarbudSettingsFetcher.fetchEarbudsSettingsFromCommand maps the
    // "set_spatial_audio" key -> GAIA cmd 0x0139 (dexdump @0x5beea0..0x5beeb0, #int 313), and
    // VivoDataHandlerHelper.d(0x139, Integer(mode)) builds a 3-byte payload [mode][0][0]
    // (dexdump @0x7ae2fc: new-array v1,v3,[B; aput-byte v0,v1,0). The app's SpatialAudioMode is
    // 0=off (SPATIAL_AUDIO_CLOSE), 1=fixed (沉浸影音/音乐厅), 2=head-tracking (沉浸模式), which maps
    // 1:1 onto our existing SpatialAudioMode.OFF/FIXED/HEAD_TRACKING.
    // NOTE: an earlier capture mislabelled 0x0218/0x8218 as spatial audio; that is the EQ
    // preset channel and must not be reused here.
    const val CMD_SET_SPATIAL_AUDIO: Int = 0x0139
    const val CMD_QUERY_SPATIAL_AUDIO: Int = 0x0239
    const val CMD_ACK_SPATIAL_AUDIO: Int = 0x8139
    const val CMD_REPORT_SPATIAL_AUDIO: Int = 0x8239
    // Mode values are shared with Packets.SpatialAudioMode (0=off, 1=fixed, 2=head tracking).
    const val SPATIAL_OFF: Int = 0
    const val SPATIAL_FIXED: Int = 1
    const val SPATIAL_HEAD_TRACKING: Int = 2

    /** DeepX EQ preset: wire byte <-> stable UI id (the id equals the wire byte). */
    data class EqPreset(val id: Int, val name: String)
    val AUDIO_EFFECT_PRESETS = listOf(
        EqPreset(0, "标准"),
        EqPreset(1, "清澈人声"),
        EqPreset(2, "超重低音"),
        EqPreset(3, "清亮高音"),
        EqPreset(5, "悠扬听书"),
    )
    fun isAudioEffectPreset(id: Int): Boolean = AUDIO_EFFECT_PRESETS.any { it.id == id }

    // ---- quick operation / touch gestures ----
    // vivo "操作控制" (feature touch_operation, Air3 Pro = 6). Reverse-engineered from the
    // official app (jadx `EarbudSettingsFetcher.fetchEarbudsSettingsFromCommand` @0x5beb28),
    // vendor 0x001B. The structural command is 0x0131 and its FIRST payload byte carries the
    // gesture kind — this is what the buds' ACK handler `receiveLongPressACK` switches on:
    //   0x05 = long press   -> setLeftLongPressFunc / setRightLongPressFunc
    //   0x06 = triple press -> setTriplePressLeft / setTriplePressRight
    //   0x07 = headwear button map (5 bytes, not implemented)
    // So: long press SET 0x0131 = [0x05][leftFunc][rightFunc]
    //     triple press SET 0x0131 = [0x06][leftFunc][rightFunc]   (older builds sent 0x06 for
    //     the long-press row, which silently wrote the TRIPLE-press slot — fixed here.)
    //     media double tap SET 0x0102 = [func]  ONE byte, sent per ear (official
    //     `fetchEarbudsSettingsFromCommand` parses the value as an Integer and `d()` returns
    //     `byte[]{ (byte)value }`); ACK 0x8102 = [status][left][right].
    //     call touch SET 0x0150 = [0x03][mode]  (NOT per ear; see CMD_SET_TOUCH_CALL)
    //     swipe volume SET 0x0106 = [left + right]  single byte (official builds the value as
    //     `Integer.parseInt(left) + Integer.parseInt(right)` -> 0 off / 1 one ear / 2 both).
    const val CMD_SET_DOUBLE_TAP: Int = 0x0102
    const val CMD_ACK_DOUBLE_TAP: Int = 0x8102
    const val CMD_SET_SWIPE_VOLUME: Int = 0x0106
    const val CMD_ACK_SWIPE_VOLUME: Int = 0x8106
    const val CMD_SET_LONG_PRESS: Int = 0x0131
    const val CMD_ACK_LONG_PRESS: Int = 0x8131
    // Call touch is a GLOBAL two-switch setting, not a per-ear gesture. Official
    // `EarbudSettingsFetcher` builds it from the string "x,y" into `new byte[]{(byte)x,(byte)y}`
    // for command 336 (0x0150), and its ACK handler `receiveQuickTouchButtonACK` reads
    // payload[1] as the fixed prefix and payload[2] as the mode bitmap. So:
    //   SET 0x0150 = [0x03][mode]      mode bit1 = 按一下接听/挂断, bit0 = 长按拒接
    //   ACK 0x8150 = [status][0x03][mode]
    // There is NO query command for this value (only SET exists in the official app), which is
    // why the UI remembers the last mode locally.
    const val CMD_SET_TOUCH_CALL: Int = 0x0150
    const val CMD_ACK_TOUCH_CALL: Int = 0x8150
    const val CALL_OP_PREFIX: Int = 0x03
    const val CALL_OP_ANSWER_HANGUP: Int = 0x02
    const val CALL_OP_LONG_PRESS_REJECT: Int = 0x01
    // gesture kind bytes for the 0x0131 payload
    const val TOUCH_KIND_LONG_PRESS: Int = 5
    const val TOUCH_KIND_TRIPLE_PRESS: Int = 6
    const val TOUCH_KIND_HEADWEAR: Int = 7
    // ---- touch-operation value domains ----
    // Taken from the official APK's own preference arrays (aapt2 dump of
    // res/xml/touch_operation_new_layout -> @array/*), so these are the values the buds really
    // store, not a guess.
    //
    // Double tap SET 0x0102 carries ONE byte. The left ear uses 0..6; the right ear is the SAME
    // function with bit4 set (`..._values_left` = 1/2/3/0/5/6 vs `..._values_right` =
    // 17/18/19/16/21/22). ACK 0x8102 = [status][left][right] in that same encoding, so a
    // right-ear byte has to be masked with 0x0F before it is matched against the left table.
    const val DTAP_PLAY_PAUSE: Int = 1
    const val DTAP_PREV: Int = 2
    const val DTAP_NEXT: Int = 3
    const val DTAP_VOICE: Int = 0
    const val DTAP_TRANSLATE: Int = 5
    const val DTAP_NONE: Int = 6
    const val DTAP_RIGHT_BIT: Int = 0x10
    // Triple press (0x0131 kind 6). Both ears share one domain:
    // official `triple_click_press_values` = 6/7/3/5/255.
    const val TAP3_PREV: Int = 6
    const val TAP3_NEXT: Int = 7
    const val TAP3_VOICE: Int = 3
    const val TAP3_TRANSLATE: Int = 5
    const val TAP3_NONE: Int = 0xFF
    // Long press (0x0131 kind 5). Official `long_press_entries_values_*` = 8/9/10/11/255 —
    // the four noise-control combinations, NOT a generic "ANC cycle" id. Sending 6 here (the
    // value an older build used) lands on triple-press territory and does nothing.
    const val LONG_NOISE_TOGGLE: Int = 8              // 开/关降噪
    const val LONG_TRANSPARENCY_TOGGLE: Int = 9       // 开/关通透
    const val LONG_NOISE_TRANSPARENCY: Int = 10       // 降噪 <-> 通透
    const val LONG_NOISE_CLOSE_TRANSPARENCY: Int = 11 // 降噪 / 关闭 / 通透
    const val LONG_NONE: Int = 0xFF

    // UI ids used by GestureControlPage's label table and DeviceCapabilities. They live outside
    // both the wire domain and OPPO's ids that clash with it (OPPO 3 = voice assistant while vivo
    // 3 = next track), so a decoded byte can never be mistaken for a raw value.
    const val UI_FUNC_NONE: Int = 0
    const val UI_FUNC_PLAY_PAUSE: Int = 1
    const val UI_FUNC_VOICE: Int = 3
    const val UI_FUNC_PREV: Int = 5
    const val UI_FUNC_NEXT: Int = 6
    const val UI_FUNC_TRANSLATE: Int = 26
    const val UI_FUNC_LONG_NOISE: Int = 40
    const val UI_FUNC_LONG_TRANSPARENCY: Int = 41
    const val UI_FUNC_LONG_NOISE_TRANSPARENCY: Int = 42
    const val UI_FUNC_LONG_CYCLE: Int = 43

    /** Available double-tap functions; the right ear reuses these ids and sets bit4 on the wire. */
    val UI_DOUBLE_TAP_FUNCTIONS: List<Int> = listOf(
        UI_FUNC_PLAY_PAUSE, UI_FUNC_PREV, UI_FUNC_NEXT, UI_FUNC_VOICE, UI_FUNC_TRANSLATE, UI_FUNC_NONE,
    )

    val UI_TRIPLE_FUNCTIONS: List<Int> = listOf(
        UI_FUNC_PREV, UI_FUNC_NEXT, UI_FUNC_VOICE, UI_FUNC_TRANSLATE, UI_FUNC_NONE,
    )

    val UI_LONG_PRESS_FUNCTIONS: List<Int> = listOf(
        UI_FUNC_LONG_NOISE, UI_FUNC_LONG_TRANSPARENCY, UI_FUNC_LONG_NOISE_TRANSPARENCY,
        UI_FUNC_LONG_CYCLE, UI_FUNC_NONE,
    )

    fun uiToWireDoubleTap(ui: Int, rightEar: Boolean): Int {
        val wire = when (ui) {
            UI_FUNC_PLAY_PAUSE -> DTAP_PLAY_PAUSE
            UI_FUNC_PREV -> DTAP_PREV
            UI_FUNC_NEXT -> DTAP_NEXT
            UI_FUNC_VOICE -> DTAP_VOICE
            UI_FUNC_TRANSLATE -> DTAP_TRANSLATE
            else -> DTAP_NONE
        }
        return if (rightEar) wire or DTAP_RIGHT_BIT else wire
    }

    fun wireToUiDoubleTap(wire: Int): Int = when (wire and 0x0F) {
        DTAP_PLAY_PAUSE -> UI_FUNC_PLAY_PAUSE
        DTAP_PREV -> UI_FUNC_PREV
        DTAP_NEXT -> UI_FUNC_NEXT
        DTAP_VOICE -> UI_FUNC_VOICE
        DTAP_TRANSLATE -> UI_FUNC_TRANSLATE
        else -> UI_FUNC_NONE
    }

    fun uiToWireTriple(ui: Int): Int = when (ui) {
        UI_FUNC_PREV -> TAP3_PREV
        UI_FUNC_NEXT -> TAP3_NEXT
        UI_FUNC_VOICE -> TAP3_VOICE
        UI_FUNC_TRANSLATE -> TAP3_TRANSLATE
        else -> TAP3_NONE
    }

    fun wireToUiTriple(wire: Int): Int = when (wire) {
        TAP3_PREV -> UI_FUNC_PREV
        TAP3_NEXT -> UI_FUNC_NEXT
        TAP3_VOICE -> UI_FUNC_VOICE
        TAP3_TRANSLATE -> UI_FUNC_TRANSLATE
        else -> UI_FUNC_NONE
    }

    fun uiToWireLongPress(ui: Int): Int = when (ui) {
        UI_FUNC_LONG_NOISE -> LONG_NOISE_TOGGLE
        UI_FUNC_LONG_TRANSPARENCY -> LONG_TRANSPARENCY_TOGGLE
        UI_FUNC_LONG_NOISE_TRANSPARENCY -> LONG_NOISE_TRANSPARENCY
        UI_FUNC_LONG_CYCLE -> LONG_NOISE_CLOSE_TRANSPARENCY
        else -> LONG_NONE
    }

    fun wireToUiLongPress(wire: Int): Int = when (wire) {
        LONG_NOISE_TOGGLE -> UI_FUNC_LONG_NOISE
        LONG_TRANSPARENCY_TOGGLE -> UI_FUNC_LONG_TRANSPARENCY
        LONG_NOISE_TRANSPARENCY -> UI_FUNC_LONG_NOISE_TRANSPARENCY
        LONG_NOISE_CLOSE_TRANSPARENCY -> UI_FUNC_LONG_CYCLE
        else -> UI_FUNC_NONE
    }

    // ---- wear detection / hearing protection ----
    // Official `fetchEarbudsSettingsFromCommand`: set_wear_monitor -> 259 (0x0103),
    // set_hearing_protection_switch -> 338 (0x0152). Both take an Integer and `d()` returns a
    // single byte, so the payload is just [0/1]. ACK is [status][value] (receiveEarMonitorACK /
    // receiveHearingProtectionSwitch both read payload[1]).
    const val CMD_SET_WEAR_MONITOR: Int = 0x0103
    const val CMD_ACK_WEAR_MONITOR: Int = 0x8103
    const val CMD_SET_HEARING_PROTECTION: Int = 0x0152
    const val CMD_ACK_HEARING_PROTECTION: Int = 0x8152
    // The SET ACK only tells us the value the buds just stored. Without a QUERY the card has no
    // idea what state the buds booted into, so a bud that already had protection enabled made the
    // switch show "off" until the user toggled it. 0x0252 = QUERY, 0x8252 = proactive report
    // (VivoConstants.cs / official `get_hearing_protection_switch` -> 594).
    const val CMD_QUERY_HEARING_PROTECTION: Int = 0x0252
    const val CMD_REPORT_HEARING_PROTECTION: Int = 0x8252
    // Wear-detection switch report. Shares the command space with the notification-registration
    // reply (both 0x8203), so it is NOT consumed yet: a registration ACK such as [00][00] would
    // otherwise be mistaken for "wear detection off". Kept here as documentation until the
    // registration phase can be told apart from a real switch report.
    const val CMD_REPORT_WEAR_MONITOR: Int = 0x8203
    // Same command word as the notification-registration query (0x0203), which is why the app
    // never queried it: the registration chain already sends an empty 0x0203. The buds answer
    // registration with an EMPTY frame and this query with [..][state], so the two are told
    // apart by payload shape (see parseSwitchReport).
    const val CMD_QUERY_WEAR_MONITOR: Int = 0x0203
    // Real-time wear / in-case state. This is a DIFFERENT frame from the wear-detection switch
    // above (0x0103/0x0203/0x8203): 0x8203 only says whether the feature is enabled and arrives
    // once per connection, while 0x820D is pushed every time a bud is taken out or put back and
    // is the official app's only source of truth for "in ear".
    //   QUERY 0x020D (empty payload) / REPORT 0x820D payload [status][flags]
    //   flags: bit0 left in case, bit1 right in case, bit2 left worn, bit3 right worn.
    //   Each ear owns two bits and never reports "in case" and "worn" together; both zero means
    //   the bud is out of the case but not in the ear (Removed).
    const val CMD_QUERY_WEAR_STATE: Int = 0x020D
    const val CMD_REPORT_WEAR_STATE: Int = 0x820D

    // ---- device information (firmware / model / serial) ----
    // From the official app's connect sequence (btsnoop attribution in VivoConstants.cs):
    //   0x021C -> 0x821C firmware, 0x021B -> 0x821B model, 0x0215 -> 0x8215 serial number.
    // The buds never push these while idle, so they must be queried once per connection
    // (stuffed into the connect-time status query chain).
    const val CMD_QUERY_FIRMWARE: Int = 0x021C
    const val CMD_REPORT_FIRMWARE: Int = 0x821C
    const val CMD_QUERY_MODEL: Int = 0x021B
    const val CMD_REPORT_MODEL: Int = 0x821B
    const val CMD_QUERY_SERIAL: Int = 0x0215
    const val CMD_REPORT_SERIAL: Int = 0x8215
    // 真正被 vivo 耳机 App 用来显示「固件版本 V2.7.6」的命令：
    //   fetchVersion 发 0x0209 与 0x0276（EarbudInfoFetcher），响应 payload 是紧凑二进制字段：
    //   0x0209（长度≥8/9）：[?][leftSoft:2 BE][leftHard:1][rightSoft:2 BE][rightHard:1][model:1][boxSoft:1][boxHard:1?][primary:1?]
    //   0x0276（长度≥9/10）：同上但整体后移 1 字节，model 为 LE16（offset 7..8）。
    //   leftSoft / rightSoft / boxSoft 都是十进制包版本整数（如 20706 -> V2.7.6，见 Vc.a.m）。
    //   之前用的 0x021C 其实是 fetchSupportFeatures（能力位），解析出的 "2.5.9" 是错的。
    const val CMD_QUERY_VERSION_A: Int = 0x0209
    const val CMD_REPORT_VERSION_A: Int = 0x8209
    const val CMD_QUERY_VERSION_B: Int = 0x0276
    const val CMD_REPORT_VERSION_B: Int = 0x8276

    // ---- host time sync ----
    // The buds ask for the phone clock on their own (0x8509); the host answers once with a
    // 7-byte local time frame (0x0509): [year/100][year%100][month][day][hour][minute][second].
    const val CMD_PEER_TIME_REQUEST: Int = 0x8509
    const val CMD_HOST_TIME_RESPONSE: Int = 0x0509

    // ---- multi-device / dual connection ----
    // From capture2/3: host->buds QUERY 1b 02 49 (empty), buds->host REPORT 1b 82 49.
    // REPORT payload: [00][count] then per device:
    //   [MAC 6B][2 unknown][0x0C][state: 1=connected 0=paired][nameLen][name UTF-8]
    const val CMD_QUERY_MULTI_CONNECT: Int = 0x0249
    const val CMD_REPORT_MULTI_CONNECT: Int = 0x8249
    const val CMD_SET_MULTI_CONNECT: Int = 0x014A   // set full remembered device list
    const val CMD_ACK_MULTI_CONNECT: Int = 0x814A
    // IMPORTANT: 0x014C is NOT a global on/off switch. Official-app DEX
    // (DualConnectionManager.handleEarbudResponse, dexdump @0x70c1fa..0x70c714) shows
    // 0x014C controls the CONNECTION STATE OF ONE specific device: the response handler
    // matches a 6-byte MAC against the device list and calls Device.setConnected().
    // Payload = [target MAC 6B][state 1B]. Sending a bare [0/1] (as an earlier build did)
    // makes the earbuds misinterpret it and DROP THE CURRENT connected bud. The real
    // global switch is a vivo-system databus call (settings_feature/set_dual_connection_enable)
    // which does not exist on HyperOS, so we never fabricate a raw GAIA global toggle here.
    const val CMD_SET_DEVICE_CONNECT_STATE: Int = 0x014C // payload [target MAC 6B][state 1B]
    const val CMD_ACK_DEVICE_CONNECT_STATE: Int = 0x814C
    const val CMD_REMOVE_MULTI_CONNECT: Int = 0x014D // payload [target MAC:6]
    const val CMD_ACK_REMOVE_MULTI_CONNECT: Int = 0x814D

    /** Device types parsed from the Bluetooth Class of Device, matching the official app
     *  (`H.y(BluetoothClass)` + `DualConnectionAdapter.y(deviceType, connected)`). */
    const val DEVICE_TYPE_UNKNOWN: Int = -1
    const val DEVICE_TYPE_COMPUTER: Int = 0x100
    const val DEVICE_TYPE_PAD: Int = 0x11C
    const val DEVICE_TYPE_PHONE: Int = 0x200
    const val DEVICE_TYPE_WATCH: Int = 0x704

    @Serializable
    data class MultiDevice(
        val address: String,
        val connected: Boolean,
        val name: String,
        /** True when this entry is the phone currently hosting the earbuds (the official app
         *  marks it as HOST / puts it first). Filled by the controller, not by the frame. */
        val isLocal: Boolean = false,
        /** 24-bit Bluetooth Class of Device carried at payload offsets 6..8 (big-endian). */
        val cod: Int = 0,
    ) {
        val deviceType: Int get() = deviceTypeFromCod(cod)
    }

    /** Same major/minor classification the official app applies to the reported COD. */
    fun deviceTypeFromCod(cod: Int): Int {
        val major = cod and 0x1F00
        val deviceClass = cod and 0x1FFC
        return when {
            major == 0x100 -> if (deviceClass == 0x11C) DEVICE_TYPE_PAD else DEVICE_TYPE_COMPUTER
            major == 0x200 -> DEVICE_TYPE_PHONE
            deviceClass == 0x704 -> DEVICE_TYPE_WATCH
            else -> DEVICE_TYPE_UNKNOWN
        }
    }

    /** Shared device icon classification, used by BOTH the app device list and the
     *  system-settings horizontal strip so both show identical icons. COD reported by the
     *  buds is authoritative; name hints also catch devices that report a phone COD
     *  (e.g. Android tablets) and entries from older caches without a COD. */
    const val ICON_KIND_PHONE: Int = 0
    const val ICON_KIND_COMPUTER: Int = 1
    const val ICON_KIND_PAD: Int = 2
    const val ICON_KIND_DEFAULT: Int = 3

    fun iconKind(device: MultiDevice): Int {
        if (device.isLocal) return ICON_KIND_PHONE
        val n = device.name.lowercase()
        val type = device.deviceType
        return when {
            type == DEVICE_TYPE_COMPUTER -> ICON_KIND_COMPUTER
            type == DEVICE_TYPE_PAD -> ICON_KIND_PAD
            type == DEVICE_TYPE_WATCH -> ICON_KIND_DEFAULT
            n.contains("pad") || n.contains("tab") || device.name.contains("平板") -> ICON_KIND_PAD
            n.contains("desktop") || n.contains("laptop") || n.contains("macbook") ||
                n.contains("notebook") || n.contains("thinkpad") || n.startsWith("win-") ||
                n.contains("windows") || n.contains(" pc") || n.contains("computer") -> ICON_KIND_COMPUTER
            else -> ICON_KIND_PHONE
        }
    }

    /** Parse a 0x8249 multi-device report payload. Returns empty list if malformed. */
    fun parseMultiDevices(payload: ByteArray): List<MultiDevice> {
        if (payload.size < 2 || payload[0].toInt() != 0) return emptyList()
        val count = payload[1].toInt() and 0xFF
        val result = mutableListOf<MultiDevice>()
        var i = 2
        repeat(count) {
            if (i + 10 > payload.size) return@repeat
            val mac = payload.copyOfRange(i, i + 6)
            i += 6
            // Official Device(byte[]) constructor: COD is a big-endian 3-byte int at offset 6,
            // connection state byte at offset 9, then name length + UTF-8 name.
            val cod = ((payload[i].toInt() and 0xFF) shl 16) or
                ((payload[i + 1].toInt() and 0xFF) shl 8) or
                (payload[i + 2].toInt() and 0xFF)
            i += 3
            val state = payload[i].toInt() and 0xFF
            i += 1
            if (i >= payload.size) return@repeat
            val nameLen = payload[i].toInt() and 0xFF
            i += 1
            if (i + nameLen > payload.size) return@repeat
            val name = String(payload, i, nameLen, Charsets.UTF_8)
            i += nameLen
            val macStr = mac.joinToString(":") { "%02x".format(it) }
            result.add(MultiDevice(macStr, state == 1, name, cod = cod))
        }
        return result
    }

    /** Model-specific GAIA version for non-battery/non-handshake commands. */
    fun versionForModel(deviceName: String?): Int = VivoModelRegistry.versionFor(deviceName)

    /**
     * Build a flat GAIA frame:
     * FF [version] 00 [len] [vendor_hi] [vendor_lo] [cmd_hi] [cmd_lo] [payload]
     */
    fun frame(
        cmd: Int,
        payload: ByteArray = EMPTY,
        vendor: Int = VENDOR_VIVO,
        version: Int = VERSION_V4,
    ): ByteArray {
        val len = payload.size.coerceAtMost(255)
        val out = ByteArray(8 + len)
        out[0] = PREAMBLE.toByte()
        out[1] = version.toByte()
        out[2] = 0 // flags
        out[3] = len.toByte()
        out[4] = (vendor shr 8).toByte()
        out[5] = vendor.toByte()
        out[6] = (cmd shr 8).toByte()
        out[7] = cmd.toByte()
        if (len > 0) System.arraycopy(payload, 0, out, 8, len)
        return out
    }

    fun handshake(): ByteArray = frame(CMD_HANDSHAKE, EMPTY, VENDOR_GAIA, VERSION_V4)
    fun queryBattery(): ByteArray = frame(CMD_QUERY_BATTERY, EMPTY, VENDOR_VIVO, VERSION_V4)
    fun queryNoise(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_NOISE, EMPTY, VENDOR_VIVO, modelVersion)
    fun setNoise(mode: Int, modelVersion: Int): ByteArray =
        frame(CMD_SET_NOISE, byteArrayOf(mode.toByte()) + noiseSetSuffix(modelVersion), VENDOR_VIVO, modelVersion)

    /** Model-aware variant: picks the byte-exact suffix and GAIA version from the device name. */
    fun setNoise(mode: Int, deviceName: String?): ByteArray =
        frame(
            CMD_SET_NOISE,
            byteArrayOf(mode.toByte()) + noiseSetSuffixForDevice(deviceName),
            VENDOR_VIVO,
            versionForModel(deviceName),
        )
    fun setLowLatency(enabled: Boolean, modelVersion: Int): ByteArray =
        frame(CMD_SET_LOW_LATENCY, byteArrayOf(if (enabled) 1 else 0), VENDOR_VIVO, modelVersion)

    fun queryLowLatency(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_LOW_LATENCY, EMPTY, VENDOR_VIVO, modelVersion)

    /**
     * Parse a 0x8151 ACK or 0x8251 report as `[status][value]`.
     *
     * Mirrors the official `receiveLowGamingACK`: anything shorter than two bytes is rejected
     * outright, and the switch state always comes from index 1. `status` is kept so the caller
     * can tell "buds accepted the change" (0) from "buds refused it" (non-zero) instead of
     * silently trusting the value byte.
     */
    fun parseLowLatency(payload: ByteArray): LowLatencyState? {
        if (payload.size < 2) return null
        val status = payload[0].toInt() and 0xFF
        val enabled = when (payload[1].toInt() and 0xFF) {
            0 -> false
            1 -> true
            else -> return null
        }
        return LowLatencyState(status, enabled)
    }

    /** `[status][value]` pair from a low-latency ACK / report. */
    data class LowLatencyState(val status: Int, val enabled: Boolean)
    fun setFind(enabled: Boolean, modelVersion: Int): ByteArray =
        frame(CMD_SET_FIND, byteArrayOf(if (enabled) 1 else 0), VENDOR_VIVO, modelVersion)

    fun queryAudioEffect(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_AUDIO_EFFECT, EMPTY, VENDOR_VIVO, modelVersion)

    fun setAudioEffect(presetId: Int, modelVersion: Int): ByteArray =
        frame(CMD_SET_AUDIO_EFFECT, byteArrayOf(presetId.toByte()), VENDOR_VIVO, modelVersion)

    /** Parse the eq_type byte from a 0x8218 report / 0x8118 ack payload. */
    fun parseAudioEffect(payload: ByteArray): Int? {
        val idx = if (payload.getOrNull(0) == 0.toByte() && payload.size >= 2) 1 else 0
        return payload.getOrNull(idx)?.toInt()?.takeIf { isAudioEffectPreset(it) }
    }

    fun querySpatialAudio(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_SPATIAL_AUDIO, EMPTY, VENDOR_VIVO, modelVersion)

    /** SET spatial audio: 3-byte payload [mode][0][0], mode in 0..2 (official app byte-exact). */
    fun setSpatialAudio(mode: Int, modelVersion: Int): ByteArray =
        frame(
            CMD_SET_SPATIAL_AUDIO,
            byteArrayOf(mode.coerceIn(SPATIAL_OFF, SPATIAL_HEAD_TRACKING).toByte(), 0, 0),
            VENDOR_VIVO,
            modelVersion,
        )

    /**
     * Parse the spatial mode from a 0x8239 report / 0x8139 ack payload. The app-side helper
     * emits [status][mode] (mirroring the ANC/EQ reports); tolerate either index like the
     * other vivo parsers do.
     */
    fun parseSpatialAudio(payload: ByteArray): Int? {
        val idx = if (payload.getOrNull(0) == 0.toByte() && payload.size >= 2) 1 else 0
        return payload.getOrNull(idx)?.toInt()?.takeIf { it in SPATIAL_OFF..SPATIAL_HEAD_TRACKING }
    }

    /** Set single/double-ear long-press functions: payload [0x06][left][right], command 0x0131. */
    /**
     * Set the long-press functions: 0x0131 payload [0x05][left][right].
     * Kind byte 0x05 is what the buds' ACK handler maps to setLeftLongPressFunc.
     */
    fun setLongPress(leftFunc: Int, rightFunc: Int, modelVersion: Int): ByteArray =
        frame(
            CMD_SET_LONG_PRESS,
            byteArrayOf(TOUCH_KIND_LONG_PRESS.toByte(), leftFunc.toByte(), rightFunc.toByte()),
            VENDOR_VIVO,
            modelVersion,
        )

    /** Set the triple-press functions: 0x0131 payload [0x06][left][right]. */
    fun setTriplePress(leftFunc: Int, rightFunc: Int, modelVersion: Int): ByteArray =
        frame(
            CMD_SET_LONG_PRESS,
            byteArrayOf(TOUCH_KIND_TRIPLE_PRESS.toByte(), leftFunc.toByte(), rightFunc.toByte()),
            VENDOR_VIVO,
            modelVersion,
        )

    /**
     * Call-time touch switches: 0x0150 payload [0x03][mode].
     *
     * These are two independent switches ("按一下接听/挂断" and "长按拒接"), NOT per-ear values —
     * an earlier build sent [leftFunc][rightFunc] here, so the buds read the left dropdown value
     * as the fixed 0x03 prefix and the right one as the bitmap. Both switches therefore did
     * nothing (or enabled the wrong combination).
     */
    fun setTouchCall(doubleTapAnswer: Boolean, longPressReject: Boolean, modelVersion: Int): ByteArray =
        frame(
            CMD_SET_TOUCH_CALL,
            byteArrayOf(CALL_OP_PREFIX.toByte(), callModeOf(doubleTapAnswer, longPressReject).toByte()),
            VENDOR_VIVO,
            modelVersion,
        )

    /** Pack the two call-touch switches into the 0x0150 mode bitmap. */
    fun callModeOf(doubleTapAnswer: Boolean, longPressReject: Boolean): Int =
        (if (doubleTapAnswer) CALL_OP_ANSWER_HANGUP else 0) or
            (if (longPressReject) CALL_OP_LONG_PRESS_REJECT else 0)

    fun callAnswerEnabled(mode: Int): Boolean = mode and CALL_OP_ANSWER_HANGUP != 0

    fun callRejectEnabled(mode: Int): Boolean = mode and CALL_OP_LONG_PRESS_REJECT != 0

    /**
     * Set media double-tap for one ear: payload is ONE byte [func], command 0x0102.
     * `function` must already be a wire value from [uiToWireDoubleTap] — the right ear needs
     * bit4 set (official arrays encode the right ear as left value + 0x10), otherwise the buds
     * treat the write as a left-ear change and the right dropdown never sticks.
     */
    fun setDoubleTap(function: Int, modelVersion: Int): ByteArray =
        frame(
            CMD_SET_DOUBLE_TAP,
            byteArrayOf(function.toByte()),
            VENDOR_VIVO,
            modelVersion,
        )

    /**
     * Swipe-to-adjust-volume: 0x0106 payload is ONE byte, a two-bit field
     * (bit0 = left ear, bit1 = right ear). Official `getSlideValue` maps volumeAdjustConfig
     * 0 = both off / 1 = left only / 2 = right only / 3 = both. An older build summed two 1/0
     * flags, so "both ears" produced 2 and the buds turned the LEFT ear off.
     */
    fun setSwipeVolume(left: Boolean, right: Boolean, modelVersion: Int): ByteArray =
        frame(
            CMD_SET_SWIPE_VOLUME,
            byteArrayOf(((if (left) 1 else 0) or (if (right) 2 else 0)).toByte()),
            VENDOR_VIVO,
            modelVersion,
        )

    /** Wear detection on/off: 0x0103 payload [0/1]. */
    fun setWearMonitor(enabled: Boolean, modelVersion: Int): ByteArray =
        frame(
            CMD_SET_WEAR_MONITOR,
            byteArrayOf(if (enabled) 1 else 0),
            VENDOR_VIVO,
            modelVersion,
        )

    /** Ask for the stored wear-detection switch: 0x0203 -> 0x8203 [..][state]. */
    fun queryWearMonitor(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_WEAR_MONITOR, EMPTY, VENDOR_VIVO, modelVersion)

    /** Hearing protection on/off: 0x0152 payload [0/1]. */
    fun setHearingProtection(enabled: Boolean, modelVersion: Int): ByteArray =
        frame(
            CMD_SET_HEARING_PROTECTION,
            byteArrayOf(if (enabled) 1 else 0),
            VENDOR_VIVO,
            modelVersion,
        )

    /** Read back the hearing-protection switch the buds booted with (0x0252, empty payload). */
    fun queryHearingProtection(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_HEARING_PROTECTION, EMPTY, VENDOR_VIVO, modelVersion)

    fun queryFirmware(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_FIRMWARE, EMPTY, VENDOR_VIVO, modelVersion)

    fun queryModel(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_MODEL, EMPTY, VENDOR_VIVO, modelVersion)

    fun querySerial(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_SERIAL, EMPTY, VENDOR_VIVO, modelVersion)

    fun queryVersionA(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_VERSION_A, EMPTY, VENDOR_VIVO, modelVersion)

    fun queryVersionB(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_VERSION_B, EMPTY, VENDOR_VIVO, modelVersion)

    /**
     * Answer the buds' clock request. Payload is exactly 7 bytes of LOCAL time:
     * [year/100][year%100][month][day][hour][minute][second]. The official app replies once,
     * fire-and-forget, so no ACK is expected.
     */
    fun hostTimeResponse(modelVersion: Int, now: java.util.Calendar = java.util.Calendar.getInstance()): ByteArray {
        val payload = byteArrayOf(
            (now.get(java.util.Calendar.YEAR) / 100).toByte(),
            (now.get(java.util.Calendar.YEAR) % 100).toByte(),
            (now.get(java.util.Calendar.MONTH) + 1).toByte(),
            now.get(java.util.Calendar.DAY_OF_MONTH).toByte(),
            now.get(java.util.Calendar.HOUR_OF_DAY).toByte(),
            now.get(java.util.Calendar.MINUTE).toByte(),
            now.get(java.util.Calendar.SECOND).toByte(),
        )
        return frame(CMD_HOST_TIME_RESPONSE, payload, VENDOR_VIVO, modelVersion)
    }

    data class VersionInfo(
        val leftSoft: Int,
        val rightSoft: Int,
        val boxSoft: Int,
        val leftHard: Int,
        val rightHard: Int,
        val boxHard: Int,
        val model: Int,
        val primary: Int,
    ) {
        /** 官方 App 的固件版本字符串格式：版本整数 20706 -> V2.7.6。 */
        fun softVersionString(): String? = formatVersionInt(leftSoft) ?: formatVersionInt(rightSoft)

        fun formatVersionInt(value: Int): String? {
            if (value < 0 || value > 0xFFFF) return null
            val major = value / 10000
            val minor = (value % 10000) / 100
            val patch = value % 100
            return "$major.$minor.$patch"
        }
    }

    /**
     * Parse the official app's fetchVersion responses (0x8209 / 0x8276).
     * Mirrors EarbudInfoFetcher's parseAndSaveRemoteVersion byte layout:
     *  - 0x0209: leftSoft@1..2 BE, leftHard@3, rightSoft@4..5 BE, rightHard@6, model@7,
     *            boxSoft@8, boxHard@9, primary@10
     *  - 0x0276: one extra leading byte; leftSoft@2..3, leftHard@4, rightSoft@5..6,
     *            rightHard@7, model@7..8 LE16 (overlapping), boxSoft@9, boxHard@10, primary@11
     */
    fun parseVersionInfo(cmd: Int, payload: ByteArray): VersionInfo? {
        val isB = cmd == CMD_QUERY_VERSION_B || cmd == CMD_REPORT_VERSION_B
        val minLen = if (isB) 9 else 8
        if (payload.size < minLen) return null
        fun be16(index: Int): Int = ((payload[index].toInt() and 0xFF) shl 8) or (payload[index + 1].toInt() and 0xFF)
        fun u8(index: Int): Int = if (index < payload.size) payload[index].toInt() and 0xFF else 0
        val leftSoft = be16(1)
        val leftHard = u8(3)
        val rightSoft = be16(4)
        val rightHard = u8(6)
        val model = if (isB) {
            u8(7) or (u8(8) shl 8)
        } else {
            u8(7)
        }
        val boxSoft = u8(if (isB) 9 else 8)
        val boxHard = u8(if (isB) 10 else 9)
        val primary = u8(if (isB) 11 else 10)
        return VersionInfo(leftSoft, rightSoft, boxSoft, leftHard, rightHard, boxHard, model, primary)
    }

    /**
     * Decode a 0x821C firmware answer. Two shapes exist in the wild:
     *  - compact binary `00 01 02 03 04 05 09 0C`, where the semantic version sits at fixed
     *    offsets [2].[5].[6] -> "2.5.9" (matches what the official app displays);
     *  - a printable ASCII string (older firmwares), optionally behind a 2-byte header.
     * Falls back to null when neither shape yields something usable, so the caller can keep
     * showing "unknown" instead of printing garbage.
     */
    fun parseFirmware(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        if (payload[0].toInt() == 0 && payload.size >= 7 && !isMostlyPrintable(payload)) {
            val major = payload[2].toInt() and 0xFF
            val minor = payload[5].toInt() and 0xFF
            val patch = payload[6].toInt() and 0xFF
            // Plausibility gate: all three segments must look like a version, otherwise fall
            // through to the string path rather than inventing "255.255.255".
            if (major <= 99 && minor <= 99 && patch <= 99) {
                return "$major.$minor.$patch"
            }
        }
        return decodeReportText(payload)?.let(::normalizeFirmware)
    }

    /** Decode a 0x821B model / 0x8215 serial answer: plain UTF-8, optional 2-byte header. */
    fun parseModel(payload: ByteArray): String? = decodeReportText(payload)

    fun parseSerial(payload: ByteArray): String? = decodeReportText(payload)

    /** The official app only shows the part before '_' (e.g. "2.5.9_2.5.9" -> "2.5.9"). */
    private fun normalizeFirmware(raw: String): String {
        val underscore = raw.indexOf('_')
        val trimmed = if (underscore >= 0) raw.substring(0, underscore) else raw
        return trimmed.trim()
    }

    private fun decodeReportText(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val body = if (payload[0].toInt() == 0 && payload.size >= 3) {
            payload.copyOfRange(2, payload.size)
        } else {
            payload
        }
        val text = String(body, Charsets.UTF_8).trim('\u0000', ' ')
        if (text.isEmpty()) return null
        // Reject binary answers: a serial/model is always printable ASCII.
        return text.takeIf { value -> value.all { it == '.' || it in ' '..'~' } }
    }

    private fun isMostlyPrintable(payload: ByteArray): Boolean {
        if (payload.isEmpty()) return false
        var printable = 0
        for (byte in payload) {
            val value = byte.toInt() and 0xFF
            if (value == 0 || value in 0x20..0x7E) printable++
        }
        return printable * 10 >= payload.size * 8
    }

    /**
     * Decode a simple switch ACK/report whose value sits at payload[1]
     * (0x8103 wear monitor, 0x8152 hearing protection). Null when the frame is too short.
     */
    fun parseSwitchReport(payload: ByteArray): Boolean? {
        if (payload.size < 2) return null
        return when (payload[1].toInt() and 0xFF) {
            1 -> true
            0 -> false
            else -> null
        }
    }

    /**
     * A 0x8102 double-tap answer. Either ear may be unknown: Air3 Pro answers a SET with only
     * TWO bytes [status][value] (measured: SET 0x13 -> ACK 00 13), while the official handler
     * expects the three-byte [status][left][right] form. A null ear means "not in this answer",
     * so the UI keeps whatever it had instead of showing the other ear as "none".
     */
    data class DoubleTapReport(val left: Int?, val right: Int?)

    /**
     * Decode a 0x8102 double-tap ACK. Three bytes = [status][left][right]; two bytes =
     * [status][value] where bit4 marks the right ear (the same encoding SET uses).
     */
    fun parseDoubleTapReport(payload: ByteArray): DoubleTapReport? = when {
        payload.size >= 3 -> DoubleTapReport(
            payload[1].toInt() and 0xFF,
            payload[2].toInt() and 0xFF,
        )
        payload.size == 2 -> {
            val value = payload[1].toInt() and 0xFF
            if (value and DTAP_RIGHT_BIT != 0) DoubleTapReport(null, value)
            else DoubleTapReport(value, null)
        }
        else -> null
    }

    /** Decode a 0x8131 touch ACK: [status][kind][left][right]. */
    fun parseTouchReport(payload: ByteArray): Triple<Int, Int, Int>? {
        if (payload.size < 4) return null
        return Triple(
            payload[1].toInt() and 0xFF,
            payload[2].toInt() and 0xFF,
            payload[3].toInt() and 0xFF,
        )
    }

    /**
     * Decode a 0x8150 call-touch ACK: [status][0x03][mode].
     * Returns (按一下接听/挂断, 长按拒接). The official handler requires payload[1] to be the
     * fixed prefix and reads payload[2] as the bitmap, so an ACK with any other prefix byte is
     * rejected rather than misread as a mode.
     */
    fun parseTouchCallReport(payload: ByteArray): Pair<Boolean, Boolean>? {
        if (payload.size < 2) return null
        val mode = when {
            payload.size >= 3 && (payload[1].toInt() and 0xFF) == CALL_OP_PREFIX ->
                payload[2].toInt() and 0xFF
            // Tolerate a bare [status][mode] answer; a 3-byte frame with a different prefix byte
            // is some other feature's ACK and must not be read as call touch.
            payload.size == 2 -> payload[1].toInt() and 0xFF
            else -> return null
        }
        return (mode and CALL_OP_ANSWER_HANGUP != 0) to (mode and CALL_OP_LONG_PRESS_REJECT != 0)
    }

    fun queryWearState(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_WEAR_STATE, EMPTY, VENDOR_VIVO, modelVersion)

    /**
     * Decode a 0x820D report: `[status][flags]`, or a bare `[flags]` on short frames
     * (the reference implementation accepts both). Null when the frame carries no bits at all.
     *
     * `case` is only set when BOTH buds report "in case" — a single bud in the case says nothing
     * about the charging box, and guessing here would corrupt the case battery card.
     */
    fun parseWearState(payload: ByteArray): WearStatus? {
        if (payload.isEmpty()) return null
        val flags = if (payload.size >= 2) payload[1].toInt() and 0xFF else payload[0].toInt() and 0xFF
        val leftInCase = flags and 0x01 != 0
        val rightInCase = flags and 0x02 != 0
        val leftWorn = flags and 0x04 != 0
        val rightWorn = flags and 0x08 != 0
        val left = when {
            leftWorn -> WearState.WEARING
            leftInCase -> WearState.IN_CASE
            else -> WearState.REMOVED
        }
        val right = when {
            rightWorn -> WearState.WEARING
            rightInCase -> WearState.IN_CASE
            else -> WearState.REMOVED
        }
        return WearStatus(
            left = left,
            right = right,
            case = if (leftInCase && rightInCase) WearState.IN_CASE else null,
        )
    }

    fun queryMultiConnect(modelVersion: Int): ByteArray =
        frame(CMD_QUERY_MULTI_CONNECT, EMPTY, VENDOR_VIVO, modelVersion)

    /** Parse a MAC string into 6 bytes, or null if malformed. */
    private fun macBytes(mac: String): ByteArray? {
        val bytes = mac.split(":").mapNotNull { it.trim().toIntOrNull(16)?.toByte() }.take(6).toByteArray()
        return bytes.takeIf { it.size == 6 }
    }

    /**
     * Connect or disconnect ONE remembered device (0x014C, payload [MAC6][state]).
     * Never use this as a global switch: a bad payload drops the active earbud.
     */
    fun setDeviceConnectState(mac: String, connected: Boolean, modelVersion: Int): ByteArray? {
        val addr = macBytes(mac) ?: return null
        return frame(
            CMD_SET_DEVICE_CONNECT_STATE,
            addr + byteArrayOf(if (connected) 1 else 0),
            VENDOR_VIVO,
            modelVersion,
        )
    }

    /**
     * Set the full remembered multi-device list (0x014A). Payload is a count followed by
     * each [MAC6][state]; used to enable multi-device without touching the active bud.
     */
    fun setMultiDevices(devices: List<MultiDevice>, modelVersion: Int): ByteArray {
        val payload = ByteArray(1 + devices.size * 7)
        payload[0] = devices.size.coerceAtMost(255).toByte()
        devices.take(255).forEachIndexed { index, device ->
            val base = 1 + index * 7
            macBytes(device.address)?.let { System.arraycopy(it, 0, payload, base, 6) }
            payload[base + 6] = if (device.connected) 1 else 0
        }
        return frame(CMD_SET_MULTI_CONNECT, payload, VENDOR_VIVO, modelVersion)
    }

    fun removeMultiConnect(mac: String, modelVersion: Int): ByteArray? {
        val bytes = macBytes(mac) ?: return null
        return frame(CMD_REMOVE_MULTI_CONNECT, bytes, VENDOR_VIVO, modelVersion)
    }

    data class ParsedFrame(
        val vendor: Int,
        val cmd: Int,
        val version: Int,
        val payload: ByteArray,
        val raw: ByteArray,
    )

    /**
     * Parse one flat GAIA frame (starting exactly at FF). Returns null if it is not a
     * valid frame. Handles the notification envelope (FF 13 01 / FF 11 01) by locating
     * the inner FF frame.
     */
    fun parse(frame: ByteArray): ParsedFrame? {
        if (frame.size < 8 || (frame[0].toInt() and 0xFF) != PREAMBLE) return null
        var offset = 0
        // Notification envelope: FF <len> 01 [inner FF frame] [chk]. Skip to the inner frame.
        if (frame.size > 4 && (frame[2].toInt() and 0xFF) == 0x01) {
            var inner = -1
            for (i in 1 until frame.size) {
                if ((frame[i].toInt() and 0xFF) == PREAMBLE) { inner = i; break }
            }
            if (inner < 0) return null
            offset = inner
        }
        if (offset + 8 > frame.size) return null
        val version = frame[offset + 1].toInt() and 0xFF
        val len = frame[offset + 3].toInt() and 0xFF
        if (offset + 8 + len > frame.size) return null
        val vendor = ((frame[offset + 4].toInt() and 0xFF) shl 8) or (frame[offset + 5].toInt() and 0xFF)
        val cmd = ((frame[offset + 6].toInt() and 0xFF) shl 8) or (frame[offset + 7].toInt() and 0xFF)
        val payload = frame.copyOfRange(offset + 8, offset + 8 + len)
        return ParsedFrame(vendor, cmd, version, payload, frame.copyOfRange(offset, offset + 8 + len))
    }

    data class BatteryInfo(val level: Int, val charging: Boolean, val connected: Boolean)

    data class BatteryResult(
        val left: BatteryInfo?,
        val right: BatteryInfo?,
        val case: BatteryInfo?,
    )

    /**
     * Parse a 0x8207 battery report payload: [00][left%][right%][case%][charging bits].
     * charging bits: bit0=left, bit1=right, bit2=case. Value 0xFF = component absent.
     */
    fun parseBattery(payload: ByteArray): BatteryResult? {
        if (payload.size < 5 || payload[0].toInt() != 0) return null
        val charging = payload[4].toInt() and 0xFF
        fun component(index: Int, bit: Int): BatteryInfo? {
            val raw = payload[index].toInt() and 0xFF
            if (raw > 100) return null
            return BatteryInfo(raw, (charging and (1 shl bit)) != 0, true)
        }
        return BatteryResult(component(1, 0), component(2, 1), component(3, 2))
    }

    private val EMPTY = ByteArray(0)
}
