package dev.hypervivopods.panel.pods

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.SystemClock
import dev.hypervivopods.panel.hook.Log

/**
 * vivo/iQOO fast-pair 广播（Company ID 0x0837）解码结果。
 *
 * 广播里第一条 manufacturer specific data 的结构（与官方
 * `TwsParserAdvertise.parse` 的偏移完全一致，抓包实测确认）：
 *
 * ```
 * [0]      0x08        固定标记
 * [1]      0x01        固定标记
 * [2..7]   MAC         与 BR/EDR 地址相同，正序
 * [8]      state       状态位 (见 [lidClosed] / [inCase])
 * [9]      case        充电仓电量 %
 * [10]     left        左耳电量 %
 * [11]     right       右耳电量 %
 * ```
 *
 * 官方 `TwsFastPairDeviceBean.isBaseClosed()` 为
 * `(state & 4) != 0 || (state & 8) != 0`，实测抓到：
 * `0x13`(开盖/在仓) → `0x17`(合盖) → `0x03`(取出佩戴)，与官方判定一致。
 */
data class VivoAdv(
    val address: String,
    val state: Int,
    val caseLevel: Int,
    val leftLevel: Int,
    val rightLevel: Int,
) {
    /** 官方 isBaseClosed()：bit2 或 bit3 置位表示仓盖已合上。 */
    val lidClosed: Boolean
        get() = (state and 0x04) != 0 || (state and 0x08) != 0

    /** 官方实测 bit4 表示耳机仍在仓内。 */
    val inCase: Boolean
        get() = (state and 0x10) != 0
}

/** 纯解析层：把 ScanRecord 原始字节解成 [VivoAdv]。 */
object VivoAdvLid {
    /** vivo 的 Bluetooth SIG Company ID（抓包实测）。 */
    const val COMPANY_ID = 0x0837

    /** 一条完整的 vivo manufacturer data 至少需要 15 字节。 */
    private const val MIN_AD_LEN = 15

    fun parse(bytes: ByteArray?): VivoAdv? {
        if (bytes == null || bytes.size < 5) return null
        var i = 0
        while (i + 1 < bytes.size) {
            val len = bytes[i].toInt() and 0xFF
            if (len == 0) break
            val next = i + 1 + len
            if (next > bytes.size) break
            val type = bytes[i + 1].toInt() and 0xFF
            if (type == 0xFF && len >= MIN_AD_LEN) {
                val adv = decode(bytes, i + 2)
                if (adv != null) return adv
            }
            i = next
        }
        return null
    }

    private fun decode(bytes: ByteArray, companyAt: Int): VivoAdv? {
        val company = (bytes[companyAt].toInt() and 0xFF) or
            ((bytes[companyAt + 1].toInt() and 0xFF) shl 8)
        if (company != COMPANY_ID) return null
        // manufacturer data 载荷从 company id 之后开始。
        val payload = companyAt + 2
        val address = StringBuilder(17)
        var allZero = true
        for (k in 0 until 6) {
            val b = bytes[payload + 2 + k].toInt() and 0xFF
            if (b != 0) allZero = false
            if (k > 0) address.append(':')
            address.append(HEX[b shr 4]).append(HEX[b and 0x0F])
        }
        // 官方在某些机型上会额外发一条全 0 占位记录，忽略它。
        if (allZero) return null
        return VivoAdv(
            address = address.toString(),
            state = bytes[payload + 8].toInt() and 0xFF,
            caseLevel = bytes[payload + 9].toInt() and 0xFF,
            leftLevel = bytes[payload + 10].toInt() and 0xFF,
            rightLevel = bytes[payload + 11].toInt() and 0xFF,
        )
    }

    private val HEX = "0123456789ABCDEF".toCharArray()
}

/**
 * 常驻的 vivo 开盖监视器（跑在 `com.android.bluetooth` 进程，持有 BLUETOOTH_PRIVILEGED，
 * 无需运行时扫描权限）。
 *
 * GAIA 协议里没有开盖事件，原本靠"仓电上报的出现/消失"做代理信号，延迟 1-3 秒。
 * 这里改成直接解析耳机合盖/开盖时发出的 BLE 广播，开盖瞬间即可拿到状态位与三路电量，
 * 因而能在 RFCOMM 还在建链时就弹出卡片（接近 AirPods 的即时性）。
 *
 * 生命周期：连接到 vivo/iQOO 耳机时启动，地址作为 ScanFilter 交给控制器过滤，
 * 因此功耗远低于全量扫描；非 vivo 设备不启动。
 */
object VivoLidWatcher {
    private const val TAG = "HyperVivoPods-VivoLid"

    /**
     * 同一副耳机两次"开盖"之间的最小间隔，只用来吞掉同一动作连发的多帧广播抖动。
     *
     * 状态机本身已经用 [lastLidClosed] 做了边沿判定（必须"合盖 → 开盖"才算一次开盖），
     * 这里再压 8 秒毫无收益，反而会把用户连着做的下一次开盖整个吃掉，
     * 使卡片只能等 GAIA 仓电上报（实测 3 秒级）才出来。600ms 足够防抖。
     */
    private const val MIN_OPEN_INTERVAL_MS = 600L

