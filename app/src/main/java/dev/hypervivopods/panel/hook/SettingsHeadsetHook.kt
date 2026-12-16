package dev.hypervivopods.panel.hook

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import dev.hypervivopods.panel.BuildConfig
import dev.hypervivopods.panel.bluetooth.isVivoEarphoneName
import dev.hypervivopods.panel.pods.VivoModelRegistry
import dev.hypervivopods.panel.pods.VivoProtocol
import dev.hypervivopods.panel.utils.miuiStrongToast.data.BatteryParams
import dev.hypervivopods.panel.utils.miuiStrongToast.data.HyperVivoPodsAction
import dev.hypervivopods.panel.utils.miuiStrongToast.data.PodParams
import java.lang.reflect.Proxy
import java.util.WeakHashMap

@SuppressLint("MissingPermission")
object SettingsHeadsetHook : HookContext() {
    private const val TAG = "HyperVivoPods-Settings"
    private const val PREFS_NAME = "hypervivopods_milink_state"
    private const val SETTINGS_REFRESH_INTERVAL_MS = 3_000L
    private const val VIVO_TWS_PACKAGE = "com.vivo.vivotws"
    private const val VIVO_DEVICE_DETAIL_ACTION = "com.vivo.btsettings.third.app.DEVICE_DETAIL"

    // 系统页新增的 vivo 功能项（App 内同名功能在系统设置页的镜像）。
    private const val PREF_KEY_EQ = "hypervivo_eq"
    private const val PREF_KEY_FIND = "hypervivo_find"
    private const val PREF_KEY_GAME = "hypervivo_game"
    private const val PREF_KEY_DUAL = "hypervivo_dual"
    private const val PREF_KEY_DUAL_MANAGE = "hypervivo_dual_manage"
    // 系统页内联横向设备卡片条（单个占位 preference，内容由 buildVivoDualStrip 注入）。
    private const val PREF_KEY_DUAL_STRIP = "hypervivo_dual_strip"
    private const val TAG_DUAL_STRIP = "hypervivo_dual_strip_view"
    // 旧版本逐行添加过的设备 preference key 前缀，仅用于清理。
    private const val PREF_KEY_DUAL_DEVICE_PREFIX = "hypervivo_dual_dev_"
    private const val PREF_KEY_WEAR = "hypervivo_wear"
    private const val PREF_KEY_HEARING = "hypervivo_hearing"
    private val HYPERVIVO_PREF_KEYS = setOf(
        PREF_KEY_EQ, PREF_KEY_FIND, PREF_KEY_GAME, PREF_KEY_DUAL, PREF_KEY_DUAL_MANAGE,
        PREF_KEY_DUAL_STRIP, PREF_KEY_WEAR, PREF_KEY_HEARING,
    )

    // vivo 用不了、需要从系统 OPPO 耳机页隐藏的功能项。
    // key 来自 MIUI Settings.apk 反编译：MiuiHeadsetFragment + res/xml/headsetlayout.xml，
    // 标题词作跨版本兜底。
    private val OPPO_ONLY_PREF_MARKERS = listOf(
        // 固件 OTA / 静默升级
        "检查更新", "固件升级", "版本更新", "系统升级", "本地升级", "OTA",
        "check_update", "checkUpdate", "firmware", "upgrade", "ota", "silentUpgrade",
        // OPPO / 小米专属音效与空间音频
        "LHDC", "高清音频", "空间音频", "spatial", "黄金听感", "定制音效", "杜比",
        "hd_audio", "spatial_audio_root_key", "surround_sound_3d_key",
        "headset_head_tracking_key", "headset_immersion_audio_key",
        "virtualSurroundSound", "Sound_Settings", "codec_claimer",
        // 小米音频共享 / AI 更多设置
        "audio_share_container", "audio_share_switch_pre", "audio_share_volume_pre",
        "bleShareAudioCategory", "moreSettingsInAi",
        // 依赖 OPPO/米系 setCommonCommand / changePlayStatus 的开关，vivo 耳机不响应：
        // 通知栏显示(114)、耳塞贴合度检测(changePlayStatus)、双连接模式(4)、自动接听(3)、
        // 健身检测、防丢、系统级 codec 下拉；低功耗音频(LE Audio) Air3 Pro 不支持。
        "notificationdisplay", "Ineartest", "MultiConnectMode", "AutoAckMode",
        "fitness_check", "mi_headset_loss_dialog", "codecType", "le_audio_pre",
        // 蓝牙 LE Audio profile 项（addPreferencesForProfiles 动态添加，无固定 key，按标题兜底）。
        "低功耗音频", "LE_AUDIO", "le_audio_profile",
    )

