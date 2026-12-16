package dev.hypervivopods.panel.hook

import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.RequiresApi
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import dev.hypervivopods.panel.config.A2dpPreferences
import dev.hypervivopods.panel.config.ConfigManager
import dev.hypervivopods.panel.hook.milink.MiLinkServiceHook
import dev.hypervivopods.panel.hook.settings.SettingsEarphoneArtworkHook

class HookEntry : XposedModule() {
    private val TAG = "HyperVivoPods-HookEntry"
    private val configListeners = mutableListOf<SharedPreferences.OnSharedPreferenceChangeListener>()

    @RequiresApi(Build.VERSION_CODES.Q)
    override fun onPackageLoaded(param: PackageLoadedParam) {
        if (!param.isFirstPackage) return

        when (param.packageName) {
            "com.android.bluetooth" -> {
                loadHook(HeadsetStateDispatcher, param.defaultClassLoader, param.packageName)
                loadHook(BluetoothUpstreamHeadsetHook(), param.defaultClassLoader, param.packageName)
                loadHook(ForceStatusBarHeadsetIconGuard, param.defaultClassLoader, param.packageName)
                runCatching {
                    A2dpSampleRateHook(getRemotePreferences(A2dpPreferences.PREFS_NAME)).apply {
                        module = this@HookEntry
                        appClassLoader = param.defaultClassLoader
                        onHook()
                    }
                }.onFailure { Log.w(TAG, "A2DP sample rate hook unavailable", it) }
            }
            // 系统耳机设置页（MiuiHeadsetActivity）：注入 vivo 的真实电量/降噪数据，把降噪档位
            // 收敛到 vivo 支持的集合，避免显示无效功能。
            "com.android.settings" -> {
                loadHook(SettingsHeadsetHook, param.defaultClassLoader, param.packageName)
                loadHook(SettingsEarphoneArtworkHook, param.defaultClassLoader, param.packageName)
            }
            "com.milink.service" -> {
                ConfigManager.init(getRemotePreferences(ConfigManager.PREFS_NAME))
                if (ConfigManager.milinkEnabled()) {
                    loadHook(MiLinkServiceHook, param.defaultClassLoader, param.packageName)
                } else {
                    Log.d(TAG, "MiLink hook skipped: disabled by config")
                }
            }
            "com.xiaomi.bluetooth" -> {
                loadHook(MiBluetoothToastHook, param.defaultClassLoader, param.packageName)
                loadHook(BluetoothUpstreamHeadsetHook(), param.defaultClassLoader, param.packageName)
                // 新版 HyperOS 的 HeadsetIconShowManager 在该进程内隐藏 wireless_headset 图标。
                loadHook(ForceStatusBarHeadsetIconGuard, param.defaultClassLoader, param.packageName)
            }
        }
    }

    private fun loadHook(hook: HookContext, classLoader: ClassLoader, packageName: String) {
        Log.module = this
        hook.module = this
        hook.appClassLoader = classLoader
        hook.packageName = packageName
        hook.prefs = getRemotePreferences("hypervivopods_settings")
        Log.d(TAG, "loadHook package=$packageName hook=${hook.javaClass.simpleName}")
        ConfigManager.init(hook.prefs)
        val configListener = SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, key ->
            if (key == ConfigManager.PREF_KEY_CONFIG_JSON) {
                ConfigManager.refreshFromPrefs(sharedPreferences)
            }
        }
        configListeners.add(configListener)
        hook.prefs.registerOnSharedPreferenceChangeListener(configListener)
        hook.onHook()
    }
}