    /** 充电仓合盖后通常停止广播；重新出现且间隔超过该值时，视为刚刚开盖。 */
    private const val LID_SILENCE_MS = 10_000L

    @Volatile
    private var running = false

    private var targetAddress: String = ""
    /** null = 还没见过状态；true = 上次见到合盖；false = 上次见到开盖。 */
    private var lastLidClosed: Boolean? = null
    private var lastOpenAtMs = 0L
    /** 上一次收到该耳机广播的时间，用于"合盖期间停止广播"的间隔判定。 */
    private var lastSeenAtMs = 0L

    private var scannerRef: android.bluetooth.le.BluetoothLeScanner? = null
    private var callbackRef: ScanCallback? = null

    /** 仓盖打开（判定为"刚刚打开"）。 */
    var onLidOpen: ((VivoAdv) -> Unit)? = null

    /** 仓盖合上。 */
    var onLidClose: ((VivoAdv) -> Unit)? = null

    fun start(address: String) {
        val normalized = address.uppercase()
        if (running && normalized == targetAddress) return
        stop()
        val adapter = runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull() ?: return
        if (!adapter.isEnabled) return
        val scanner = runCatching { adapter.bluetoothLeScanner }.getOrNull() ?: return

        targetAddress = normalized
        lastLidClosed = null

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = consume(result)

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { consume(it) }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "VIVO_LID_SCAN failed code=$errorCode")
                stop()
            }
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setReportDelay(0L)
            .build()

        // 优先按地址过滤：过滤在控制器侧完成，功耗与全量扫描不是一个量级。
        val filtered = runCatching {
            val filter = ScanFilter.Builder().setDeviceAddress(normalized).build()
            scanner.startScan(listOf(filter), settings, callback)
        }.isSuccess
        if (!filtered) {
            val ok = runCatching { scanner.startScan(null, settings, callback) }.isSuccess
            if (!ok) {
                Log.w(TAG, "VIVO_LID_SCAN start failed")
                return
            }
        }

        scannerRef = scanner
        callbackRef = callback
        running = true
        Log.i(TAG, "VIVO_LID_SCAN start target=$normalized filtered=$filtered")
    }

    /** 某副 vivo 耳机不再跟踪时调用。 */
    fun stop() {
        if (!running) {
            scannerRef = null
            callbackRef = null
            return
        }
        running = false
        runCatching { callbackRef?.let { scannerRef?.stopScan(it) } }
            .onFailure { Log.w(TAG, "VIVO_LID_SCAN stop failed", it) }
        scannerRef = null
        callbackRef = null
        lastLidClosed = null
        lastSeenAtMs = 0L
        Log.i(TAG, "VIVO_LID_SCAN stop")
    }

    fun isRunning(): Boolean = running

    private fun consume(result: ScanResult) {
        if (!running) return
        val adv = VivoAdvLid.parse(result.scanRecord?.bytes) ?: return
        if (targetAddress.isNotEmpty() && !adv.address.equals(targetAddress, ignoreCase = true)) return

        val closed = adv.lidClosed
        val previous = lastLidClosed
        val nowMs = SystemClock.elapsedRealtime()
        val silentMs = if (lastSeenAtMs == 0L) Long.MAX_VALUE else nowMs - lastSeenAtMs
        lastLidClosed = closed
        lastSeenAtMs = nowMs

        // 开盖的两种表现：
        // 1) 先收到合盖广播，再收到开盖广播（状态位直接跳变）；
        // 2) 合盖后充电仓停止广播，开盖时广播重新出现（间隔超过 LID_SILENCE_MS），
        //    且耳机仍在仓内（bit4）。若耳机已取出佩戴，bit4 为 0，不会误触发。
        val explicitOpen = previous == true && !closed
        val reappearedOpen = !closed && adv.inCase && silentMs >= LID_SILENCE_MS
        if (explicitOpen || reappearedOpen) {
            if (nowMs - lastOpenAtMs < MIN_OPEN_INTERVAL_MS) return
            lastOpenAtMs = nowMs
            Log.i(
                TAG,
                "VIVO_BLE_LID_OPEN state=0x${hex2(adv.state)} case=${adv.caseLevel} " +
                    "left=${adv.leftLevel} right=${adv.rightLevel} " +
                    "reason=${if (explicitOpen) "transition" else "reappear"} silentMs=$silentMs",
            )
            runCatching { onLidOpen?.invoke(adv) }
        } else if (previous == false && closed) {
            Log.i(TAG, "VIVO_BLE_LID_CLOSED state=0x${hex2(adv.state)}")
            runCatching { onLidClose?.invoke(adv) }
        }
    }

    private fun hex2(value: Int): String = "%02x".format(value and 0xFF)
}
