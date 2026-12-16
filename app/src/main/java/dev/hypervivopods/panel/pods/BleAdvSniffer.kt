package dev.hypervivopods.panel.pods

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import dev.hypervivopods.panel.hook.Log

/**
 * 调试工具：抓取 vivo/iQOO 耳机开盖瞬间的 BLE 广播。
 *
 * 开盖检测目前依赖 GAIA 仓电跳变（见 RfcommController 的 vivoLid 逻辑），延迟 1-3 秒。
 * 若要做到 AirPods 那种即时弹窗，需要直接解析耳机开盖时发出的 BLE 广播。本类跑在
 * `com.android.bluetooth` 进程内（持有 BLUETOOTH_PRIVILEGED），因此无需运行时扫描权限，
 * 通过 `chen.action.hypervivopods.ble_adv_sniff` 广播触发，扫描结果按 (地址, 载荷) 去重后
 * 以 `BLE_ADV` 前缀写入日志，供离线分析广播结构。
 *
 * 仅在需要抓包时触发，不随模块常驻运行。
 */
object BleAdvSniffer {
    private const val TAG = "HyperVivoPods-BleAdv"

    /** 单次抓包最多打印的广播条数，避免附近设备过多时刷爆日志。 */
    private const val MAX_LOGGED = 600

    private val handler = Handler(Looper.getMainLooper())

    /** 已打印过的 (address, payload) 组合，防止同一广播被重复打印。 */
    private val seen = ConcurrentHashMap<String, Long>()

    @Volatile
    private var running = false

    private var logged = 0
    private var scannerRef: android.bluetooth.le.BluetoothLeScanner? = null
    private var callbackRef: ScanCallback? = null

    fun start(durationMs: Long = 60_000L) {
        if (running) {
            Log.w(TAG, "BLE_SNIFF already running")
            return
        }
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null || !adapter.isEnabled) {
            Log.w(TAG, "BLE_SNIFF abort: adapter unavailable")
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            Log.w(TAG, "BLE_SNIFF abort: no LE scanner")
            return
        }

        seen.clear()
        logged = 0
        running = true
        Log.i(TAG, "BLE_SNIFF start durationMs=$durationMs")

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = report(result)

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { report(it) }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "BLE_SNIFF failed code=$errorCode")
                stop()
            }
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()

        runCatching {
            scanner.startScan(null, settings, callback)
            scannerRef = scanner
            callbackRef = callback
        }.onFailure {
            Log.e(TAG, "BLE_SNIFF start failed", it)
            running = false
            return
        }

        val token = this
        handler.postDelayed({ if (token.running) stop() }, durationMs)
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { callbackRef?.let { scannerRef?.stopScan(it) } }
            .onFailure { Log.w(TAG, "BLE_SNIFF stop failed", it) }
        scannerRef = null
        callbackRef = null
        Log.i(TAG, "BLE_SNIFF stop captured=$logged")
    }

    /** 扫描期间是否有正在进行的抓包（供状态查询使用）。 */
    fun isRunning(): Boolean = running

    private fun report(result: ScanResult) {
        if (!running) return
        val record = result.scanRecord
        val bytes = record?.bytes
        val address = runCatching { result.device?.address }.getOrNull() ?: "-"
        val name = record?.deviceName
            ?: runCatching { result.device?.name }.getOrNull()
        val hex = bytes?.joinToString("") { String.format("%02x", it.toInt() and 0xFF) } ?: "-"

        val key = "$address|$hex"
        if (seen.putIfAbsent(key, SystemClock.elapsedRealtime()) != null) return
        if (logged >= MAX_LOGGED) return
        logged++
        Log.i(
            TAG,
            "BLE_ADV addr=$address rssi=${result.rssi} name=${name ?: "-"} " +
                "len=${bytes?.size ?: 0} hex=$hex",
        )
    }
}
