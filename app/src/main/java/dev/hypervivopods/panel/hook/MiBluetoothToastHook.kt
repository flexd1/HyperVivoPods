package dev.hypervivopods.panel.hook

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import com.xzakota.hyper.notification.focus.FocusNotification
import dev.hypervivopods.panel.artwork.PodImageLoader
import dev.hypervivopods.panel.utils.SystemApisUtils
import dev.hypervivopods.panel.utils.SystemApisUtils.cancelAsUser
import dev.hypervivopods.panel.utils.SystemApisUtils.notifyAsUser
import dev.hypervivopods.panel.config.ConfigManager
import dev.hypervivopods.panel.utils.miuiStrongToast.data.BatteryParams
import dev.hypervivopods.panel.utils.miuiStrongToast.data.HyperVivoPodsAction
import dev.hypervivopods.panel.utils.miuiStrongToast.data.PodParams
import dev.hypervivopods.panel.R
import dev.hypervivopods.panel.pods.RfcommController
import dev.hypervivopods.panel.pods.WearState
import dev.hypervivopods.panel.pods.detectDeviceCapabilities

@SuppressLint("MissingPermission")
object MiBluetoothToastHook : HookContext() {

    // ANC 模式本地缓存，用于循环切换和状态同步（1=关 2=降噪 3=通透 4=自适应）
    // 通过接收 ACTION_PODS_ANC_CHANGED 广播与 RfcommController 保持同步
    private var localAncMode = 1
    private var notificationReceiverRegistered = false
    // SystemUI 的 FocusNotifPreHandler 按通知 key 记录最大 sequence，只接受严格递增的更新；
    // 若用进程内自增（重启后从 1 开始），会遇到系统记住的旧值而被 filterOut，故用时间戳起步。
    private var podUpdateSequence = System.currentTimeMillis()

