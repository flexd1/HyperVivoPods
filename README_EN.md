<div align="center">

<img src="docs/icon.png" width="120" height="120" alt="HyperVivoPods Icon"/>

# HyperVivoPods

**System-level integration for vivo / iQOO true wireless earbuds on Xiaomi HyperOS**

[![Release](https://img.shields.io/badge/Release-v1.0.0-red?style=flat-square&logo=github)](https://github.com/flexd1/HyperVivoPods/releases)
[![Downloads](https://img.shields.io/github/downloads/flexd1/HyperVivoPods/total?style=flat-square)](https://github.com/flexd1/HyperVivoPods/releases)
[![Platform](https://img.shields.io/badge/Platform-Android%2015%2B-green?style=flat-square&logo=android)](https://android.com)
[![Framework](https://img.shields.io/badge/Framework-LSPosed-blueviolet?style=flat-square)](https://github.com/LSPosed/LSPosed)
[![ROM](https://img.shields.io/badge/ROM-HyperOS%203%2F4-orange?style=flat-square)](https://hyperos.mi.com)
[![License](https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square)](https://www.gnu.org/licenses/gpl-3.0.html)

**English** | **[简体中文](README.md)**

</div>

---

> **v1.0.0 — the first official release.** Forked into a standalone project with a brand-new icon and all-vivo adaptations.

HyperVivoPods is an LSPosed module that deeply integrates **vivo / iQOO TWS earbuds** into Xiaomi HyperOS, delivering a control experience on par with vivo's official earbuds app — in the system Bluetooth settings, Fusion Device Center, Super Island, focus notifications, and system popups.

The module talks to the earbuds through the reverse-engineered **GAIA over RFCOMM** private protocol of the official vivo app. It reads real battery levels, switches noise cancellation, switches **DeepX stereo effects**, manages dual-device connections and more without depending on the official app. Support is built in for 40+ vivo / iQOO models; unlisted models fall back to a generic full-featured profile.

> This project targets **vivo / iQOO true wireless earbuds only**. It does not handle OPPO's LE Audio / LC3 chain.

## 📷 Screenshots

<table>
  <tr>
    <td align="center"><b>Module home</b><br/><img src="docs/screenshots/02_module.png" width="200" alt="Module home"/></td>
    <td align="center"><b>Earbud details</b><br/><img src="docs/screenshots/01_home.png" width="200" alt="Earbud details"/></td>
    <td align="center"><b>Features &amp; multi-device</b><br/><img src="docs/screenshots/03_features.png" width="200" alt="Features and multi-device"/></td>
  </tr>
  <tr>
    <td align="center"><b>Connection popup</b><br/><img src="docs/screenshots/04_popup.png" width="200" alt="Connection popup"/></td>
    <td align="center"><b>Battery Super Island</b><br/><img src="docs/screenshots/05_island.png" width="200" alt="Battery Super Island"/></td>
    <td align="center"><b>Fusion Device Center</b><br/><img src="docs/screenshots/06_fusion_center.png" width="200" alt="Fusion Device Center"/></td>
  </tr>
</table>

*Captured on a REDMI K90 Pro Max (HyperOS 4 / Android 17) with vivo TWS Air3 Pro.*

## ✨ Features

### 🎧 Earbud control

- **Noise cancellation** — switch between Off / Noise Cancellation / Transparency, synced to the system settings page so invalid levels are never shown
- **DeepX stereo effects** — sound presets named after the official vivo app (GAIA `0x0118`), with options filtered by model capability
- **Game mode** — low-latency toggle with optional auto-enable on connection
- **Battery display** — real levels for the left earbud, right earbud and case, including charging state; pushed to system settings and Fusion Device Center
- **Gesture control** — double tap, triple tap, long press, swipe volume and call touch, with options filtered by model capability
- **Find earbuds** — trigger the earbuds' find-me ring
- **Wear detection** — in-ear / out-of-ear state
- **Hearing protection** — hearing protection toggle
- **Dual-device management** — a horizontal card strip matching the official app: view paired devices, switch connections and remove devices (phone / tablet / computer icons based on Bluetooth COD)
- **Device info** — model, firmware version, serial number and MAC address
- **Bluetooth audio parameters** — A2DP sample rate / bit depth readout

### 🏝️ HyperOS integration

- **Super Island** — a battery island shown on connection, in-ear detection or charging; tap to expand all three levels, with an on-connect switch and duration setting
- **Focus notification** — an earbud focus notification shown on connection or in-ear detection, with customizable quick actions and an on-connect switch
- **System settings integration** — injects real vivo data into the stock Bluetooth earbud settings page and adds vivo-specific switches: DeepX stereo effects, find earbuds, game mode, dual-device connection, wear detection and hearing protection
- **Firmware update entry** — the firmware entry in system settings opens the official vivo app's device detail page
- **Fusion Device Center** — game mode card, spatial audio (on supported models) and earbud artwork integration
- **Quick popup** — a floating popup from the notification or Control Center earbud card, with customizable background, blur, glass effect and a bottom quick-action area (game mode / spatial audio)
- **Device interconnection spoofing** — masquerade as a supported Xiaomi earbud model to unlock system capabilities, with extendable spoofed capability bits and a master toggle
- **Status bar headset icon** — fixes newer HyperOS builds hiding the wireless headset icon

### 🔧 Module settings

- **Theme / wallpaper / blur effects** — customize the appearance
- **Fit test / hearing profile** — calibration and hearing tools on supported models
- **Multiple languages** — Simplified Chinese / English / follow system
- **Debug options** — popups, Super Island, focus notification and RFCOMM debug entries
- **Quick scope restart** — one-tap restart of selected scopes from the app

## 📋 Requirements

- A Xiaomi / Redmi device running **HyperOS** (Android 15+, API 35+); Super Island requires HyperOS 3 / 4
- **LSPosed**, API version ≥ 101 (with Xposed API support installed)
- A pair of **vivo / iQOO TWS earbuds** (communicating over the GAIA over RFCOMM protocol)

## 🚀 Usage

1. Install the module APK.
2. Enable **HyperVivoPods** in LSPosed and select the following scopes:

   | Scope | Purpose |
   | --- | --- |
   | `com.android.bluetooth` | Protocol, audio policy, status bar icon |
   | `com.android.settings` | System Bluetooth settings integration |
   | `com.xiaomi.bluetooth` | Super Island, focus notification, popup |
   | `com.milink.service` | Fusion Device Center |

3. Use the one-tap restart in the app, or manually restart the scopes / reboot.
4. Connect your vivo / iQOO earbuds over Bluetooth and confirm the module status reads "Active" on the app home page.
5. Grant notification permission, otherwise focus notifications and the Super Island will not appear.

> **Note**: after changing "Device interconnection" spoofing parameters, restart the relevant scope for changes to take effect.

## 🔨 Build from source

- JDK 22
- Android SDK (compileSdk 37)

```bash
./gradlew assembleDebug
```

The output is at `app/build/outputs/apk/debug/app-debug.apk`. Release builds require signing keys to be configured.

## 🙏 Credits

- [HyperPods](https://github.com/Art-Chen/HyperPods) by Art_Chen — original project; this project builds on its codebase (GPL-3.0)
- [Miuix](https://github.com/compose-miuix-ui/miuix) — HyperOS-style Compose Multiplatform UI library used by the app (Apache-2.0)
- [HyperIsland](https://github.com/1812z/HyperIsland) by 1812z — reference for the liquid-glass / blur UI components; some UI components are adapted from it (GPL-3.0)

## 📄 License

This project is licensed under **GPL-3.0**.