    private val knownManagedAddresses = linkedSetOf<String>()
    private val batteryViews = WeakHashMap<Any, BluetoothDevice>()
    private val headsetFragments = WeakHashMap<Any, Boolean>()
    private var context: Context? = null
    private var receiverRegistered = false
    private var currentAddress: String? = null
    private var currentName: String? = null
    private var currentBattery: BatteryParams = BatteryParams()
    private var currentAnc = 1
    private var currentTransparencyVocalEnhancement = false
    private var currentFirmware: String? = null
    // vivo 附加功能状态（与 App 侧 RfcommController 广播同步）。
    private var currentEqPreset = -1
    private var currentFindRinging = false
    private var currentGameMode = false
    private var currentDualConnection = false
    private var currentMultiDevices: List<VivoProtocol.MultiDevice> = emptyList()
    private var currentMultiDevicesJson: String? = null
    private var dualDialog: AlertDialog? = null
    private var dualDialogContainer: android.widget.LinearLayout? = null
    private val hookedDualStripRecyclerViews = WeakHashMap<Any, Boolean>()
    private val dualStripSavedPadding = WeakHashMap<View, IntArray>()
    private val dualStripSignatures = WeakHashMap<View, String>()
    private var currentWearMonitor: Boolean? = null
    private var currentHearingProtection: Boolean? = null
    private var proxyCheckSupportCalls = 0
    private var proxySetCommonCommandCalls = 0
    private var proxyGetDeviceConfigCalls = 0
    private var proxyGetCommonConfigCalls = 0
    private val refreshHandler = Handler(Looper.getMainLooper())
    private var refreshLoopStarted = false
    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (headsetFragments.keys.any { isManagedFragment(it) }) {
                requestBluetoothStatus("settings-periodic")
                refreshHandler.postDelayed(this, SETTINGS_REFRESH_INTERVAL_MS)
            } else {
                refreshLoopStarted = false
                Log.d(TAG, "settings periodic refresh stopped: no active fragment")
            }
        }
    }

    override fun onHook() {
        hookActivityEntry()
        hookSupportChecks()
        hookServiceProxy()
        hookBatteryView()
        hookFragmentState()
        hookVivoOnlyPage()
        hookOtaEntry()
    }

    private fun hookActivityEntry() {
        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.MiuiHeadsetActivity", "onCreate", Bundle::class.java)) {
                val activity = instance as? Context ?: return@hookBefore
                registerStatusReceiver(activity)
                val intent = callMethod(instance, "getIntent") as? Intent ?: return@hookBefore
                val device = intent.parcelableDevice("android.bluetooth.device.extra.DEVICE")
                Log.d(TAG, "Activity.onCreate before device=${device.describe()} support=${intent.getStringExtra("MIUI_HEADSET_SUPPORT")} comeFrom=${intent.getStringExtra("COME_FROM")} btAddress=${intent.getStringExtra("bluetoothaddress")} known=$knownManagedAddresses current=$currentAddress")
                if (!isManagedPod(device)) return@hookBefore
                intent.putExtra("MIUI_HEADSET_SUPPORT", fakeSupport())
                intent.putExtra("COME_FROM", intent.getStringExtra("COME_FROM") ?: "MIUI_BLUETOOTH_SETTINGS")
                intent.putExtra("DEVICE_ID", fakeDeviceId())
                Log.d(TAG, "MiuiHeadsetActivity intent patched address=${device?.address}")
            }
            hookActivityStringGetter("getDeviceID") { fakeDeviceId() }
            hookActivityStringGetter("getSupport") { fakeSupport() }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetActivity skipped", it) }

        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.MiuiHeadsetActivityPlugin", "onCreate", Bundle::class.java)) {
                val activity = instance as? Context ?: return@hookBefore
                registerStatusReceiver(activity)
                val intent = callMethod(instance, "getIntent") as? Intent ?: return@hookBefore
                val device = intent.parcelableDevice("android.bluetooth.device.extra.DEVICE")
                Log.d(TAG, "Plugin.onCreate before device=${device.describe()} support=${intent.getStringExtra("MIUI_HEADSET_SUPPORT")} comeFrom=${intent.getStringExtra("COME_FROM")} btAddress=${intent.getStringExtra("bluetoothaddress")} known=$knownManagedAddresses current=$currentAddress")
                if (!isManagedPod(device)) return@hookBefore
                intent.putExtra("MIUI_HEADSET_SUPPORT", fakeSupport())
                intent.putExtra("DEVICE_ID", fakeDeviceId())
                Log.d(TAG, "MiuiHeadsetActivityPlugin intent patched address=${device?.address}")
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetActivityPlugin skipped", it) }
    }

    private fun hookActivityStringGetter(methodName: String, value: () -> String) {
        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetActivity", methodName, 0)) {
                val device = runCatching { getObjectField(instance, "mDevice") as? BluetoothDevice }.getOrNull()
                Log.d(TAG, "Activity.$methodName old=$result device=${device.describe()} isManaged=${isManagedPod(device)}")
                if (!isManagedPod(device)) return@hookAfter
                result = value()
                Log.d(TAG, "Activity.$methodName forced=$result")
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetActivity.$methodName skipped", it) }
    }

    private fun hookSupportChecks() {
        hookStringStaticResult("com.android.settings.bluetooth.HeadsetIDConstants", "checkSupport") { support ->
            support.startsWith(fakeDeviceId()) || support.contains(fakeDeviceId())
        }
        hookStringStaticResult("com.android.settings.bluetooth.HeadsetIDConstants", "isTWS01Headset") { it == fakeDeviceId() }
        hookStringStaticResult("com.android.settings.bluetooth.HeadsetIDConstants", "isK77sHeadset") { false }
        hookBleMmaConnectByContext()
        hookBleMmaConnectByService()
    }

    private fun hookStringStaticResult(className: String, methodName: String, resultForValue: (String) -> Any) {
        runCatching {
            hookAfter(findMethod(className, methodName, String::class.java)) {
                val value = args[0] as? String ?: return@hookAfter
                Log.d(TAG, "$className.$methodName value=$value old=$result")
                val deviceId = fakeDeviceId()
                if (value != deviceId && !value.startsWith(deviceId)) return@hookAfter
                result = resultForValue(value)
                Log.d(TAG, "$className.$methodName forced value=$value result=$result")
            }
        }.onFailure { Log.w(TAG, "hook $className.$methodName(String) skipped", it) }
    }

    private fun hookBleMmaConnectByContext() {
        runCatching {
            hookAfter(findMethod("com.android.settings.bluetooth.HeadsetIDConstants", "isBleMmaConnect", Context::class.java, BluetoothDevice::class.java, String::class.java)) {
                val device = args[1] as? BluetoothDevice
                val deviceId = args[2] as? String
                Log.d(TAG, "isBleMmaConnect(Context) old=$result device=${device.describe()} deviceId=$deviceId service=${runCatching { callMethod(args[0], "getService") }.getOrNull()}")
                if (deviceId == fakeDeviceId() || isManagedPod(device)) {
                    result = true
                    Log.d(TAG, "isBleMmaConnect(Context) forced true")
                }
            }
        }.onFailure { Log.w(TAG, "hook HeadsetIDConstants.isBleMmaConnect(Context) skipped", it) }
    }

    private fun hookBleMmaConnectByService() {
        runCatching {
            val serviceClass = findClass("com.android.bluetooth.ble.app.IMiuiHeadsetService")
            hookAfter(findMethod("com.android.settings.bluetooth.HeadsetIDConstants", "isBleMmaConnect", serviceClass, BluetoothDevice::class.java, String::class.java)) {
                val device = args[1] as? BluetoothDevice
                val deviceId = args[2] as? String
                Log.d(TAG, "isBleMmaConnect(Service) old=$result service=${args[0]} device=${device.describe()} deviceId=$deviceId")
                if (deviceId == fakeDeviceId() || isManagedPod(device)) {
                    result = true
                    Log.d(TAG, "isBleMmaConnect(Service) forced true")
                }
            }
        }.onFailure { Log.w(TAG, "hook HeadsetIDConstants.isBleMmaConnect(Service) skipped", it) }
    }

    private fun hookServiceProxy() {
        val proxyClass = "com.android.bluetooth.ble.app.IMiuiHeadsetService\$Stub\$Proxy"
        hookProxyStringResult(proxyClass, "checkSupport", BluetoothDevice::class.java) { fakeSupport() }
        hookProxyStringArgResult(proxyClass, "getDeviceInfo") { fakeSupport() }
        hookProxyStringArgResult(proxyClass, "isSupportAudioSwitch") { "1" }
        hookProxyStringArgResult(proxyClass, "setCommonCommand", Int::class.java, String::class.java, BluetoothDevice::class.java) { commandArgs ->
            val command = commandArgs[0] as? Int
            if (command == 102) "0" else "1"
        }
        hookProxyVoidDeviceNoop(proxyClass, "connect", BluetoothDevice::class.java)
        hookProxyVoidDeviceNoop(proxyClass, "getDeviceConfig", BluetoothDevice::class.java)
        hookProxyVoidDeviceStringNoop(proxyClass, "getCommonConfig", BluetoothDevice::class.java, String::class.java)
        hookProxyBooleanStringResult(proxyClass, "isMiTWS") { true }
        hookProxyBooleanStringResult(proxyClass, "checkIsMiTWS") { true }
        hookProxyBooleanStringResult(proxyClass, "getRingFindState") { false }
        hookProxyVoidDeviceCommand(proxyClass, "changeAncMode", Int::class.java, BluetoothDevice::class.java) { commandArgs ->
            val miMode = commandArgs[0] as? Int ?: return@hookProxyVoidDeviceCommand null
            managedAncFromSettings(miMode)
        }
        hookProxyVoidDeviceCommand(proxyClass, "changeAncLevel", String::class.java, BluetoothDevice::class.java) { commandArgs ->
            val level = commandArgs[0] as? String ?: return@hookProxyVoidDeviceCommand null
            managedAncFromLevelCommand(level)
        }
    }

    private fun hookProxyStringResult(className: String, methodName: String, vararg parameterTypes: Class<*>, result: () -> String) {
        runCatching {
            hookBefore(findMethod(className, methodName, *parameterTypes)) {
                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
                val isManaged = isManagedPod(device)
                if (methodName == "checkSupport") proxyCheckSupportCalls++
                Log.d(TAG, "$methodName proxy call#${if (methodName == "checkSupport") proxyCheckSupportCalls else -1} device=${device.describe()} isManaged=$isManaged")
                if (!isManaged) return@hookBefore
                this.result = result()
                Log.d(TAG, "$methodName proxy forced result=${this.result} address=${device?.address}")
            }
        }.onFailure { Log.w(TAG, "hook proxy $methodName skipped", it) }
    }

    private fun hookProxyStringArgResult(className: String, methodName: String, vararg parameterTypes: Class<*>, result: (List<Any?>) -> String) {
        runCatching {
            hookBefore(findMethod(className, methodName, *parameterTypes)) {
                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
                val address = args.firstOrNull { it is String } as? String
                val isManaged = isManagedPod(device) || (address != null && isManagedAddress(address))
                if (methodName == "setCommonCommand") proxySetCommonCommandCalls++
                Log.d(TAG, "$methodName proxy call#${if (methodName == "setCommonCommand") proxySetCommonCommandCalls else -1} args=${args.describeArgs()} device=${device.describe()} addressArg=$address isManaged=$isManaged")
                if (!isManaged) return@hookBefore
                this.result = result(args)
                Log.d(TAG, "$methodName proxy forced result=${this.result} address=${device?.address ?: address}")
            }
        }.onFailure { Log.w(TAG, "hook proxy $methodName skipped", it) }
    }

    private fun hookProxyBooleanStringResult(className: String, methodName: String, result: () -> Boolean) {
        runCatching {
            hookBefore(findMethod(className, methodName, String::class.java)) {
                val address = args[0] as? String ?: return@hookBefore
                val isManaged = isManagedAddress(address)
                Log.d(TAG, "$methodName proxy string call address=$address isManaged=$isManaged oldKnown=$knownManagedAddresses current=$currentAddress")
                if (!isManaged) return@hookBefore
                this.result = result()
                Log.d(TAG, "$methodName proxy forced result=${this.result} address=$address")
            }
        }.onFailure { Log.w(TAG, "hook proxy $methodName skipped", it) }
    }

    private fun hookProxyVoidDeviceCommand(className: String, methodName: String, vararg parameterTypes: Class<*>, mode: (List<Any?>) -> Int?) {
        runCatching {
            hookBefore(findMethod(className, methodName, *parameterTypes)) {
                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
                Log.d(TAG, "$methodName proxy command args=${args.describeArgs()} device=${device.describe()} isManaged=${isManagedPod(device)}")
                if (!isManagedPod(device)) return@hookBefore
                val managedMode = mode(args) ?: return@hookBefore
                currentAnc = managedMode
                sendManagedAnc(managedMode)
                sendAncChanged(managedMode)
                this.result = null
                Log.d(TAG, "$methodName proxy command handled address=${device?.address} managedMode=$managedMode")
            }
        }.onFailure { Log.w(TAG, "hook proxy $methodName skipped", it) }
    }

    private fun hookProxyVoidDeviceNoop(className: String, methodName: String, vararg parameterTypes: Class<*>) {
        runCatching {
            hookBefore(findMethod(className, methodName, *parameterTypes)) {
                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
                if (methodName == "getDeviceConfig") proxyGetDeviceConfigCalls++
                val isManaged = isManagedPod(device)
                Log.d(TAG, "$methodName proxy before#${if (methodName == "getDeviceConfig") proxyGetDeviceConfigCalls else -1} device=${device.describe()} isManaged=$isManaged")
                if (!isManaged) return@hookBefore
                this.result = null
                Log.d(TAG, "$methodName proxy swallowed for virtual Oppo device")
            }
        }.onFailure { Log.w(TAG, "hook proxy noop $methodName skipped", it) }
    }

    private fun hookProxyVoidDeviceStringNoop(className: String, methodName: String, vararg parameterTypes: Class<*>) {
        runCatching {
            hookBefore(findMethod(className, methodName, *parameterTypes)) {
                val device = args.firstOrNull { it is BluetoothDevice } as? BluetoothDevice
                proxyGetCommonConfigCalls++
                val isManaged = isManagedPod(device)
                Log.d(TAG, "$methodName proxy before#$proxyGetCommonConfigCalls args=${args.describeArgs()} device=${device.describe()} isManaged=$isManaged")
                if (!isManaged) return@hookBefore
                this.result = null
                Log.d(TAG, "$methodName proxy swallowed for virtual Oppo device")
            }
        }.onFailure { Log.w(TAG, "hook proxy noop $methodName skipped", it) }
    }

    private fun hookBatteryView() {
        runCatching {
            hookConstructorAfter(findConstructorByParamCount("com.android.settings.bluetooth.tws.MiuiHeadsetBattery", 4)) {
                val device = args[0] as? BluetoothDevice ?: return@hookConstructorAfter
                val ctx = args[1] as? Context
                registerStatusReceiver(ctx)
                Log.d(TAG, "Battery.<init> device=${device.describe()} isManaged=${isManagedPod(device)} ctx=$ctx currentBattery=${settingsBatteryString()}")
                if (!isManagedPod(device)) return@hookConstructorAfter
                batteryViews[instance ?: return@hookConstructorAfter] = device
                requestBluetoothStatus("battery-init")
                updateBatteryView(instance)
                Log.d(TAG, "MiuiHeadsetBattery registered address=${device.address}")
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetBattery constructor skipped", it) }

        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.tws.MiuiHeadsetBattery", "onBatteryChanged", String::class.java)) {
                val device = batteryViews[instance]
                Log.d(TAG, "Battery.onBatteryChanged(String) original=${args[0]} mappedDevice=${device.describe()} isManaged=${isManagedPod(device)} forced=${settingsBatteryString()}")
                if (!isManagedPod(device)) return@hookBefore
                result = null
                updateBatteryView(instance)
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetBattery.onBatteryChanged(String) skipped", it) }
    }

    private fun hookFragmentState() {
        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "onCreateView", 3)) {
                registerStatusReceiver(runCatching { getObjectField(instance, "mActivity") as? Context }.getOrNull())
                Log.d(TAG, "Fragment.onCreateView after ${fragmentDebug(instance)} isManaged=${isManagedFragment(instance)}")
                if (!isManagedFragment(instance)) return@hookAfter
                instance?.let { headsetFragments[it] = true }
                requestBluetoothStatus("fragment-create")
                requestDeviceInfo("fragment-create")
                startPeriodicRefresh()
                injectFragmentStatus(instance)
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetFragment.onCreateView skipped", it) }

        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "onServiceConnected", 0)) {
                Log.d(TAG, "Fragment.onServiceConnected after ${fragmentDebug(instance)} isManaged=${isManagedFragment(instance)}")
                if (!isManagedFragment(instance)) return@hookAfter
                instance?.let { headsetFragments[it] = true }
                requestBluetoothStatus("service-connected")
                requestDeviceInfo("service-connected")
                startPeriodicRefresh()
                injectFragmentStatus(instance)
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetFragment.onServiceConnected skipped", it) }

        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.MiuiHeadsetFragment", "refreshStatus", String::class.java, String::class.java)) {
                val key = args[0] as? String
                val data = args[1] as? String
                Log.d(TAG, "Fragment.refreshStatus before key=$key data=$data ${fragmentDebug(instance)} isManaged=${isManagedFragment(instance)}")
                if (isManagedFragment(instance) && key?.startsWith("MMA_CONNECTION_FAILED") == true) {
                    Log.w(TAG, "Fragment.refreshStatus swallowed MMA failure for virtual Oppo device key=$key")
                    injectFragmentStatus(instance)
                    result = null
                }
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetFragment.refreshStatus skipped", it) }

        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.MiuiHeadsetFragment", "handleConnectMmaFailed", String::class.java)) {
                Log.w(TAG, "Fragment.handleConnectMmaFailed arg=${args[0]} ${fragmentDebug(instance)} isManaged=${isManagedFragment(instance)}")
                if (isManagedFragment(instance)) {
                    injectFragmentStatus(instance)
                    result = null
                    Log.w(TAG, "Fragment.handleConnectMmaFailed swallowed for virtual Oppo device")
                }
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetFragment.handleConnectMmaFailed skipped", it) }

        hookFragmentAncCommand("updateAncMode", Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!) { commandArgs ->
            managedAncFromSettings(commandArgs[0] as? Int ?: 0)
        }
        hookFragmentAncCommand("updateAncLevel", String::class.java, Boolean::class.javaPrimitiveType!!) { commandArgs ->
            val level = commandArgs[0] as? String ?: ""
            managedAncFromLevelCommand(level)
        }
    }

    private fun hookFragmentAncCommand(methodName: String, vararg parameterTypes: Class<*>, mode: (List<Any?>) -> Int?) {
        runCatching {
            hookBefore(findMethod("com.android.settings.bluetooth.MiuiHeadsetFragment", methodName, *parameterTypes)) {
                Log.d(TAG, "MiuiHeadsetFragment.$methodName before args=${args.describeArgs()} ${fragmentDebug(instance)} isManaged=${isManagedFragment(instance)}")
                if (!isManagedFragment(instance)) return@hookBefore
                val updateDevice = args.getOrNull(1) as? Boolean ?: true
                if (!updateDevice) return@hookBefore
                val managedMode = mode(args) ?: return@hookBefore
                currentAnc = managedMode
                sendManagedAnc(managedMode)
                sendAncChanged(managedMode)
                runCatching { callMethod(instance, "updateAncUi", settingsAncLevel(), false) }
                injectFragmentStatus(instance)
                result = null
                Log.d(TAG, "MiuiHeadsetFragment.$methodName handled managedMode=$managedMode")
            }
        }.onFailure { Log.w(TAG, "hook MiuiHeadsetFragment.$methodName skipped", it) }
    }

    /**
     * 把系统耳机设置页改造成 vivo 专用页：
     * 借壳 OPPO deviceId 进页面后，系统会把 OPPO 专属项（固件 OTA、LHDC、空间音频、
     * DeepX 立体声效等）一并渲染出来。vivo 走 GAIA-over-RFCOMM，没有这些通道，点击只会静默失败。
     * 这里遍历页面里的 Preference，按标题/key 隐藏这些项，并用点击拦截兜底。
     * MIUI 无反编译产物、拿不到确切 key，故以标题文本匹配为主，并打印日志便于核对。
     */
    private fun hookVivoOnlyPage() {
        // 页面构建完成后清理，多个时机兜底；setVisible(false) 幂等。
        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "onViewCreated", 2)) {
                if (isManagedFragment(instance)) {
                    hideOppoPreferences(instance)
                    bindVivoUpdateEntry(instance)
                }
            }
        }.onFailure { Log.w(TAG, "hook Fragment.onViewCreated for vivo-only page skipped", it) }

        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "onResume", 0)) {
                if (isManagedFragment(instance)) {
                    hideOppoPreferences(instance)
                    bindVivoUpdateEntry(instance)
                    requestVivoMultiDevices("settings-resume")
                }
            }
        }.onFailure { Log.w(TAG, "hook Fragment.onResume for vivo-only page skipped", it) }

        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "onDestroy", 0)) {
                dismissVivoDualDialog()
            }
        }.onFailure { Log.w(TAG, "hook Fragment.onDestroy for vivo-only page skipped", it) }

        // vivo Air3 Pro 只有降噪/通透/关闭三档；系统在降噪态会额外渲染 OPPO 的四档
        // 强度调节条（自适应/轻度/均衡/深度），vivo 不支持，每次 updateAncUi 后隐藏。
        runCatching {
            hookAfter(findMethod("com.android.settings.bluetooth.MiuiHeadsetFragment", "updateAncUi", String::class.java, Boolean::class.javaPrimitiveType!!)) {
                if (isManagedFragment(instance)) hideAncLevelAdjust(instance)
            }
        }.onFailure { Log.w(TAG, "hook Fragment.updateAncUi for vivo-only page skipped", it) }

        // 点击兜底：即使隐藏遗漏，点击 OPPO 专属项也消费掉并给提示，不再静默失败。
        // onPreferenceTreeClick 声明在父类 PreferenceFragmentCompat 里，需沿父类链查找。
        runCatching {
            hookBefore(findMethodInHierarchy("com.android.settings.bluetooth.MiuiHeadsetFragment", "onPreferenceTreeClick", 1)) {
                if (!isManagedFragment(instance)) return@hookBefore
                val pref = args.firstOrNull() ?: return@hookBefore
                val title = runCatching { callMethod(pref, "getTitle")?.toString() }.getOrNull().orEmpty()
                val key = runCatching { callMethod(pref, "getKey")?.toString() }.getOrNull().orEmpty()
                // 系统「手势操作」(key_config) 进入的是 MiuiHeadsetKeyConfigFragment，走 OPPO/米系
                // setFunKey / setCommonCommand(105/106) 协议，vivo 耳机用不了；改为跳到 HyperVivoPods 手势页。
                if (key == "key_config") {
                    openVivoGesturePage(instance)
                    result = true
                    return@hookBefore
                }
                // 系统页新增的 vivo 功能项（见 ensureVivoCustomPreferences）。
                when (key) {
                    PREF_KEY_EQ -> {
                        showVivoEqDialog(instance)
                        result = true
                        return@hookBefore
                    }
                    PREF_KEY_FIND -> {
                        toggleVivoFind(instance)
                        result = true
                        return@hookBefore
                    }
                    PREF_KEY_DUAL_MANAGE -> {
                        showVivoDualManageDialog(instance)
                        result = true
                        return@hookBefore
                    }
                }
                if (key in HYPERVIVO_PREF_KEYS) {
                    result = true
                    return@hookBefore
                }
                if (!isOppoOnlyPreference(title, key)) return@hookBefore
                Log.d(TAG, "vivo-only page swallowed OPPO pref click title=$title key=$key")
                result = true
                context?.let { Toast.makeText(it, "vivo 耳机不支持该功能", Toast.LENGTH_SHORT).show() }
            }
        }.onFailure { Log.w(TAG, "hook Fragment.onPreferenceTreeClick for vivo-only page skipped", it) }
    }

    /**
     * 系统耳机页的「手势操作」(key `key_config`) 点击后原本会 changeFragment 到系统自带的
     * MiuiHeadsetKeyConfigFragment（OPPO/米系 setFunKey 协议），vivo 耳机不响应。
     * 这里改为拉起 HyperVivoPods 的手势控制页（GAIA 0x0102/0x0131/0x0106），并带上当前耳机地址。
     */
    private fun openVivoGesturePage(fragment: Any?) {
        runCatching {
            val ctx = runCatching { callMethod(fragment, "requireContext") as? Context }.getOrNull()
                ?: runCatching { callMethod(fragment, "getActivity") as? Context }.getOrNull()
                ?: context
                ?: return
            val device = runCatching { getObjectField(fragment, "mDevice") as? BluetoothDevice }.getOrNull()
            val address = (runCatching { device?.address }.getOrNull() ?: currentAddress)?.uppercase().orEmpty()
            val intent = Intent().apply {
                setClassName("dev.hypervivopods.panel", "dev.hypervivopods.panel.MainActivity")
                action = HyperVivoPodsAction.ACTION_OPEN_GESTURE
                putExtra(HyperVivoPodsAction.EXTRA_ADDRESS, address)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            ctx.startActivity(intent)
            Log.i(TAG, "vivo-only page redirected key_config to HyperVivoPods gesture page address=$address")
        }.onFailure {
            Log.w(TAG, "redirect key_config to HyperVivoPods failed", it)
            context?.let { Toast.makeText(it, "请在 HyperVivoPods 中设置手势", Toast.LENGTH_SHORT).show() }
        }
    }

    // ---- 系统页新增的 vivo 功能项（与 App 内同名功能镜像） ----

    private fun vivoString(name: String, fallback: String, ctx: Context? = context): String {
        val c = ctx ?: return fallback
        return runCatching {
            val moduleCtx = c.createPackageContext(BuildConfig.APPLICATION_ID, Context.CONTEXT_IGNORE_SECURITY)
            val id = moduleCtx.resources.getIdentifier(name, "string", BuildConfig.APPLICATION_ID)
            if (id != 0) moduleCtx.resources.getString(id) else fallback
        }.getOrDefault(fallback)
    }

    private fun isArgCompatible(param: Class<*>, arg: Any?): Boolean {
        if (arg == null) return !param.isPrimitive
        val target = when (param) {
            Boolean::class.javaPrimitiveType -> Boolean::class.javaObjectType
            Int::class.javaPrimitiveType -> Int::class.javaObjectType
            Long::class.javaPrimitiveType -> Long::class.javaObjectType
            else -> param
        }
        return target.isAssignableFrom(arg.javaClass)
    }

    /** 按参数类型挑重载（如 setTitle(CharSequence) / setSummary(CharSequence)），避免误选 int 重载。 */
    private fun invokeTyped(instance: Any?, methodName: String, vararg args: Any?): Any? {
        if (instance == null) return null
        var cls: Class<*>? = instance.javaClass
        while (cls != null) {
            val candidates = cls.declaredMethods.filter { it.name == methodName && it.parameterTypes.size == args.size }
            val method = candidates.firstOrNull { m ->
                m.parameterTypes.withIndex().all { (i, t) -> isArgCompatible(t, args.getOrNull(i)) }
            }
            if (method != null) {
                method.isAccessible = true
                return method.invoke(instance, *args)
            }
            cls = cls.superclass
        }
        throw NoSuchMethodException("$methodName/${args.size}")
    }

    private fun newPreference(className: String, ctx: Context): Any {
        val cls = findClass(className)
        val ctor = cls.getConstructor(Context::class.java).apply { isAccessible = true }
        return ctor.newInstance(ctx)
    }

    /** 给 CheckBoxPreference 挂 OnPreferenceChangeListener（动态代理，避免依赖 Settings 的编译期类）。 */
    private fun attachSwitchChangeListener(key: String, pref: Any) {
        runCatching {
            val listenerClass = findClass("androidx.preference.Preference\$OnPreferenceChangeListener")
            val proxy = Proxy.newProxyInstance(listenerClass.classLoader, arrayOf(listenerClass)) { proxyObj, method, args ->
                when (method.name) {
                    "onPreferenceChange" -> {
                        val enabled = args?.getOrNull(1) as? Boolean ?: false
                        handleVivoSwitchChange(key, enabled)
                        true
                    }
                    "equals" -> proxyObj === args?.getOrNull(0)
                    "hashCode" -> System.identityHashCode(proxyObj)
                    "toString" -> "HyperVivoPods-$key"
                    else -> null
                }
            }
            val setter = pref.javaClass.methods.firstOrNull {
                it.name == "setOnPreferenceChangeListener" && it.parameterTypes.size == 1
            } ?: error("setOnPreferenceChangeListener not found")
            setter.isAccessible = true
            setter.invoke(pref, proxy)
        }.onFailure { Log.w(TAG, "attachSwitchChangeListener failed key=$key", it) }
    }

    /**
     * 往系统耳机页的 switchConfig 分组追加 vivo 可用功能：
     * DeepX 立体声效(0x0118)、查找耳机(0x0120)、游戏低延时(0x0151)、双设备连接(0x014C)、
     * 佩戴检测(0x0103)、听力保护(0x0152)。按机型能力（tws_config.json）决定是否展示。
     */
    private fun ensureVivoCustomPreferences(fragment: Any?) {
        if (fragment == null) return
        runCatching {
            val ctx = runCatching { getObjectField(fragment, "mActivity") as? Context }.getOrNull()
                ?: context ?: return
            val device = runCatching { getObjectField(fragment, "mDevice") as? BluetoothDevice }.getOrNull()
            val address = runCatching { device?.address }.getOrNull()
            if (!address.isNullOrBlank()) currentAddress = address
            val name = currentName
                ?: runCatching { device?.name ?: device?.alias }.getOrNull().orEmpty()
            val spec = VivoModelRegistry.match(name)
            val screen = runCatching { invokeTyped(fragment, "getPreferenceScreen") }.getOrNull() ?: return
            val category = runCatching { invokeTyped(fragment, "findPreference", "switchConfig") }.getOrNull() ?: screen
            fun exists(key: String) = runCatching { invokeTyped(fragment, "findPreference", key) }.getOrNull() != null
            fun addClick(key: String, title: String, order: Int) {
                if (exists(key)) return
                val pref = newPreference("com.android.settingslib.miuisettings.preference.Preference", ctx)
                invokeTyped(pref, "setKey", key)
                invokeTyped(pref, "setTitle", title)
                invokeTyped(pref, "setPersistent", false)
                invokeTyped(pref, "setOrder", order)
                invokeTyped(category, "addPreference", pref)
                Log.d(TAG, "vivo-only page added pref key=$key title=$title")
            }
            fun addSwitch(key: String, title: String, summary: String, order: Int) {
                if (exists(key)) return
                val pref = newPreference("com.android.settingslib.miuisettings.preference.CheckBoxPreference", ctx)
                invokeTyped(pref, "setKey", key)
                invokeTyped(pref, "setTitle", title)
                invokeTyped(pref, "setSummary", summary)
                invokeTyped(pref, "setPersistent", false)
                invokeTyped(pref, "setOrder", order)
                attachSwitchChangeListener(key, pref)
                invokeTyped(category, "addPreference", pref)
                Log.d(TAG, "vivo-only page added switch key=$key title=$title")
            }
            if (spec?.eq != false) {
                addClick(PREF_KEY_EQ, vivoString("eq_preset_title", "DeepX 立体声效", ctx), 30)
            }
            if (spec?.find != false) {
                addClick(PREF_KEY_FIND, vivoString("find_earbuds", "查找耳机", ctx), 31)
            }
            if (spec?.game != false) {
                addSwitch(
                    PREF_KEY_GAME,
                    vivoString("game_mode", "游戏低延时", ctx),
                    vivoString("game_mode_summary", "降低游戏声音延迟", ctx),
                    32,
                )
            }
            if (spec?.dual != false) {
                addSwitch(
                    PREF_KEY_DUAL,
                    vivoString("dual_device_connection", "双设备连接", ctx),
                    vivoString("multi_device_desc", "配对另一台设备，体验两台设备间的自动音频切换。", ctx),
                    33,
                )
                addClick(
                    PREF_KEY_DUAL_MANAGE,
                    vivoString("multi_device_manage_title", "双连接管理", ctx),
                    34,
                )
                if (!exists(PREF_KEY_DUAL_STRIP)) {
                    val strip = newPreference("androidx.preference.Preference", ctx)
                    // 默认 MIUI preference 行是 HyperCellLayout（模板布局，不认普通子 View）；
                    // 换成框架的普通 LinearLayout 行布局，内容由 buildVivoDualStrip 注入。
                    runCatching { invokeTyped(strip, "setLayoutResource", android.R.layout.two_line_list_item) }
                    invokeTyped(strip, "setKey", PREF_KEY_DUAL_STRIP)
                    invokeTyped(strip, "setPersistent", false)
                    invokeTyped(strip, "setSelectable", false)
                    invokeTyped(strip, "setOrder", 35)
                    runCatching { invokeTyped(category, "addPreference", strip) }
                }
            }
            // 设备行占用 35..79；佩戴检测/听力保护排到后面，避免 order 冲突。
            if (VivoModelRegistry.supportsWearDetection(spec?.key)) {
                addSwitch(
                    PREF_KEY_WEAR,
                    vivoString("wear_monitor", "佩戴检测", ctx),
                    vivoString("wear_monitor_summary", "摘下耳机自动暂停，戴上继续播放", ctx),
                    80,
                )
            }
            if (VivoModelRegistry.supportsHearingProtection(spec?.key)) {
                addSwitch(
                    PREF_KEY_HEARING,
                    vivoString("hearing_protection", "听力保护", ctx),
                    vivoString("hearing_protection_summary", "限制音量与收听时长，保护听力", ctx),
                    81,
                )
            }
            refreshVivoCustomPreferences(fragment)
        }.onFailure { Log.w(TAG, "ensureVivoCustomPreferences failed", it) }
    }

    private fun refreshVivoCustomPreferences(fragment: Any? = null) {
        val targets = if (fragment != null) listOf(fragment) else headsetFragments.keys.toList()
        targets.forEach { frag ->
            if (frag == null || !isManagedFragment(frag)) return@forEach
            runCatching {
                fun pref(key: String) = runCatching { invokeTyped(frag, "findPreference", key) }.getOrNull()
                pref(PREF_KEY_EQ)?.let { invokeTyped(it, "setSummary", vivoEqSummary()) }
                pref(PREF_KEY_FIND)?.let {
                    invokeTyped(
                        it,
                        "setSummary",
                        if (currentFindRinging) {
                            vivoString("find_earbuds_stop", "停止提示音")
                        } else {
                            vivoString("find_earbuds_play", "播放提示音")
                        },
                    )
                }
                pref(PREF_KEY_GAME)?.let { invokeTyped(it, "setChecked", currentGameMode) }
                pref(PREF_KEY_DUAL)?.let { invokeTyped(it, "setChecked", currentDualConnection) }
                pref(PREF_KEY_DUAL_MANAGE)?.let { invokeTyped(it, "setSummary", vivoDualManageSummary()) }
                pref(PREF_KEY_WEAR)?.let { invokeTyped(it, "setChecked", currentWearMonitor == true) }
                pref(PREF_KEY_HEARING)?.let { invokeTyped(it, "setChecked", currentHearingProtection == true) }
                syncVivoDualDevicePreferences(frag)
            }.onFailure { Log.w(TAG, "refreshVivoCustomPreferences failed", it) }
        }
    }

    /**
     * 把 0x8249 上报的多设备列表渲染成系统设置页里的横向图标卡片条（对照 vivo 官方
     * App 的 preference_dual_connection：横向滚动的设备卡片）。列表变化时重绘卡片；
     * 点按卡片切换连接（0x014C），长按移除（0x014D），头部「双连接管理」弹窗仍保留。
     */
    private fun syncVivoDualDevicePreferences(fragment: Any?) {
        if (fragment == null) return
        runCatching {
            val category = runCatching { invokeTyped(fragment, "findPreference", "switchConfig") }.getOrNull()
                ?: runCatching { invokeTyped(fragment, "getPreferenceScreen") }.getOrNull()
                ?: return
            // 清理旧版本逐行添加的设备 preference，避免与横向卡片条重复。
            runCatching {
                val count = invokeTyped(category, "getPreferenceCount") as? Int ?: 0
                for (i in count - 1 downTo 0) {
                    val p = invokeTyped(category, "getPreference", i) ?: continue
                    val k = runCatching { invokeTyped(p, "getKey") as? String }.getOrNull() ?: continue
                    if (k.startsWith(PREF_KEY_DUAL_DEVICE_PREFIX)) {
                        runCatching { invokeTyped(category, "removePreference", p) }
                    }
                }
            }
            if (runCatching { invokeTyped(fragment, "findPreference", PREF_KEY_DUAL_STRIP) }.getOrNull() == null) return
            val root = runCatching { getObjectField(fragment, "mRootView") as? View }.getOrNull() ?: return
            val rv = findRecyclerView(root) ?: return
            hookDualStripRecyclerView(rv)
            rv.post { renderVivoDualStrip(rv) }
        }.onFailure { Log.w(TAG, "syncVivoDualDevicePreferences failed", it) }
    }

    private fun findRecyclerView(root: View): ViewGroup? {
        var cls: Class<*>? = root.javaClass
        while (cls != null) {
            if (cls.name == "androidx.recyclerview.widget.RecyclerView") return root as? ViewGroup
            cls = cls.superclass
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findRecyclerView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun stripPreferenceKeyForChild(rv: ViewGroup, child: View): String? {
        val adapter = runCatching { invokeTyped(rv, "getAdapter") }.getOrNull() ?: return null
        val pos = runCatching { invokeTyped(rv, "getChildAdapterPosition", child) as? Int }.getOrNull() ?: return null
        if (pos < 0) return null
        val item = runCatching { invokeTyped(adapter, "getItem", pos) }.getOrNull() ?: return null
        return runCatching { invokeTyped(item, "getKey") as? String }.getOrNull()
    }

    private fun hookDualStripRecyclerView(rv: ViewGroup) {
        if (hookedDualStripRecyclerViews.containsKey(rv)) return
        runCatching {
            val iface = Class.forName(
                "androidx.recyclerview.widget.RecyclerView\$OnChildAttachStateChangeListener",
                false,
                rv.javaClass.classLoader,
            )
            val proxy = Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { proxyObj, method, args ->
                when (method.name) {
                    "onChildViewAttachedToWindow" -> {
                        val child = args?.getOrNull(0) as? View
                        if (child != null && child is ViewGroup) {
                            val key = stripPreferenceKeyForChild(rv, child)
                            if (key == PREF_KEY_DUAL_STRIP) {
                                if (child.findViewWithTag<View>(TAG_DUAL_STRIP) == null) {
                                    buildVivoDualStrip(child)
                                }
                            } else if (child.findViewWithTag<View>(TAG_DUAL_STRIP) != null) {
                                cleanupStaleDualStrip(child)
                            }
                        }
                        null
                    }
                    "onChildViewDetachedFromWindow" -> null
                    "equals" -> proxyObj === args?.getOrNull(0)
                    "hashCode" -> System.identityHashCode(proxyObj)
                    "toString" -> "HyperVivoPods-dual-strip"
                    else -> null
                }
            }
            invokeTyped(rv, "addOnChildAttachStateChangeListener", proxy)
            hookedDualStripRecyclerViews[rv] = true
            Log.d(TAG, "dual strip RecyclerView hooked")
        }.onFailure { Log.w(TAG, "hookDualStripRecyclerView failed", it) }
    }

    private fun renderVivoDualStrip(rv: ViewGroup) {
        runCatching {
            val adapter = invokeTyped(rv, "getAdapter") ?: return
            val count = invokeTyped(adapter, "getItemCount") as? Int ?: 0
            var pos = -1
            for (i in 0 until count) {
                val item = runCatching { invokeTyped(adapter, "getItem", i) }.getOrNull() ?: continue
                val key = runCatching { invokeTyped(item, "getKey") as? String }.getOrNull()
                if (key == PREF_KEY_DUAL_STRIP) {
                    pos = i
                    break
                }
            }
            if (pos < 0) return
            val holder = invokeTyped(rv, "findViewHolderForAdapterPosition", pos) ?: return
            val itemView = runCatching { getObjectField(holder, "itemView") as? View }.getOrNull() ?: return
            val vg = itemView as? ViewGroup ?: return
            buildVivoDualStrip(vg)
        }.onFailure { Log.w(TAG, "renderVivoDualStrip failed", it) }
    }

    private fun cleanupStaleDualStrip(view: ViewGroup) {
        runCatching {
            for (i in view.childCount - 1 downTo 0) {
                val c = view.getChildAt(i)
                if (c.tag == TAG_DUAL_STRIP) {
                    view.removeViewAt(i)
                } else {
                    c.visibility = View.VISIBLE
                }
            }
            dualStripSavedPadding.remove(view)?.let { p ->
                view.setPadding(p[0], p[1], p[2], p[3])
            }
            dualStripSignatures.remove(view)
        }.onFailure { Log.w(TAG, "cleanupStaleDualStrip failed", it) }
    }

    private fun buildVivoDualStrip(itemView: ViewGroup) {
        val ctx = itemView.context
        val devices = currentMultiDevices.sortedWith(
            compareByDescending<VivoProtocol.MultiDevice> { it.isLocal }
                .thenByDescending { it.connected }
        )
        val signature = devices.joinToString("|") {
            "${it.address}:${it.connected}:${it.isLocal}:${it.name}"
        }
        if (dualStripSignatures[itemView] == signature &&
            itemView.findViewWithTag<View>(TAG_DUAL_STRIP) != null
        ) {
            return
        }
        dualStripSignatures[itemView] = signature
        if (!dualStripSavedPadding.containsKey(itemView)) {
            dualStripSavedPadding[itemView] = intArrayOf(
                itemView.paddingLeft, itemView.paddingTop, itemView.paddingRight, itemView.paddingBottom,
            )
        }
        // 保留 Preference 原本的标题/摘要子视图（只是隐藏），避免 RecyclerView 复用 holder
        // 时系统绑定找不到视图；只移除我们上一次注入的卡片条。
        for (i in itemView.childCount - 1 downTo 0) {
            val c = itemView.getChildAt(i)
            if (c.tag == TAG_DUAL_STRIP) itemView.removeViewAt(i) else c.visibility = View.GONE
        }
        itemView.setPadding(0, 0, 0, 0)
        val scroll = android.widget.HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            tag = TAG_DUAL_STRIP
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val row = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setPadding(dp(ctx, 12), dp(ctx, 2), dp(ctx, 12), dp(ctx, 10))
        }
        if (devices.isEmpty()) {
            row.addView(TextView(ctx).apply {
                text = vivoString("multi_device_empty", "耳机未上报已配对的设备", ctx)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
                alpha = 0.6f
                setPadding(0, dp(ctx, 10), 0, dp(ctx, 10))
            })
        } else {
            devices.forEach { row.addView(buildVivoDeviceCard(ctx, it)) }
        }
        scroll.addView(row)
        itemView.addView(scroll)
    }

    private fun buildVivoDeviceCard(ctx: Context, device: VivoProtocol.MultiDevice): View {
        val card = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            layoutParams = android.widget.LinearLayout.LayoutParams(
                dp(ctx, 92),
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(ctx, 4)
                marginEnd = dp(ctx, 4)
            }
            setPadding(0, dp(ctx, 6), 0, dp(ctx, 4))
            isClickable = true
            if (!device.isLocal) {
                setOnClickListener {
                    val target = !device.connected
                    applyOptimisticMultiDeviceState(device.address, target)
                    sendVivoMultiDeviceConnect(device.address, target)
                    Toast.makeText(
                        ctx,
                        if (device.connected) "正在断开…" else "正在连接…",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                setOnLongClickListener {
                    confirmRemoveVivoDevice(ctx, device)
                    true
                }
            }
        }
        val circleSize = dp(ctx, 52)
        val iconWrap = android.widget.FrameLayout(ctx).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(circleSize, circleSize)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(vivoDeviceCircleColor(ctx, device))
            }
        }
        val iconSize = dp(ctx, 26)
        iconWrap.addView(android.widget.ImageView(ctx).apply {
            layoutParams = android.widget.FrameLayout.LayoutParams(iconSize, iconSize, android.view.Gravity.CENTER)
            setImageDrawable(vivoDeviceIcon(ctx, device))
        })
        card.addView(iconWrap)
        card.addView(TextView(ctx).apply {
            text = when {
                device.isLocal -> vivoString("multi_device_this_phone", "本机", ctx)
                device.name.isNotBlank() -> device.name
                else -> device.address
            }
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = android.view.Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = android.widget.LinearLayout.LayoutParams(
                dp(ctx, 88),
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(ctx, 6) }
        })
        card.addView(TextView(ctx).apply {
            text = when {
                device.isLocal -> vivoString("multi_device_host", "当前设备", ctx)
                device.connected -> vivoString("multi_device_row_connected", "已连接", ctx)
                else -> vivoString("multi_device_row_paired", "已配对", ctx)
            }
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10f)
            alpha = 0.55f
            gravity = android.view.Gravity.CENTER
            maxLines = 1
            layoutParams = android.widget.LinearLayout.LayoutParams(
                dp(ctx, 88),
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(ctx, 2) }
        })
        return card
    }

    private fun confirmRemoveVivoDevice(ctx: Context, device: VivoProtocol.MultiDevice) {
        runCatching {
            AlertDialog.Builder(ctx)
                .setTitle(vivoString("multi_device_remove", "移除", ctx))
                .setMessage("从双连接列表中移除「${device.name.ifBlank { device.address }}」？")
                .setPositiveButton(vivoString("multi_device_remove", "移除", ctx)) { _, _ ->
                    sendVivoMultiDeviceRemove(device.address)
                    Toast.makeText(ctx, "正在移除…", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }.onFailure { Log.w(TAG, "confirmRemoveVivoDevice failed", it) }
    }

    private fun vivoThemeColor(ctx: Context, attr: Int, fallback: Int): Int {
        return runCatching {
            val tv = android.util.TypedValue()
            if (!ctx.theme.resolveAttribute(attr, tv, true)) fallback
            else if (tv.resourceId != 0) ctx.getColor(tv.resourceId) else tv.data
        }.getOrDefault(fallback)
    }

    private fun vivoDeviceCircleColor(ctx: Context, device: VivoProtocol.MultiDevice): Int {
        val accent = vivoThemeColor(ctx, android.R.attr.colorAccent, 0xFF3482FF.toInt())
        val normal = vivoThemeColor(ctx, android.R.attr.colorControlNormal, 0xFF888888.toInt())
        val base = if (device.connected) accent else normal
        val alpha = if (device.connected) 0.16f else 0.09f
        return android.graphics.Color.argb(
            (android.graphics.Color.alpha(base) * alpha).toInt().coerceIn(0, 255),
            android.graphics.Color.red(base),
            android.graphics.Color.green(base),
            android.graphics.Color.blue(base),
        )
    }

    private fun vivoDeviceIcon(ctx: Context, device: VivoProtocol.MultiDevice): android.graphics.drawable.Drawable? {
        // 与 App 内双连接列表共用 VivoProtocol.iconKind + 同一套官方 icon_dua 矢量图标，
        // 避免两处图标造型/分类不一致。
        val resName = when (VivoProtocol.iconKind(device)) {
            VivoProtocol.ICON_KIND_COMPUTER -> "ic_vivo_dual_computer"
            VivoProtocol.ICON_KIND_PAD -> "ic_vivo_dual_tablet"
            VivoProtocol.ICON_KIND_DEFAULT -> "ic_vivo_dual_default"
            else -> "ic_vivo_dual_phone"
        }
        return runCatching {
            val moduleCtx = ctx.createPackageContext(BuildConfig.APPLICATION_ID, Context.CONTEXT_IGNORE_SECURITY)
            val id = moduleCtx.resources.getIdentifier(resName, "drawable", BuildConfig.APPLICATION_ID)
            val d = if (id != 0) moduleCtx.getDrawable(id)?.mutate() else null
            // 已连接用主题强调色，未连接用普通前景色，跟随深色模式。
            val tv = android.util.TypedValue()
            val attr = if (device.connected) android.R.attr.colorAccent else android.R.attr.colorControlNormal
            ctx.theme.resolveAttribute(attr, tv, true)
            val color = if (tv.resourceId != 0) ctx.getColor(tv.resourceId) else tv.data
            d?.setTint(color)
            d
        }.getOrNull()
    }

    private fun vivoEqSummary(): String {
        val name = VivoProtocol.AUDIO_EFFECT_PRESETS.firstOrNull { it.id == currentEqPreset }?.name
        return name ?: vivoString("eq_preset_summary", "选择 DeepX 立体声效预设")
    }

    private fun sendVivoFeatureBroadcast(action: String, extras: Map<String, Any?>) {
        val ctx = context ?: return
        ctx.sendBroadcast(Intent(action).apply {
            if (action != HyperVivoPodsAction.ACTION_FIND_EARBUDS_SET) {
                currentAddress?.let { putExtra("address", it) }
            }
            extras.forEach { (k, v) ->
                when (v) {
                    is Boolean -> putExtra(k, v)
                    is Int -> putExtra(k, v)
                    is String -> putExtra(k, v)
                }
            }
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        Log.d(TAG, "vivo feature broadcast action=$action extras=$extras")
    }

    private fun handleVivoSwitchChange(key: String, enabled: Boolean) {
        val ctx = context ?: return
        when (key) {
            PREF_KEY_GAME -> {
                currentGameMode = enabled
                sendVivoFeatureBroadcast(HyperVivoPodsAction.ACTION_GAME_MODE_SET, mapOf("enabled" to enabled))
            }
            PREF_KEY_DUAL -> {
                currentDualConnection = enabled
                sendVivoFeatureBroadcast(HyperVivoPodsAction.ACTION_DUAL_DEVICE_CONNECTION_SET, mapOf("enabled" to enabled))
            }
            PREF_KEY_WEAR -> {
                currentWearMonitor = enabled
                sendVivoFeatureBroadcast(HyperVivoPodsAction.ACTION_WEAR_MONITOR_SET, mapOf("enabled" to enabled))
            }
            PREF_KEY_HEARING -> {
                currentHearingProtection = enabled
                sendVivoFeatureBroadcast(HyperVivoPodsAction.ACTION_HEARING_PROTECTION_SET, mapOf("enabled" to enabled))
            }
            else -> return
        }
        saveState(ctx)
        refreshVivoCustomPreferences()
        Log.d(TAG, "vivo switch toggled key=$key enabled=$enabled")
    }

    private fun showVivoEqDialog(fragment: Any?) {
        val ctx = runCatching { invokeTyped(fragment, "getActivity") as? Context }.getOrNull()
            ?: context ?: return
        val presets = VivoProtocol.AUDIO_EFFECT_PRESETS
        if (presets.isEmpty()) return
        val checked = presets.indexOfFirst { it.id == currentEqPreset }
        runCatching {
            AlertDialog.Builder(ctx)
                .setTitle(vivoString("eq_preset_title", "DeepX 立体声效", ctx))
                .setSingleChoiceItems(presets.map { it.name }.toTypedArray(), checked) { dialog, which ->
                    val presetId = presets[which].id
                    currentEqPreset = presetId
                    saveState(ctx)
                    sendVivoFeatureBroadcast(HyperVivoPodsAction.ACTION_EQ_PRESET_SET, mapOf("preset" to presetId))
                    refreshVivoCustomPreferences()
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }.onFailure { Log.w(TAG, "showVivoEqDialog failed", it) }
    }

    private fun toggleVivoFind(fragment: Any?) {
        val ctx = runCatching { invokeTyped(fragment, "getActivity") as? Context }.getOrNull()
            ?: context ?: return
        val address = runCatching { (getObjectField(fragment, "mDevice") as? BluetoothDevice)?.address }.getOrNull()
            ?: currentAddress
        if (address.isNullOrBlank()) {
            Toast.makeText(ctx, "耳机未连接", Toast.LENGTH_SHORT).show()
            return
        }
        if (currentFindRinging) {
            commitVivoFind(ctx, address, false)
            return
        }
        // 响铃前提示：提示音音量较大，先取下耳机。
        runCatching {
            AlertDialog.Builder(ctx)
                .setTitle(vivoString("find_earbuds", "查找耳机", ctx))
                .setMessage(vivoString("find_earbuds_warning", "耳机将播放较大提示音，请先取下耳机", ctx))
                .setPositiveButton(vivoString("find_earbuds_play", "播放提示音", ctx)) { _, _ ->
                    commitVivoFind(ctx, address, true)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }.onFailure { Log.w(TAG, "toggleVivoFind dialog failed", it) }
    }

    private fun commitVivoFind(ctx: Context, address: String, ring: Boolean) {
        currentFindRinging = ring
        saveState(ctx)
        refreshVivoCustomPreferences()
        sendVivoFeatureBroadcast(
            HyperVivoPodsAction.ACTION_FIND_EARBUDS_SET,
            mapOf("address" to address, "ring" to ring),
        )
    }

    // ---- 系统页「双连接管理」（0x8249 设备列表 + 0x014C/0x014D 控制） ----

    private fun dp(ctx: Context, value: Int): Int =
        (value * ctx.resources.displayMetrics.density + 0.5f).toInt()

    private fun parseMultiDevicesJson(json: String?): List<VivoProtocol.MultiDevice> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        VivoProtocol.MultiDevice(
                            address = o.optString("address"),
                            connected = o.optBoolean("connected", false),
                            name = o.optString("name"),
                            isLocal = o.optBoolean("isLocal", false),
                            cod = o.optInt("cod", 0),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun vivoDualManageSummary(): String {
        val devices = currentMultiDevices
        if (devices.isEmpty()) {
            return vivoString("multi_device_manage_empty_summary", "管理已配对的设备")
        }
        val otherConnected = devices.count { it.connected && !it.isLocal }
        return if (otherConnected > 0) {
            vivoString("multi_device_manage_connected_summary", "已连接 %d 台其他设备").format(otherConnected)
        } else {
            val paired = devices.count { !it.isLocal }.takeIf { it > 0 } ?: devices.size
            vivoString("multi_device_manage_paired_summary", "已配对 %d 台设备").format(paired)
        }
    }

    private fun requestVivoMultiDevices(reason: String) {
        val ctx = context ?: return
        ctx.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_MULTI_DEVICES_REFRESH).apply {
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        Log.d(TAG, "requested vivo multi devices ($reason)")
    }

    /**
     * 耳机对 0x014C 的 0x8249 回读并不稳定/可能有延迟，先把点击后的目标状态落到本地，
     * 让卡片和头部摘要立即变化；后续耳机上报的 0x8249 会以真实状态覆盖这里。
     */
    private fun applyOptimisticMultiDeviceState(address: String, connected: Boolean) {
        val ctx = context ?: return
        val updated = currentMultiDevices.map {
            if (!it.isLocal && it.address.equals(address, ignoreCase = true)) it.copy(connected = connected) else it
        }
        if (updated == currentMultiDevices) return
        currentMultiDevices = updated
        currentDualConnection = updated.any { it.connected && !it.isLocal }
        currentMultiDevicesJson = runCatching {
            org.json.JSONArray().apply {
                updated.forEach { d ->
                    put(
                        org.json.JSONObject().apply {
                            put("address", d.address)
                            put("connected", d.connected)
                            put("name", d.name)
                            put("isLocal", d.isLocal)
                            put("cod", d.cod)
                        },
                    )
                }
            }.toString()
        }.getOrNull() ?: currentMultiDevicesJson
        saveState(ctx)
        refreshVivoCustomPreferences()
        refreshVivoDualDialog()
        Log.d(TAG, "optimistic multi-device state address=$address connected=$connected")
    }

    private fun sendVivoMultiDeviceConnect(address: String, connected: Boolean) {
        val ctx = context ?: return
        ctx.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_MULTI_DEVICE_CONNECT).apply {
            putExtra(HyperVivoPodsAction.EXTRA_MULTI_DEVICE_ADDRESS, address)
            putExtra(HyperVivoPodsAction.EXTRA_MULTI_DEVICE_CONNECTED, connected)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        Log.d(TAG, "sent vivo multi device connect address=$address connected=$connected")
    }

    private fun sendVivoMultiDeviceRemove(address: String) {
        val ctx = context ?: return
        ctx.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_MULTI_DEVICE_REMOVE).apply {
            putExtra(HyperVivoPodsAction.EXTRA_MULTI_DEVICE_ADDRESS, address)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        Log.d(TAG, "sent vivo multi device remove address=$address")
    }

    private fun showVivoDualManageDialog(fragment: Any?) {
        val ctx = runCatching { invokeTyped(fragment, "getActivity") as? Context }.getOrNull()
            ?: runCatching { callMethod(fragment, "requireContext") as? Context }.getOrNull()
            ?: context ?: return
        dismissVivoDualDialog()
        val container = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(ctx, 22), dp(ctx, 6), dp(ctx, 22), dp(ctx, 6))
        }
        val scroll = android.widget.ScrollView(ctx).apply { addView(container) }
        val dialog = AlertDialog.Builder(ctx)
            .setTitle(vivoString("multi_device_manage_title", "双连接管理", ctx))
            .setView(scroll)
            .setNegativeButton(vivoString("multi_device_dialog_close", "关闭", ctx), null)
            .create()
        dualDialog = dialog
        dualDialogContainer = container
        dialog.setOnDismissListener {
            if (dualDialog === dialog) {
                dualDialog = null
                dualDialogContainer = null
            }
        }
        dialog.show()
        rebuildVivoDualDialogRows(ctx, container)
        requestVivoMultiDevices("dual-dialog-open")
    }

    private fun rebuildVivoDualDialogRows(ctx: Context, container: android.widget.LinearLayout) {
        container.removeAllViews()
        val devices = currentMultiDevices.sortedWith(
            compareByDescending<VivoProtocol.MultiDevice> { it.isLocal }
                .thenByDescending { it.connected }
        )
        if (devices.isEmpty()) {
            container.addView(TextView(ctx).apply {
                text = vivoString("multi_device_empty", "耳机未上报已配对的设备", ctx)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                alpha = 0.6f
                setPadding(0, dp(ctx, 14), 0, dp(ctx, 14))
            })
            return
        }
        devices.forEachIndexed { index, device ->
            val row = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(ctx, 12), 0, dp(ctx, 12))
                if (!device.isLocal) {
                    isClickable = true
                    setOnClickListener {
                        val target = !device.connected
                        applyOptimisticMultiDeviceState(device.address, target)
                        sendVivoMultiDeviceConnect(device.address, target)
                        Toast.makeText(
                            ctx,
                            if (device.connected) "正在断开…" else "正在连接…",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
            val col = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
            }
            val displayName = when {
                device.isLocal -> vivoString("multi_device_this_phone", "本机", ctx)
                device.name.isNotBlank() -> device.name
                else -> device.address
            }
            col.addView(TextView(ctx).apply {
                text = displayName
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
                maxLines = 1
            })
            col.addView(TextView(ctx).apply {
                text = when {
                    device.isLocal -> vivoString("multi_device_host", "当前设备", ctx)
                    device.connected -> vivoString("multi_device_row_connected", "已连接", ctx)
                    else -> vivoString("multi_device_row_paired", "已配对", ctx)
                }
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
                alpha = 0.6f
            })
            row.addView(col)
            if (!device.isLocal) {
                row.addView(TextView(ctx).apply {
                    text = vivoString("multi_device_remove", "移除", ctx)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                    alpha = 0.75f
                    setPadding(dp(ctx, 12), dp(ctx, 6), 0, dp(ctx, 6))
                    isClickable = true
                    setOnClickListener {
                        sendVivoMultiDeviceRemove(device.address)
                        Toast.makeText(ctx, "正在移除…", Toast.LENGTH_SHORT).show()
                    }
                })
            }
            container.addView(row)
            if (index != devices.lastIndex) {
                container.addView(View(ctx).apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(ctx, 1),
                    )
                    setBackgroundColor(0x1F888888)
                })
            }
        }
    }

    private fun refreshVivoDualDialog() {
        val dialog = dualDialog ?: return
        val container = dualDialogContainer ?: return
        if (!dialog.isShowing) return
        val ctx = container.context
        if (Looper.myLooper() == Looper.getMainLooper()) {
            rebuildVivoDualDialogRows(ctx, container)
        } else {
            refreshHandler.post {
                if (dualDialog === dialog) rebuildVivoDualDialogRows(ctx, container)
            }
        }
    }

    private fun dismissVivoDualDialog() {
        runCatching { dualDialog?.dismiss() }
        dualDialog = null
        dualDialogContainer = null
    }

    /**
     * 「检查更新」不是 Preference，而是 res/layout/headsetlayout.xml 里的 R.id.otaLayout。
     * vivo 固件更新由 vivo 耳机 App 负责，系统这条 OPPO OTA 通道用不了。
     * 保留该卡片并改造成 vivo 耳机 App 入口：副标题显示 vivo 耳机 App 版本/安装状态，
     * 点击跳到 vivo 耳机 App 的设备详情页（内有固件升级入口）；未安装则提示。
     * 同时拦截 getAccountInfo 兜底，避免系统发起无效 OTA 网络请求。
     */
    private fun hookOtaEntry() {
        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "setOtaOnclick", 0)) {
                if (isManagedFragment(instance)) bindVivoUpdateEntry(instance)
            }
        }.onFailure { Log.w(TAG, "hook Fragment.setOtaOnclick for vivo-only page skipped", it) }

        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "refreshStatusUi", 1)) {
                if (isManagedFragment(instance)) bindVivoUpdateEntry(instance)
            }
        }.onFailure { Log.w(TAG, "hook Fragment.refreshStatusUi for vivo-only page skipped", it) }

        runCatching {
            hookAfter(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "refreshInDisconnect", 0)) {
                if (isManagedFragment(instance)) bindVivoUpdateEntry(instance)
            }
        }.onFailure { Log.w(TAG, "hook Fragment.refreshInDisconnect for vivo-only page skipped", it) }

        // 点击兜底：即使监听被系统覆盖，也不再发起无效的 OTA 网络请求。
        runCatching {
            hookBefore(findMethodByParamCount("com.android.settings.bluetooth.MiuiHeadsetFragment", "getAccountInfo", 1)) {
                if (!isManagedFragment(instance)) return@hookBefore
                Log.d(TAG, "vivo-only page swallowed OTA getAccountInfo")
                result = null
                openVivoAppForUpdate(instance)
            }
        }.onFailure { Log.w(TAG, "hook Fragment.getAccountInfo for vivo-only page skipped", it) }
    }

    /** 把系统「检查更新」卡片绑定到 vivo 耳机 App（显示 App 版本，点击跳转更新）。 */
    @Suppress("DEPRECATION")
    private fun bindVivoUpdateEntry(fragment: Any?) {
        if (fragment == null) return
        val root = runCatching { getObjectField(fragment, "mRootView") as? View }.getOrNull() ?: return
        val res = root.context.resources
        fun idOf(name: String) = runCatching {
            res.getIdentifier(name, "id", "com.android.settings")
        }.getOrDefault(0)
        val layoutId = idOf("otaLayout")
        if (layoutId == 0) return
        val ota = runCatching { root.findViewById<View>(layoutId) }.getOrNull() ?: return
        val cardId = idOf("otaCard")
        val titleId = idOf("updateTextView")
        val versionId = idOf("versionName")
        val redDotId = idOf("red_dot")
        val appVersion = vivoAppVersion(root.context)
        val installed = appVersion != null
        val firmware = currentFirmware?.takeIf { it.isNotBlank() }
        runCatching {
            if (cardId != 0) root.findViewById<View>(cardId)?.visibility = View.VISIBLE
            ota.visibility = View.VISIBLE
            ota.isEnabled = true
            if (redDotId != 0) root.findViewById<View>(redDotId)?.visibility = View.INVISIBLE
            if (titleId != 0) (root.findViewById<View>(titleId) as? TextView)?.text = "检查更新"
            if (versionId != 0) {
                (root.findViewById<View>(versionId) as? TextView)?.text = if (firmware != null) {
                    "固件版本 $firmware"
                } else {
                    "前往 vivo 耳机 App 检查更新"
                }
            }
            ota.setOnClickListener { openVivoAppForUpdate(fragment) }
            // 关闭系统 OTA 支持标记，避免 refreshStatusUi / 系统逻辑重新绑定 OPPO OTA。
            setObjectField(fragment, "mSupportOta", false)
        }
        Log.d(TAG, "vivo-only page bound OTA card firmware=$firmware installed=${appVersion != null}")
    }

    @Suppress("DEPRECATION")
    private fun vivoAppVersion(ctx: Context): String? = runCatching {
        ctx.packageManager.getPackageInfo(VIVO_TWS_PACKAGE, 0).versionName
    }.getOrNull()

    /** 打开 vivo 耳机 App 的当前设备详情页（固件更新入口）；失败则回退到 App 主页面。 */
    private fun openVivoAppForUpdate(fragment: Any?) {
        val ctx = runCatching { callMethod(fragment, "requireContext") as? Context }.getOrNull()
            ?: runCatching { callMethod(fragment, "getActivity") as? Context }.getOrNull()
            ?: context
            ?: return
        if (vivoAppVersion(ctx) == null) {
            Toast.makeText(ctx, "请先安装 vivo 耳机 App", Toast.LENGTH_SHORT).show()
            return
        }
        val device = runCatching { getObjectField(fragment, "mDevice") as? BluetoothDevice }.getOrNull()
        val launched = runCatching {
            val args = Bundle().apply {
                if (device != null) {
                    putParcelable("device", device)
                    runCatching { device.address }.getOrNull()?.let { putString("device_address", it) }
                }
            }
            val intent = Intent(VIVO_DEVICE_DETAIL_ACTION).apply {
                setPackage(VIVO_TWS_PACKAGE)
                putExtra(":settings:show_fragment_args", args)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }.isSuccess
        if (!launched) {
            runCatching {
                val launch = ctx.packageManager.getLaunchIntentForPackage(VIVO_TWS_PACKAGE)
                    ?: error("no launch intent")
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(launch)
            }.onFailure {
                Toast.makeText(ctx, "无法打开 vivo 耳机 App", Toast.LENGTH_SHORT).show()
            }
        }
        Log.i(TAG, "OTA card opened vivo earphone app device=${device?.address} launched=$launched")
    }

    private fun hideAncLevelAdjust(fragment: Any?) {
        val root = runCatching { getObjectField(fragment, "mRootView") as? View }.getOrNull() ?: return
        val res = root.context.resources
        listOf("ancAdjust", "ancAdjustText", "transparentAdjust", "transparentAdjustText").forEach { name ->
            val id = runCatching { res.getIdentifier(name, "id", "com.android.settings") }.getOrDefault(0)
            if (id != 0) runCatching { root.findViewById<View>(id)?.visibility = View.GONE }
        }
    }

    private fun hideOppoPreferences(fragment: Any?) {
        val screen = runCatching { callMethod(fragment, "getPreferenceScreen") }.getOrNull()
        if (screen == null) {
            Log.d(TAG, "hideOppoPreferences: getPreferenceScreen unavailable, scanning fields")
            scanPreferenceFields(fragment)
            return
        }
        walkAndHide(screen, 0)
    }

    /** getPreferenceScreen 拿不到时，退而扫描实例字段里的 Preference / PreferenceGroup。 */
    private fun scanPreferenceFields(fragment: Any?) {
        if (fragment == null) return
        var cls: Class<*>? = fragment.javaClass
        val seen = mutableSetOf<Int>()
        while (cls != null && cls != Any::class.java) {
            for (field in cls.declaredFields) {
                runCatching {
                    field.isAccessible = true
                    val value = field.get(fragment) ?: return@runCatching
                    if (!seen.add(System.identityHashCode(value))) return@runCatching
                    val isGroup = runCatching { callMethod(value, "getPreferenceCount") }.getOrNull() != null
                    val isPref = runCatching { callMethod(value, "getTitle") }.getOrNull() != null
                    if (isGroup || isPref) walkAndHide(value, 0)
                }
            }
            cls = cls.superclass
        }
    }

    private fun walkAndHide(node: Any?, depth: Int) {
        if (node == null || depth > 10) return
        val title = runCatching { callMethod(node, "getTitle")?.toString() }.getOrNull().orEmpty()
        val key = runCatching { callMethod(node, "getKey")?.toString() }.getOrNull().orEmpty()
        if (isOppoOnlyPreference(title, key)) {
            runCatching { callMethod(node, "setVisible", false) }
            Log.d(TAG, "vivo-only page hid OPPO pref title=$title key=$key")
            return
        }
        val count = runCatching { callMethod(node, "getPreferenceCount") as? Int }.getOrNull() ?: 0
        for (i in 0 until count) {
            walkAndHide(runCatching { callMethod(node, "getPreference", i) }.getOrNull(), depth + 1)
        }
    }

    private fun isOppoOnlyPreference(title: String, key: String): Boolean {
        val text = "$title $key"
        return OPPO_ONLY_PREF_MARKERS.any { text.contains(it, ignoreCase = true) }
    }

    private fun registerStatusReceiver(ctx: Context?) {
        if (ctx == null || receiverRegistered) return
        context = ctx.applicationContext ?: ctx
        loadState()
        val filter = IntentFilter().apply {
            addAction(HyperVivoPodsAction.ACTION_PODS_CONNECTED)
            addAction(HyperVivoPodsAction.ACTION_PODS_DISCONNECTED)
            addAction(HyperVivoPodsAction.ACTION_PODS_BATTERY_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_PODS_ANC_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_PODS_DEVICE_INFO_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_CONFIG_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_PODS_GAME_MODE_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_PODS_WEAR_MONITOR_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_PODS_HEARING_PROTECTION_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_PODS_DUAL_DEVICE_CONNECTION_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_PODS_MULTI_DEVICES_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_PODS_EQ_PRESET_CHANGED)
            addAction(HyperVivoPodsAction.ACTION_PODS_FIND_EARBUDS_STATE)
        }
        context?.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    HyperVivoPodsAction.ACTION_CONFIG_CHANGED -> {
                        refreshConfig()
                        updateFragments()
                    }
                    HyperVivoPodsAction.ACTION_PODS_CONNECTED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                        currentName = intent.getStringExtra("device_name") ?: currentName
                        currentAddress?.let { knownManagedAddresses.add(it.uppercase()) }
                    }
                    HyperVivoPodsAction.ACTION_PODS_BATTERY_CHANGED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                        currentBattery = intent.batteryStatusFromExtras() ?: intent.parcelableStatus() ?: currentBattery
                        currentAddress?.let { knownManagedAddresses.add(it.uppercase()) }
                        saveState(context)
                        updateBatteryViews()
                        updateFragments()
                    }
                    HyperVivoPodsAction.ACTION_PODS_ANC_CHANGED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                        currentAnc = intent.getIntExtra("status", currentAnc)
                        currentAddress?.let { knownManagedAddresses.add(it.uppercase()) }
                        saveState(context)
                        updateFragments()
                    }
                    HyperVivoPodsAction.ACTION_PODS_DEVICE_INFO_CHANGED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                        intent.getStringExtra(HyperVivoPodsAction.EXTRA_DEVICE_FIRMWARE)
                            ?.takeIf { it.isNotBlank() }
                            ?.let { currentFirmware = it }
                        currentAddress?.let { knownManagedAddresses.add(it.uppercase()) }
                        saveState(context)
                        updateFragments()
                    }
                    HyperVivoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                        currentTransparencyVocalEnhancement = intent.getBooleanExtra("enabled", currentTransparencyVocalEnhancement)
                        currentAddress?.let { knownManagedAddresses.add(it.uppercase()) }
                        saveState(context)
                        updateFragments()
                    }
                    HyperVivoPodsAction.ACTION_PODS_GAME_MODE_CHANGED -> {
                        currentGameMode = intent.getBooleanExtra("enabled", currentGameMode)
                        saveState(context)
                        refreshVivoCustomPreferences()
                    }
                    HyperVivoPodsAction.ACTION_PODS_WEAR_MONITOR_CHANGED -> {
                        currentWearMonitor = intent.getBooleanExtra("enabled", currentWearMonitor ?: false)
                        saveState(context)
                        refreshVivoCustomPreferences()
                    }
                    HyperVivoPodsAction.ACTION_PODS_HEARING_PROTECTION_CHANGED -> {
                        currentHearingProtection = intent.getBooleanExtra("enabled", currentHearingProtection ?: false)
                        saveState(context)
                        refreshVivoCustomPreferences()
                    }
                    HyperVivoPodsAction.ACTION_PODS_DUAL_DEVICE_CONNECTION_CHANGED -> {
                        currentDualConnection = intent.getBooleanExtra("enabled", currentDualConnection)
                        saveState(context)
                        refreshVivoCustomPreferences()
                    }
                    HyperVivoPodsAction.ACTION_PODS_MULTI_DEVICES_CHANGED -> {
                        currentMultiDevicesJson = intent.getStringExtra(HyperVivoPodsAction.EXTRA_MULTI_DEVICES_JSON)
                        currentMultiDevices = parseMultiDevicesJson(currentMultiDevicesJson)
                        currentDualConnection = currentMultiDevices.any { it.connected && !it.isLocal }
                        saveState(context)
                        refreshVivoCustomPreferences()
                        refreshVivoDualDialog()
                    }
                    HyperVivoPodsAction.ACTION_PODS_EQ_PRESET_CHANGED -> {
                        currentEqPreset = intent.getIntExtra("preset", currentEqPreset)
                        saveState(context)
                        refreshVivoCustomPreferences()
                    }
                    HyperVivoPodsAction.ACTION_PODS_FIND_EARBUDS_STATE -> {
                        val state = intent.getStringExtra("state")
                        val failed = intent.getBooleanExtra("failed", false)
                        currentFindRinging = !failed && (state == "STARTING" || state == "RINGING")
                        saveState(context)
                        refreshVivoCustomPreferences()
                    }
                }
                Log.d(TAG, "state action=${intent?.action} address=$currentAddress anc=$currentAnc battery=${settingsBatteryString()}")
            }
        }, filter, Context.RECEIVER_EXPORTED)
        receiverRegistered = true
        requestBluetoothStatus("receiver-register")
        Log.d(TAG, "registered status receiver context=$context")
    }

    private fun requestDeviceInfo(reason: String) {
        val ctx = context ?: return
        ctx.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_DEVICE_INFO_REFRESH).apply {
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        Log.d(TAG, "requested vivo device info ($reason)")
    }

    private fun requestBluetoothStatus(reason: String) {
        val ctx = context ?: return
        listOf(HyperVivoPodsAction.ACTION_PODS_UI_INIT, HyperVivoPodsAction.ACTION_REFRESH_STATUS).forEach { action ->
            ctx.sendBroadcast(Intent(action).apply {
                setPackage("com.android.bluetooth")
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }
        Log.d(TAG, "requested bluetooth status reason=$reason")
    }

    private fun startPeriodicRefresh() {
        if (refreshLoopStarted) return
        refreshLoopStarted = true
        refreshHandler.removeCallbacks(refreshRunnable)
        refreshHandler.postDelayed(refreshRunnable, SETTINGS_REFRESH_INTERVAL_MS)
        Log.d(TAG, "settings periodic refresh started")
    }

    private fun updateBatteryViews() {
        batteryViews.keys.toList().forEach { view ->
            runCatching { updateBatteryView(view) }
                .onFailure { Log.w(TAG, "update battery view failed", it) }
        }
    }

    private fun updateBatteryView(view: Any?) {
        val values = settingsBatteryValues()
        callMethod(view, "onBatteryChanged", values[0], values[1], values[2])
        Log.d(TAG, "Battery.onBatteryChanged(int,int,int) forced=${values.joinToString(",")}")
    }

    private fun updateFragments() {
        headsetFragments.keys.toList().forEach { fragment ->
            if (isManagedFragment(fragment)) {
                injectFragmentStatus(fragment)
            }
        }
    }

    /**
     * OPPO Enco buds expose up to four ANC levels + transparency vocal enhancement, which
     * the MIUI settings page renders from this level-code list. vivo Air3 Pro only has the
     * three canonical modes (NC / Transparency / Off) and no vocal enhancement, so injecting
     * the full OPPO list leaves tappable entries that do nothing. Keep only the codes vivo
     * can honour; the three-mode ANC is already conveyed by [settingsAncMode].
     */
    private fun settingsAncLevelCodes(): String {
        return if (isVivoCurrentDevice()) "0200" else "0100;0101;0102;0103;0200;0201"
    }

    private fun isVivoCurrentDevice(): Boolean {
        if (isVivoEarphoneName(currentName)) return true
        val address = currentAddress ?: return false
        val name = runCatching { BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(address)?.name }.getOrNull()
        return isVivoEarphoneName(name)
    }

    private fun injectFragmentStatus(fragment: Any?) {
        runCatching {
            val payload = "${settingsAncMode()}|${settingsAncLevelCodes()}|${settingsBatteryString()}|00"
            Log.d(TAG, "injectFragmentStatus payload=$payload ${fragmentDebug(fragment)}")
            callMethod(fragment, "updateAtUiInfo", payload)
            callMethod(fragment, "updateAncUi", settingsAncLevel(), false)
            val device = runCatching { getObjectField(fragment, "mDevice") as? BluetoothDevice }.getOrNull()
            val address = device?.address
            if (address != null) {
                val refreshPayload = settingsRefreshPayload()
                Log.d(TAG, "injectFragmentStatus refreshPayload=$refreshPayload address=$address")
                callMethod(fragment, "refreshStatus", address, refreshPayload)
            }
            Log.d(TAG, "fragment status injected anc=$currentAnc battery=${settingsBatteryString()}")
            hideOppoPreferences(fragment)
            bindVivoUpdateEntry(fragment)
            ensureVivoCustomPreferences(fragment)
            refreshVivoCustomPreferences(fragment)
        }.onFailure { Log.w(TAG, "inject fragment status failed", it) }
    }

    private fun isManagedFragment(fragment: Any?): Boolean {
        val device = runCatching { getObjectField(fragment, "mDevice") as? BluetoothDevice }.getOrNull()
        val deviceId = runCatching { getObjectField(fragment, "mDeviceId") as? String }.getOrNull()
        val support = runCatching { getObjectField(fragment, "mSupport") as? String }.getOrNull()
        val fakeDeviceId = fakeDeviceId()
        return isManagedPod(device) || deviceId == fakeDeviceId || support?.startsWith(fakeDeviceId) == true
    }

    private fun isManagedPod(device: BluetoothDevice?): Boolean {
        if (device == null) return false
        val address = runCatching { device.address }.getOrNull()
        if (address != null && isManagedAddress(address)) return true
        val name = runCatching { device.name ?: device.alias }.getOrNull().orEmpty()
        // vivo/iQOO 耳机走 GAIA-over-RFCOMM，同样由本模块接管；系统耳机设置页必须把它们当成
        // OPPO 耳机那样 patch intent / 注入真实状态，否则会显示 fakeDeviceId 遗留的 OPPO 功能。
        val result = name.contains("oppo", ignoreCase = true) || isVivoEarphoneName(name)
        if (result && address != null) {
            knownManagedAddresses.add(address.uppercase())
            currentAddress = address
            currentName = name
        }
        return result
    }

    private fun BluetoothDevice?.describe(): String {
        if (this == null) return "null"
        val address = runCatching { this.address }.getOrNull()
        val name = runCatching { this.name }.getOrNull()
        val alias = runCatching { this.alias }.getOrNull()
        return "BluetoothDevice(address=$address,name=$name,alias=$alias)"
    }

    private fun List<Any?>.describeArgs(): String {
        return joinToString(prefix = "[", postfix = "]") { arg ->
            when (arg) {
                is BluetoothDevice -> arg.describe()
                else -> arg?.toString() ?: "null"
            }
        }
    }

    private fun fragmentDebug(fragment: Any?): String {
        val device = runCatching { getObjectField(fragment, "mDevice") as? BluetoothDevice }.getOrNull()
        val deviceId = runCatching { getObjectField(fragment, "mDeviceId") as? String }.getOrNull()
        val support = runCatching { getObjectField(fragment, "mSupport") as? String }.getOrNull()
        val service = runCatching { getObjectField(fragment, "mService") }.getOrNull()
        val hfp = runCatching { getObjectField(fragment, "mBluetoothHfp") }.getOrNull()
        val cached = runCatching { getObjectField(fragment, "mCachedDevice") }.getOrNull()
        val supportAnc = runCatching { getObjectField(fragment, "mSupportAnc") }.getOrNull()
        val ancCached = runCatching { getObjectField(fragment, "mAncCached") }.getOrNull()
        val pendingAnc = runCatching { getObjectField(fragment, "mPendingAnc") }.getOrNull()
        val ancPendingStatus = runCatching { getObjectField(fragment, "mAncPendingStatus") }.getOrNull()
        return "fragment(device=${device.describe()},deviceId=$deviceId,support=$support,service=$service,hfp=$hfp,cached=$cached,supportAnc=$supportAnc,ancCached=$ancCached,pendingAnc=$pendingAnc,ancPending=$ancPendingStatus)"
    }

    private fun isManagedAddress(address: String): Boolean {
        val normalized = address.uppercase()
        return normalized == currentAddress?.uppercase() || normalized in knownManagedAddresses
    }

    private fun settingsBatteryString(): String {
        return settingsBatteryValues().joinToString(",")
    }

    private fun settingsBatteryValues(): List<Int> {
        loadState()
        return listOf(
            batteryValue(currentBattery.left),
            batteryValue(currentBattery.right),
            batteryValue(currentBattery.case)
        )
    }

    private fun batteryValue(params: PodParams?): Int {
        if (params?.isConnected != true) return 255
        val value = params.battery.coerceIn(0, 100)
        return if (params.isCharging) value or 128 else value
    }

    private fun settingsAncMode(): String {
        loadState()
        return when (currentAnc) {
            2, 5, 6, 7, 8 -> "1"
            3 -> "2"
            else -> "0"
        }
    }

    private fun settingsAncLevel(): String {
        loadState()
        // MIUI Settings level codes: 0103=Smart, 0101=Light, 0100=Medium, 0102=Deep, 0201=Transparency vocal enhancement.
        // vivo Air3 Pro 只有降噪/通透/关闭三档；currentAnc=2 表示降噪，必须落到 01xx，
        // 否则会落到 0000 被系统当成「关闭」，导致系统页高亮和 App 状态不一致。
        return when (currentAnc) {
            2 -> "0100"
            5 -> "0103"
            6 -> "0101"
            7 -> "0100"
            8 -> "0102"
            3 -> if (currentTransparencyVocalEnhancement) "0201" else "0200"
            else -> "0000"
        }
    }

    private fun settingsRefreshPayload(): String {
        val battery = settingsBatteryString().split(",")
        val left = battery.getOrNull(0).orEmpty()
        val right = battery.getOrNull(1).orEmpty()
        val box = battery.getOrNull(2).orEmpty()
        val values = MutableList(16) { "" }
        values[0] = left
        values[1] = right
        values[2] = box
        values[7] = settingsAncLevel()
        values[8] = "false"
        values[11] = "00"
        values[13] = "00"
        values[14] = "00"
        return values.joinToString(",")
    }

    private fun managedAncFromSettings(mode: Int): Int {
        return when (mode) {
            1 -> 2
            2 -> 3
            else -> 1
        }
    }

    private fun managedAncFromLevel(level: String): Int {
        // Convert MIUI Settings level code back to internal OPPO ANC intensity state.
        return when {
            level.startsWith("0103") -> 5
            level.startsWith("0101") -> 6
            level.startsWith("0100") -> 7
            level.startsWith("0102") -> 8
            level.startsWith("01") -> 7
            level.startsWith("02") -> 3
            else -> 1
        }
    }

    private fun sendManagedTransparencyVocalEnhancementFromLevel(level: String) {
        when {
            level.startsWith("0201") -> sendManagedTransparencyVocalEnhancement(true)
            level.startsWith("0200") -> sendManagedTransparencyVocalEnhancement(false)
        }
    }

    private fun managedAncFromLevelCommand(level: String): Int? {
        if (level.startsWith("02")) {
            currentAnc = 3
            sendManagedTransparencyVocalEnhancementFromLevel(level)
            return null
        }
        return managedAncFromLevel(level)
    }

    private fun sendManagedAnc(mode: Int) {
        val ctx = context ?: run {
            Log.w(TAG, "sendManagedAnc skipped: context is null mode=$mode")
            return
        }
        ctx.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_ANC_SELECT).apply {
            putExtra("status", mode)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
    }

    private fun sendManagedTransparencyVocalEnhancement(enabled: Boolean) {
        val ctx = context ?: run {
            Log.w(TAG, "sendManagedTransparencyVocalEnhancement skipped: context is null enabled=$enabled")
            return
        }
        currentTransparencyVocalEnhancement = enabled
        ctx.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET).apply {
            putExtra("enabled", enabled)
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        ctx.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED).apply {
            putExtra("enabled", enabled)
            setPackage(BuildConfig.APPLICATION_ID)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        ctx.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_REFRESH_STATUS).apply {
            setPackage("com.android.bluetooth")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
        Log.d(TAG, "sendManagedTransparencyVocalEnhancement broadcast sent enabled=$enabled")
    }

    private fun sendAncChanged(mode: Int) {
        val ctx = context ?: return
        listOf(BuildConfig.APPLICATION_ID, "com.android.settings", "com.milink.service").forEach { targetPackage ->
            ctx.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_PODS_ANC_CHANGED).apply {
                putExtra("status", mode)
                setPackage(targetPackage)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.parcelableDevice(key: String): BluetoothDevice? {
        return runCatching { getParcelableExtra(key, BluetoothDevice::class.java) }.getOrNull()
            ?: runCatching { getParcelableExtra<BluetoothDevice>(key) }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun Intent.parcelableStatus(): BatteryParams? {
        return runCatching { getParcelableExtra("status", BatteryParams::class.java) }.getOrNull()
            ?: runCatching { getParcelableExtra<BatteryParams>("status") }.getOrNull()
    }

    private fun Intent.batteryStatusFromExtras(): BatteryParams? {
        if (!hasExtra("left_connected") && !hasExtra("right_connected") && !hasExtra("case_connected")) return null
        return BatteryParams(
            left = PodParams(
                getIntExtra("left_battery", 0),
                getBooleanExtra("left_charging", false),
                getBooleanExtra("left_connected", false),
                0
            ),
            right = PodParams(
                getIntExtra("right_battery", 0),
                getBooleanExtra("right_charging", false),
                getBooleanExtra("right_connected", false),
                0
            ),
            case = PodParams(
                getIntExtra("case_battery", 0),
                getBooleanExtra("case_charging", false),
                getBooleanExtra("case_connected", false),
                0
            )
        )
    }

    private fun saveState(ctx: Context?) {
        val prefs = (ctx ?: context)?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) ?: return
        prefs.edit()
            .putString("address", currentAddress)
            .putString("name", currentName)
            .putInt("anc", currentAnc)
            .putBoolean("transparency_vocal_enhancement", currentTransparencyVocalEnhancement)
            .putString("firmware", currentFirmware)
            .putInt("eq_preset", currentEqPreset)
            .putBoolean("find_ringing", currentFindRinging)
            .putBoolean("game_mode", currentGameMode)
            .putBoolean("dual_connection", currentDualConnection)
            .putString("multi_devices_json", currentMultiDevicesJson)
            .putBoolean("wear_monitor", currentWearMonitor == true)
            .putBoolean("hearing_protection", currentHearingProtection == true)
            .putInt("left_battery", currentBattery.left?.battery ?: 0)
            .putBoolean("left_charging", currentBattery.left?.isCharging == true)
            .putBoolean("left_connected", currentBattery.left?.isConnected == true)
            .putInt("right_battery", currentBattery.right?.battery ?: 0)
            .putBoolean("right_charging", currentBattery.right?.isCharging == true)
            .putBoolean("right_connected", currentBattery.right?.isConnected == true)
            .putInt("case_battery", currentBattery.case?.battery ?: 0)
            .putBoolean("case_charging", currentBattery.case?.isCharging == true)
            .putBoolean("case_connected", currentBattery.case?.isConnected == true)
            .apply()
    }

    private fun loadState() {
        val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) ?: return
        val hasSavedBattery = prefs.getBoolean("left_connected", false) ||
            prefs.getBoolean("right_connected", false) ||
            prefs.getBoolean("case_connected", false)
        currentAddress = prefs.getString("address", currentAddress)
        currentName = prefs.getString("name", currentName)
        currentAnc = prefs.getInt("anc", currentAnc)
        currentTransparencyVocalEnhancement = prefs.getBoolean("transparency_vocal_enhancement", currentTransparencyVocalEnhancement)
        currentFirmware = prefs.getString("firmware", currentFirmware)
        currentEqPreset = prefs.getInt("eq_preset", currentEqPreset)
        currentFindRinging = prefs.getBoolean("find_ringing", currentFindRinging)
        currentGameMode = prefs.getBoolean("game_mode", currentGameMode)
        currentDualConnection = prefs.getBoolean("dual_connection", currentDualConnection)
        currentMultiDevicesJson = prefs.getString("multi_devices_json", currentMultiDevicesJson)
        currentMultiDevices = parseMultiDevicesJson(currentMultiDevicesJson)
        currentWearMonitor = if (prefs.contains("wear_monitor")) prefs.getBoolean("wear_monitor", false) else currentWearMonitor
        currentHearingProtection = if (prefs.contains("hearing_protection")) prefs.getBoolean("hearing_protection", false) else currentHearingProtection
        currentAddress?.let { knownManagedAddresses.add(it.uppercase()) }
        if (!hasSavedBattery && hasCurrentBattery()) return
        currentBattery = BatteryParams(
            left = PodParams(
                prefs.getInt("left_battery", currentBattery.left?.battery ?: 0),
                prefs.getBoolean("left_charging", currentBattery.left?.isCharging == true),
                prefs.getBoolean("left_connected", currentBattery.left?.isConnected == true),
                0
            ),
            right = PodParams(
                prefs.getInt("right_battery", currentBattery.right?.battery ?: 0),
                prefs.getBoolean("right_charging", currentBattery.right?.isCharging == true),
                prefs.getBoolean("right_connected", currentBattery.right?.isConnected == true),
                0
            ),
            case = PodParams(
                prefs.getInt("case_battery", currentBattery.case?.battery ?: 0),
                prefs.getBoolean("case_charging", currentBattery.case?.isCharging == true),
                prefs.getBoolean("case_connected", currentBattery.case?.isConnected == true),
                0
            )
        )
    }

    private fun hasCurrentBattery(): Boolean {
        return currentBattery.left?.isConnected == true ||
            currentBattery.right?.isConnected == true ||
            currentBattery.case?.isConnected == true
    }
}