    override fun onHook() {

        fun deleteIntent(context: Context, bluetoothDevice: BluetoothDevice): PendingIntent? {
            val intent = Intent("com.android.bluetooth.headset.notification.cancle")
            intent.putExtra("android.bluetooth.device.extra.DEVICE", bluetoothDevice)
            return PendingIntent.getBroadcast(context, 0, intent, 201326592)
        }

        @SuppressLint("WrongConstant")
        fun createPodsNotification(
            bluetoothDevice: BluetoothDevice,
            context: Context,
            batteryParams: BatteryParams,
            showQuickActions: Boolean,
            forceShow: Boolean = false,
        ) {
            val miheadset_notification_Box = context.resources.getIdentifier("miheadset_notification_Box", "string", "com.xiaomi.bluetooth")
            val miheadset_notification_LeftEar = context.resources.getIdentifier("miheadset_notification_LeftEar", "string", "com.xiaomi.bluetooth")
            val miheadset_notification_RightEar = context.resources.getIdentifier("miheadset_notification_RightEar", "string", "com.xiaomi.bluetooth")
            val miheadset_notification_Disconnect = context.resources.getIdentifier("miheadset_notification_Disconnect", "string", "com.xiaomi.bluetooth")
            val system_notification_accent_color = context.resources.getIdentifier("system_notification_accent_color", "color", "android")
            try {
                val address: String = bluetoothDevice.address
                var alias: String? = bluetoothDevice.alias
                if (alias?.isEmpty() == true) {
                    alias = bluetoothDevice.name
                }

                val caseBattStr = if (batteryParams.case != null && batteryParams.case!!.isConnected)
                    "${context.resources.getString(miheadset_notification_Box)}${batteryParams.case!!.battery}%" +
                            "${if (batteryParams.case!!.isCharging) "⚡ " else " "}\n"
                else ""
                val leftEar = if (batteryParams.left != null && batteryParams.left!!.isConnected)
                    "${context.resources.getString(miheadset_notification_LeftEar)}${batteryParams.left!!.battery}%" +
                        (if (batteryParams.left!!.isCharging) "⚡" else "")
                else ""
                val leftToRight = if (batteryParams.left?.isConnected == true && batteryParams.right?.isConnected == true) " " else ""
                val rightEar = if (batteryParams.right != null && batteryParams.right!!.isConnected)
                    "$leftToRight${context.resources.getString(miheadset_notification_RightEar)}${batteryParams.right!!.battery}%" +
                        (if (batteryParams.right!!.isCharging) "⚡ " else " ")
                else ""

                val contentText: String = caseBattStr + leftEar + rightEar
                val notificationManager = context.getSystemService("notification") as NotificationManager
                notificationManager.createNotificationChannel(
                    NotificationChannel(
                        "BTHeadset$address",
                        alias,
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        setSound(null, null)
                        setAllowBubbles(true)
                    }
                )
                val bundle = Bundle()
                bundle.putParcelable("Device", bluetoothDevice)
                val disconnectIntent = Intent("com.android.bluetooth.headset.notification").apply {
                    putExtra("btData", bundle)
                    putExtra("disconnect", "1")
                    setIdentifier("BTHeadset$address")
                }
                val moduleContext = context.createPackageContext(
                    "dev.hypervivopods.panel", Context.CONTEXT_IGNORE_SECURITY
                )
                val headsetBitmap = PodImageLoader.loadBoxBitmap(context, prefs, address)
                    ?: BitmapFactory.decodeResource(moduleContext.resources, R.drawable.img_box)
                if (headsetBitmap == null) {
                    Log.e("HyperVivoPods", "createPodsNotification: headset bitmap null")
                    return
                }
                val headsetIcon = Icon.createWithBitmap(headsetBitmap)
                val pendingIntent = PendingIntent.getActivity(
                    context,
                    0,
                    Intent("chen.action.hypervivopods.show_pods_ui").apply {
                        setClassName("dev.hypervivopods.panel", "dev.hypervivopods.panel.PopupActivity")
                        putExtra("android.bluetooth.device.extra.DEVICE", bluetoothDevice)
                        putExtra("bluetoothaddress", bluetoothDevice.address)
                        putExtra("device_name", alias)
                    },
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val focusExtras = FocusNotification.buildV3 {
                    val logo = createPicture("key_headset", headsetIcon)
                    // SystemUI 每次收到 enableFloat=true 的焦点通知更新都会重新弹浮卡；
                    // vivo 耳机每 30 秒推送一次 0x0207 电量，周期刷新必须关掉浮动，
                    // 只有连接/入耳/调试这类主动展示（forceShow）才允许弹出。
                    enableFloat = forceShow
                    islandFirstFloat = forceShow
                    ticker = alias ?: ""
                    updatable = true
                    sequence = ++podUpdateSequence
                    if (forceShow) reopen = "reopen"

                    iconTextInfo {
                        animIconInfo {
                            type = 0
                            src = logo
                        }
                        title = alias ?: ""
                        content = contentText
                    }

                    // 原始超级岛样式：左侧耳机图，右侧耳机名 + 电量。
                    // 不要再往这里塞 actions 图标按钮，会挤压标题文案并把胶囊撑坏。
                    island {
                        islandProperty = 1
                        bigIslandArea {
                            imageTextInfoLeft {
                                type = 1
                                picInfo {
                                    type = 1
                                    pic = logo
                                }
                            }
                            imageTextInfoRight {
                                type = 2
                                textInfo {
                                    title = alias ?: ""
                                    content = contentText
                                }
                            }
                        }
                    }

                    if (showQuickActions) {
                        val deviceLabel = alias ?: bluetoothDevice.name ?: ""
                        val ancCycleIntent = Intent(HyperVivoPodsAction.ACTION_CYCLE_ANC).apply {
                            setPackage("com.android.bluetooth")
                            setIdentifier("BTHeadset$address")
                            putExtra("device_name", deviceLabel)
                            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                        }
                        val ancLabel = moduleContext.getString(R.string.cycle_anc)
                        val disconnectLabel = moduleContext.getString(R.string.notification_btn_disconnect)
                        val ancAction = Notification.Action.Builder(
                            Icon.createWithResource(context, android.R.drawable.ic_lock_silent_mode),
                            ancLabel,
                            PendingIntent.getBroadcast(context, 1, ancCycleIntent, 201326592)
                        ).build()
                        val disconnectAction = Notification.Action.Builder(
                            Icon.createWithResource(context, android.R.drawable.ic_delete),
                            disconnectLabel,
                            PendingIntent.getBroadcast(context, 2, disconnectIntent, 201326592)
                        ).build()
                        // 保留原始的两个快捷按钮：切换降噪、断开连接
                        textButton {
                            addActionInfo {
                                action = createAction("key_anc_cycle", ancAction)
                                actionTitle = ancLabel
                            }
                            addActionInfo {
                                action = createAction("key_disconnect", disconnectAction)
                                actionTitle = disconnectLabel
                            }
                        }
                    }
                }
                // AOD 息屏显示：左右耳电量拼合后注入 aodTitle
                if (focusExtras != null) {
                    val aodParts = mutableListOf<String>()
                    if (batteryParams.left?.isConnected == true)
                        aodParts.add("L ${batteryParams.left!!.battery}%")
                    if (batteryParams.right?.isConnected == true)
                        aodParts.add("R ${batteryParams.right!!.battery}%")
                    val aodTitle = aodParts.joinToString(" | ")
                    try {
                        val json = org.json.JSONObject(focusExtras.getString("miui.focus.param") ?: "{}")
                        val pv2 = json.optJSONObject("param_v2") ?: org.json.JSONObject()
                        pv2.put("aodTitle", aodTitle)
                        pv2.put("aodPic", "key_headset")
                        json.put("param_v2", pv2)
                        focusExtras.putString("miui.focus.param", json.toString())
                    } catch (_: Exception) {}
                }
                notificationManager.notify(
                    "BTHeadset$address",
                    10003,
                    Notification.Builder(context, "BTHeadset$address")
                        .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                        .setWhen(0L)
                        .setTicker(alias)
                        .setDefaults(-1)
                        .setContentTitle(alias)
                        .setContentText(contentText)
                        .setContentIntent(pendingIntent)
                        .setDeleteIntent(deleteIntent(context, bluetoothDevice))
                        .setColor(context.getColor(system_notification_accent_color))
                        .apply {
                            if (showQuickActions) {
                                addAction(Notification.Action(
                                    285737079,
                                    context.resources.getString(miheadset_notification_Disconnect),
                                    PendingIntent.getBroadcast(context, 0, disconnectIntent, 201326592),
                                ))
                            }
                            focusExtras?.let { addExtras(it) }
                        }
                        .setVisibility(Notification.VISIBILITY_PUBLIC)
                        .build()
                )
            } catch (e: Exception) {
                Log.e("HyperVivoPods", "Failed to create Pod Notification", e)
            }
        }

        fun cancelNotification(bluetoothDevice: BluetoothDevice, context: Context) {
            try {
                val address = bluetoothDevice.address
                if (address.isNotEmpty()) {
                    val notificationManager = context.getSystemService("notification") as NotificationManager
                    notificationManager.cancel("BTHeadset$address", 10003)
                }
            } catch (e: Exception) {
                Log.e("HyperVivoPods", "Failed to cancel Pod Notification!", e)
            }
        }

        fun registerNotificationReceiver(context: Context) {
            if (notificationReceiverRegistered) return
            var lastNotification: Pair<BluetoothDevice, BatteryParams>? = null
            var lastQuickActions = ConfigManager.current().focusNotificationQuickActions
            var lastWearLeft: WearState? = null
            var lastWearRight: WearState? = null
            var lastIslandShownAtMs = 0L
            val batteryIsland = ConnectionBatteryIslandState()

            fun deviceName(device: BluetoothDevice): String? = runCatching {
                device.alias?.takeIf { it.isNotBlank() } ?: device.name
            }.getOrNull()

            fun showBatteryIsland(update: ConnectionBatteryIslandState.DisplayUpdate, address: String, name: String?) {
                if (!update.battery.hasReadings) {
                    batteryIsland.hide()
                    ConnectionBatteryIsland.cancel(context)
                    return
                }
                if (ConnectionBatteryIsland.show(context, prefs, update, address, name)) {
                    batteryIsland.onShown(update)
                }
            }

            fun cancelBatteryIslandOnDisconnect(address: String) {
                if (batteryIsland.shouldCancelOnDisconnect(address)) {
                    ConnectionBatteryIsland.cancel(context)
                }
            }

            fun syntheticBattery(): BatteryParams = BatteryParams(
                left = PodParams(battery = 82, isCharging = false, isConnected = true, rawStatus = 0),
                right = PodParams(battery = 78, isCharging = false, isConnected = true, rawStatus = 0),
                case = PodParams(battery = 65, isCharging = false, isConnected = true, rawStatus = 0),
            )

            // 按「新开一次岛窗口」展示超级岛：电量岛重新计时，焦点通知重新弹出并带耳机菜单。
            fun showPodsIsland(
                device: BluetoothDevice,
                battery: BatteryParams,
                batteryIslandEnabled: Boolean,
                focusEnabled: Boolean,
            ) {
                val config = ConfigManager.current()
                val nowMs = SystemClock.elapsedRealtime()
                if (batteryIslandEnabled) {
                    val update = batteryIsland.onBatteryReport(
                        deviceAddress = device.address,
                        battery = battery,
                        onConnection = true,
                        partialReport = false,
                        enabled = true,
                        nowMs = nowMs,
                        durationMs = config.temporaryBatteryIslandDurationSeconds * 1_000L,
                        showOnConnection = true,
                    )
                    if (update != null) showBatteryIsland(update, device.address, deviceName(device))
                }
                if (focusEnabled) {
                    lastNotification = device to battery
                    lastQuickActions = config.focusNotificationQuickActions
                    createPodsNotification(device, context, battery, lastQuickActions, forceShow = true)
                }
                lastIslandShownAtMs = nowMs
            }

            val broadcastReceiver = object : BroadcastReceiver() {
                        override fun onReceive(p0: Context?, p1: Intent?) {
                            if (p1?.action == "chen.action.hypervivopods.updatepodsnotification") {
                                val batteryParams = p1.getParcelableExtra("batteryParams", BatteryParams::class.java) ?: return
                                val device = p1.getParcelableExtra("device", BluetoothDevice::class.java) ?: return
                                val config = ConfigManager.current()
                                val address = device.address
                                val update = batteryIsland.onBatteryReport(
                                    deviceAddress = address,
                                    battery = batteryParams,
                                    onConnection = p1.getBooleanExtra(HyperVivoPodsAction.EXTRA_BATTERY_ISLAND_ON_CONNECTION, false),
                                    partialReport = p1.getBooleanExtra(HyperVivoPodsAction.EXTRA_PARTIAL_BATTERY_REPORT, false),
                                    enabled = config.showConnectionBatteryIsland,
                                    nowMs = SystemClock.elapsedRealtime(),
                                    durationMs = config.temporaryBatteryIslandDurationSeconds * 1_000L,
                                    showOnConnection = config.showIslandOnConnect,
                                )
                                if (update != null) showBatteryIsland(update, address, deviceName(device))
                                if (!config.focusNotification) {
                                    cancelNotification(device, context)
                                    lastNotification = null
                                    return
                                }
                                lastNotification = device to batteryParams
                                lastQuickActions = config.focusNotificationQuickActions
                                val onConnection = p1.getBooleanExtra(
                                    HyperVivoPodsAction.EXTRA_BATTERY_ISLAND_ON_CONNECTION, false,
                                )
                                if (onConnection) {
                                    lastWearLeft = null
                                    lastWearRight = null
                                    // 只有连接这样真正“新开一次岛”的事件才重置入耳冷却时间，
                                    // 周期性的电量刷新不能刷新它，否则入耳触发会被 1.2s 冷却误伤。
                                    lastIslandShownAtMs = SystemClock.elapsedRealtime()
                                }
                                // 连接（含开盖重连）且开启了「连接时自动显示」才弹焦点浮卡；每 30s 的周期电量上报只静默更新内容。
                                createPodsNotification(
                                    device,
                                    context,
                                    batteryParams,
                                    lastQuickActions,
                                    forceShow = onConnection && config.showFocusOnConnect,
                                )
                            } else if (p1?.action == HyperVivoPodsAction.ACTION_PODS_WEAR_STATUS_CHANGED) {
                                val address = p1.getStringExtra("address") ?: return
                                val nowMs = SystemClock.elapsedRealtime()
                                if (p1.getBooleanExtra(HyperVivoPodsAction.EXTRA_CASE_BATTERY_UNAVAILABLE, false)) {
                                    val update = batteryIsland.onCaseUnavailable(
                                        address, ConfigManager.showConnectionBatteryIsland(), nowMs,
                                    )
                                    if (update != null) showBatteryIsland(update, address, p1.getStringExtra("device_name"))
                                }
                                val left = WearState.fromValue(p1.getIntExtra("left_wear_status", -1))
                                val right = WearState.fromValue(p1.getIntExtra("right_wear_status", -1))
                                Log.i("HyperVivoPods", "wear status left=$left right=$right prevLeft=$lastWearLeft prevRight=$lastWearRight")
                                val wasKnown = lastWearLeft != null && lastWearRight != null
                                val wasWorn = lastWearLeft == WearState.WEARING || lastWearRight == WearState.WEARING
                                if (left != null) lastWearLeft = left
                                if (right != null) lastWearRight = right
                                val nowWorn = left == WearState.WEARING || right == WearState.WEARING
                                val becameWorn = wasKnown && !wasWorn && nowWorn
                                val config = ConfigManager.current()
                                val wantIsland = config.showIslandWhenInEar
                                val wantFocus = config.showFocusWhenInEar && config.focusNotification
                                if (becameWorn && (wantIsland || wantFocus) && nowMs - lastIslandShownAtMs >= 1_200L) {
                                    val device = lastNotification?.first ?: runCatching {
                                        BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(address)
                                    }.getOrNull()
                                    if (device != null) {
                                        Log.i("HyperVivoPods", "in-ear detected, show island=$wantIsland focus=$wantFocus address=$address")
                                        showPodsIsland(
                                            device = device,
                                            battery = lastNotification?.second ?: syntheticBattery(),
                                            batteryIslandEnabled = wantIsland && config.showConnectionBatteryIsland,
                                            focusEnabled = wantFocus,
                                        )
                                    }
                                }
                            } else if (p1?.action == HyperVivoPodsAction.ACTION_DEBUG_SHOW_ISLAND) {
                                val config = ConfigManager.refreshFromPrefs(prefs)
                                val device = p1.getParcelableExtra("device", BluetoothDevice::class.java)
                                    ?: lastNotification?.first
                                    ?: p1.getStringExtra("address")?.let { addr ->
                                        runCatching { BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(addr) }.getOrNull()
                                    }
                                    ?: return
                                val battery = p1.getParcelableExtra("batteryParams", BatteryParams::class.java)
                                    ?: lastNotification?.second
                                    ?: syntheticBattery()
                                Log.i("HyperVivoPods", "debug show island address=${device.address} focus=false")
                                // 调试超级岛只管岛：只发电量岛（10086），不再顺手发焦点通知（10003），
                                // 否则焦点通知浮卡也会跟着弹出来，和「显示焦点通知」的调试撞在一起。
                                showPodsIsland(device, battery, batteryIslandEnabled = true, focusEnabled = false)
                            } else if (p1?.action == HyperVivoPodsAction.ACTION_DEBUG_SHOW_FOCUS_NOTIFICATION) {
                                val config = ConfigManager.refreshFromPrefs(prefs)
                                val device = p1.getParcelableExtra("device", BluetoothDevice::class.java)
                                    ?: lastNotification?.first
                                    ?: p1.getStringExtra("address")?.let { addr ->
                                        runCatching { BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(addr) }.getOrNull()
                                    }
                                    ?: return
                                val battery = p1.getParcelableExtra("batteryParams", BatteryParams::class.java)
                                    ?: lastNotification?.second
                                    ?: syntheticBattery()
                                Log.i("HyperVivoPods", "debug show focus notification address=${device.address}")
                                lastNotification = device to battery
                                lastQuickActions = config.focusNotificationQuickActions
                                createPodsNotification(device, context, battery, lastQuickActions, forceShow = true)
                                lastIslandShownAtMs = SystemClock.elapsedRealtime()
                            } else if (p1?.action == HyperVivoPodsAction.ACTION_CONFIG_CHANGED) {
                                val config = ConfigManager.refreshFromPrefs(prefs)
                                if (!config.showConnectionBatteryIsland) {
                                    batteryIsland.hide()
                                    ConnectionBatteryIsland.cancel(context)
                                }
                                if (!config.focusNotification) {
                                    lastNotification?.first?.let { cancelNotification(it, context) }
                                    lastNotification = null
                                }
                                if (config.focusNotification && lastQuickActions != config.focusNotificationQuickActions) {
                                    lastQuickActions = config.focusNotificationQuickActions
                                    lastNotification?.let { (device, batteryParams) ->
                                        createPodsNotification(device, context, batteryParams, lastQuickActions)
                                    }
                                }
                            } else if (p1?.action == "chen.action.hypervivopods.cancelpodsnotification") {
                                val device = p1.getParcelableExtra("device", BluetoothDevice::class.java) ?: return
                                cancelBatteryIslandOnDisconnect(device.address)
                                cancelNotification(device, context)
                                if (lastNotification?.first == device) lastNotification = null
                            } else if (p1?.action == HyperVivoPodsAction.ACTION_PODS_DISCONNECTED) {
                                val address = p1.getStringExtra("address") ?: return
                                cancelBatteryIslandOnDisconnect(address)
                                lastWearLeft = null
                                lastWearRight = null
                            } else if (p1?.action == BluetoothDevice.ACTION_ACL_DISCONNECTED) {
                                val transport = p1.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO)
                                // RFCOMM uses BR/EDR. LE Audio members can disconnect independently.
                                if (transport == BluetoothDevice.TRANSPORT_LE) return
                                val device = p1.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
                                cancelBatteryIslandOnDisconnect(device.address)
                            } else if (p1?.action == HyperVivoPodsAction.ACTION_PODS_ANC_CHANGED) {
                                // 同步耳机实际 ANC 状态到本地缓存，确保下次循环切换时状态准确
                                localAncMode = p1.getIntExtra("status", 1)
                            } else if (p1?.action == HyperVivoPodsAction.ACTION_CYCLE_ANC) {
                                val snapshot = runCatching { RfcommController.currentStatusSnapshot() }.getOrNull()
                                val capabilities = detectDeviceCapabilities(
                                    context = p0,
                                    deviceName = snapshot?.deviceName
                                        ?: p1.getStringExtra("device_name").orEmpty(),
                                    productId = snapshot?.productId,
                                )
                                val cycle = if (capabilities.adaptiveSupported) {
                                    listOf(2, 4, 3, 1)
                                } else {
                                    listOf(2, 3, 1)
                                }
                                val currentIndex = cycle.indexOf(if (localAncMode in 5..8) 2 else localAncMode)
                                localAncMode = cycle[(currentIndex + 1).floorMod(cycle.size)]
                                Intent(HyperVivoPodsAction.ACTION_ANC_SELECT).apply {
                                    putExtra("status", localAncMode)
                                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                                    p0?.sendBroadcast(this)
                                }
                            }
                        }
                    }

            val intentFilter = IntentFilter("chen.action.hypervivopods.updatepodsnotification")
            intentFilter.addAction("chen.action.hypervivopods.cancelpodsnotification")
            intentFilter.addAction(HyperVivoPodsAction.ACTION_CONFIG_CHANGED)
            intentFilter.addAction(HyperVivoPodsAction.ACTION_CYCLE_ANC)
            intentFilter.addAction(HyperVivoPodsAction.ACTION_PODS_CONNECTED)
            intentFilter.addAction(HyperVivoPodsAction.ACTION_PODS_DISCONNECTED)
            intentFilter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            intentFilter.addAction(HyperVivoPodsAction.ACTION_PODS_WEAR_STATUS_CHANGED)
            intentFilter.addAction(HyperVivoPodsAction.ACTION_PODS_ANC_CHANGED)
            intentFilter.addAction(HyperVivoPodsAction.ACTION_DEBUG_SHOW_ISLAND)
            intentFilter.addAction(HyperVivoPodsAction.ACTION_DEBUG_SHOW_FOCUS_NOTIFICATION)
            context.registerReceiver(broadcastReceiver, intentFilter, Context.RECEIVER_EXPORTED)
            notificationReceiverRegistered = true
            context.sendBroadcast(Intent(HyperVivoPodsAction.ACTION_REFRESH_STATUS).apply {
                setPackage("com.android.bluetooth")
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }

        fun hookNotificationConstructor(vararg parameterTypes: Class<*>) {
            runCatching {
                hookConstructorAfter(
                    findConstructor(
                        "com.android.bluetooth.ble.app.MiuiBluetoothNotification",
                        *parameterTypes,
                    )
                ) {
                    val context = args.filterIsInstance<Context>().firstOrNull()
                        ?: runCatching { getObjectField(instance, "mContext") as? Context }.getOrNull()
                        ?: return@hookConstructorAfter
                    registerNotificationReceiver(context)
                }
            }.onFailure {
                Log.d("HyperVivoPods", "MiuiBluetoothNotification constructor unavailable: ${parameterTypes.joinToString { type -> type.name }}")
            }
        }

        hookNotificationConstructor(Context::class.java, Looper::class.java)
        runCatching {
            hookNotificationConstructor(
                Looper::class.java,
                findClass("com.android.bluetooth.ble.app.headset.BluetoothHeadsetService"),
            )
        }
    }

    private fun Int.floorMod(divisor: Int): Int = ((this % divisor) + divisor) % divisor

}
