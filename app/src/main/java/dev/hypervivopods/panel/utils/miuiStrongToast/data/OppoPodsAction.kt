package dev.hypervivopods.panel.utils.miuiStrongToast.data

object HyperVivoPodsAction {
    const val ACTION_PODS_SPATIAL_AUDIO_CAPABILITY_CHANGED = "chen.action.hypervivopods.pods_spatial_audio_capability_changed"
    const val EXTRA_SUPPORTS_SPATIAL_AUDIO = "supports_spatial_audio"
    const val ACTION_PODS_UI_INIT = "chen.action.hypervivopods.ui_init"
    const val ACTION_PODS_UI_CLOSED = "chen.action.hypervivopods.ui_closed"
    const val ACTION_MODULE_BLUETOOTH_SERVICE_ALIVE = "chen.action.hypervivopods.module_bluetooth_service_alive"
    const val EXTRA_LE_AUDIO_ADDRESSES = "le_audio_addresses"
    const val ACTION_PODS_CONNECTED = "chen.action.hypervivopods.pods_connected"
    const val ACTION_PODS_CONNECTION_POPUP = "chen.action.hypervivopods.pods_connection_popup"
    const val ACTION_PODS_CONNECTION_POPUP_DISMISS = "chen.action.hypervivopods.pods_connection_popup_dismiss"
    const val EXTRA_CONNECTION_POPUP_EVENT_TIME = "connection_popup_event_time"
    const val ACTION_PODS_ARTWORK_COLOR = "chen.action.hypervivopods.pods_artwork_color"
    const val ACTION_PODS_DISCONNECTED = "chen.action.hypervivopods.pods_disconnected"
    const val ACTION_CONNECT_POD_REQUEST = "chen.action.hypervivopods.connect_pod_request"
    const val ACTION_DISCONNECT_POD_REQUEST = "chen.action.hypervivopods.disconnect_pod_request"
    const val ACTION_PODS_CONNECTION_STATE_CHANGED = "chen.action.hypervivopods.pods_connection_state_changed"
    const val ACTION_PODS_BATTERY_CHANGED = "chen.action.hypervivopods.pods_battery_changed"
    const val EXTRA_BATTERY_ISLAND_ON_CONNECTION = "battery_island_on_connection"
    const val EXTRA_PARTIAL_BATTERY_REPORT = "partial_battery_report"
    const val EXTRA_CASE_BATTERY_UNAVAILABLE = "case_battery_unavailable"
    const val ACTION_PODS_WEAR_STATUS_CHANGED = "chen.action.hypervivopods.pods_wear_status_changed"
    const val ACTION_ANC_SELECT = "chen.action.hypervivopods.anc_select"
    const val ACTION_PODS_ANC_CHANGED = "chen.action.hypervivopods.pods_anc_select"
    const val ACTION_GET_PODS_MAC = "chen.action.hypervivopods.get_pods_mac"
    const val ACTION_PODS_MAC_RECEIVED = "chen.action.hypervivopods.get_pods_mac"
    const val ACTION_REFRESH_STATUS = "chen.action.hypervivopods.refresh_status"
    const val ACTION_GAME_MODE_SET = "chen.action.hypervivopods.game_mode_set"
    const val ACTION_PODS_GAME_MODE_CHANGED = "chen.action.hypervivopods.pods_game_mode_changed"
    const val ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET = "chen.action.hypervivopods.transparency_vocal_enhancement_set"
    const val ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED = "chen.action.hypervivopods.pods_transparency_vocal_enhancement_changed"
    const val ACTION_SPATIAL_AUDIO_SET = "chen.action.hypervivopods.spatial_audio_set"
    const val ACTION_PODS_SPATIAL_AUDIO_CHANGED = "chen.action.hypervivopods.pods_spatial_audio_changed"
    const val ACTION_EQ_PRESET_SET = "chen.action.hypervivopods.eq_preset_set"
    // App 外部入口：系统耳机设置页的「手势操作」被 Hook 重定向到 HyperVivoPods 手势页。
    const val ACTION_OPEN_GESTURE = "dev.hypervivopods.panel.action.OPEN_GESTURE"
    const val EXTRA_ADDRESS = "address"
    const val ACTION_GESTURE_COMMAND = "chen.action.hypervivopods.gesture_command"
    const val ACTION_PODS_GESTURE_REPORT = "chen.action.hypervivopods.gesture_report"
    const val ACTION_PODS_EQ_PRESET_CHANGED = "chen.action.hypervivopods.pods_eq_preset_changed"
    const val ACTION_EQ_PRESET_SAVE = "chen.action.hypervivopods.eq_preset_save"
    const val ACTION_EQ_PRESET_DELETE = "chen.action.hypervivopods.eq_preset_delete"
    const val ACTION_PODS_SMART_ANC_LEVEL_CHANGED = "chen.action.hypervivopods.pods_smart_anc_level_changed"
    const val ACTION_FIND_EARBUDS_SET = "chen.action.hypervivopods.find_earbuds_set"
    const val EXTRA_FIND_EARBUDS_RESULT_RECEIVER = "find_earbuds_result_receiver"
    const val ACTION_PODS_FIND_EARBUDS_STATE = "chen.action.hypervivopods.pods_find_earbuds_state"
    const val ACTION_DUAL_DEVICE_CONNECTION_SET = "chen.action.hypervivopods.dual_device_connection_set"
    const val ACTION_PODS_DUAL_DEVICE_CONNECTION_CHANGED = "chen.action.hypervivopods.pods_dual_device_connection_changed"
    // vivo multi-device connection: paired device list reported by the buds (0x8249).
    const val ACTION_PODS_MULTI_DEVICES_CHANGED = "chen.action.hypervivopods.pods_multi_devices_changed"
    const val EXTRA_MULTI_DEVICES_JSON = "multi_devices_json"
    const val ACTION_MULTI_DEVICE_REMOVE = "chen.action.hypervivopods.multi_device_remove"
    const val EXTRA_MULTI_DEVICE_ADDRESS = "multi_device_address"
    const val ACTION_MULTI_DEVICE_CONNECT = "chen.action.hypervivopods.multi_device_connect"
    const val EXTRA_MULTI_DEVICE_CONNECTED = "multi_device_connected"
    // Ask the buds to re-report the 0x0249 multi-device list (App → com.android.bluetooth).
    // Without this the list shown in the UI is whatever was cached at connect time.
    const val ACTION_MULTI_DEVICES_REFRESH = "chen.action.hypervivopods.multi_devices_refresh"
    const val ACTION_HI_RES_SET = "chen.action.hypervivopods.hi_res_set"
    const val ACTION_PODS_HI_RES_CHANGED = "chen.action.hypervivopods.pods_hi_res_changed"
    // vivo wear detection (0x0103) / hearing protection (0x0152): App -> controller set,
    // controller -> App state report.
    const val ACTION_WEAR_MONITOR_SET = "chen.action.hypervivopods.wear_monitor_set"
    const val ACTION_PODS_WEAR_MONITOR_CHANGED = "chen.action.hypervivopods.pods_wear_monitor_changed"
    const val ACTION_HEARING_PROTECTION_SET = "chen.action.hypervivopods.hearing_protection_set"
    const val ACTION_PODS_HEARING_PROTECTION_CHANGED = "chen.action.hypervivopods.pods_hearing_protection_changed"
    // vivo touch ACK (0x8102 double tap / 0x8131 long+triple / 0x8106 swipe), so the gesture
    // page can show what the buds really stored instead of a local guess.
    const val ACTION_PODS_VIVO_TOUCH_CHANGED = "chen.action.hypervivopods.pods_vivo_touch_changed"
    const val EXTRA_VIVO_TOUCH_KIND = "vivo_touch_kind"
    const val EXTRA_VIVO_TOUCH_LEFT = "vivo_touch_left"
    const val EXTRA_VIVO_TOUCH_RIGHT = "vivo_touch_right"
    // vivo call touch (0x0150) is a pair of GLOBAL switches ("按一下接听/挂断" / "长按拒接"),
    // not a per-ear gesture, so it gets its own set/report actions instead of riding on
    // ACTION_GESTURE_COMMAND. There is no query command for it on the wire, hence the App keeps
    // the last known pair and the controller replays it on UI init.
    const val ACTION_VIVO_CALL_TOUCH_SET = "chen.action.hypervivopods.vivo_call_touch_set"
    const val ACTION_PODS_VIVO_CALL_TOUCH_CHANGED = "chen.action.hypervivopods.pods_vivo_call_touch_changed"
    const val EXTRA_VIVO_CALL_ANSWER = "vivo_call_answer"
    const val EXTRA_VIVO_CALL_REJECT = "vivo_call_reject"
    /** False when no 0x8150 ACK has been seen yet, so the UI shows "unknown" instead of "off". */
    const val EXTRA_VIVO_CALL_KNOWN = "vivo_call_known"
    // vivo device info (0x021C firmware / 0x021B model / 0x0215 serial).
    // The buds only answer these when asked, and the controller answers the App with whatever
    // it has collected so far; REFRESH asks the controller to re-run the query chain.
    const val ACTION_PODS_DEVICE_INFO_CHANGED = "chen.action.hypervivopods.pods_device_info_changed"
    const val ACTION_DEVICE_INFO_REFRESH = "chen.action.hypervivopods.device_info_refresh"
    const val EXTRA_DEVICE_FIRMWARE = "device_firmware"
    const val EXTRA_DEVICE_MODEL = "device_model"
    const val EXTRA_DEVICE_SERIAL = "device_serial"
    const val ACTION_CYCLE_ANC = "chen.action.hypervivopods.cycle_anc"
    const val ACTION_AUTO_GAME_MODE_CHANGED = "chen.action.hypervivopods.auto_game_mode_changed"
    const val ACTION_RFCOMM_LOG_CONNECT = "chen.action.hypervivopods.rfcomm_log_connect"
    const val ACTION_RFCOMM_LOG_DISCONNECT = "chen.action.hypervivopods.rfcomm_log_disconnect"
    const val ACTION_RFCOMM_LOG_CLEAR = "chen.action.hypervivopods.rfcomm_log_clear"
    const val ACTION_RFCOMM_LOG = "chen.action.hypervivopods.rfcomm_log"
    const val ACTION_RFCOMM_DEBUG_SEND = "chen.action.hypervivopods.rfcomm_debug_send"
    // 调试：在 com.android.bluetooth 进程内开启一次 BLE 广播抓包（抓耳机开盖广播），
    // extra "duration_ms" 指定扫描时长，缺省 60 秒。见 BleAdvSniffer。
    const val ACTION_BLE_ADV_SNIFF = "chen.action.hypervivopods.ble_adv_sniff"
    // Adaptive模式开关状态变更广播，用于跨进程同步偏好设置（App → com.android.bluetooth / com.xiaomi.bluetooth）
    const val ACTION_ADAPTIVE_MODE_CHANGED = "chen.action.hypervivopods.adaptive_mode_changed"
    const val ACTION_CONFIG_CHANGED = "chen.action.hypervivopods.config_changed"
    // 调试：从 App 内触发显示一次超级岛（焦点通知 + 电量岛），以及弹窗调试标记。
    const val ACTION_DEBUG_SHOW_ISLAND = "chen.action.hypervivopods.debug_show_island"
    // 调试：只显示焦点通知（通知栏卡片与耳机菜单），不重开电量岛。
    const val ACTION_DEBUG_SHOW_FOCUS_NOTIFICATION = "chen.action.hypervivopods.debug_show_focus_notification"
    const val EXTRA_CONNECTION_POPUP_DEBUG = "connection_popup_debug"
    const val EXTRA_CALIBRATION_PROFILE = "calibration_profile_json"
    const val ACTION_CALIBRATION_COMMAND = "chen.action.hypervivopods.calibration_command"
    const val ACTION_PODS_CALIBRATION_STATE = "chen.action.hypervivopods.pods_calibration_state"
    const val EXTRA_CALIBRATION_JSON = "calibration_json"
    const val EXTRA_CALIBRATION_COMMAND = "calibration_command"
    const val EXTRA_CALIBRATION_HEARD = "calibration_heard"
    const val EXTRA_CALIBRATION_LEVEL = "calibration_level"
    const val EXTRA_CALIBRATION_RELEASED = "calibration_released"
    const val EXTRA_CALIBRATION_ENABLED = "calibration_enabled"
    const val EXTRA_CALIBRATION_NAME = "calibration_name"
    const val EXTRA_CALIBRATION_PREVIEW = "calibration_preview"
    const val EXTRA_EQ_ENTRIES_JSON = "eq_entries_json"
}
