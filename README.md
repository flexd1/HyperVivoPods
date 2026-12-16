<div align="center">

<img src="docs/icon.png" width="120" height="120" alt="HyperVivoPods Icon"/>

# HyperVivoPods

**让 vivo / iQOO 真无线耳机获得小米 HyperOS 的系统级体验**

[![Release](https://img.shields.io/badge/Release-v1.0.0-red?style=flat-square&logo=github)](https://github.com/flexd1/HyperVivoPods/releases)
[![Downloads](https://img.shields.io/github/downloads/flexd1/HyperVivoPods/total?style=flat-square)](https://github.com/flexd1/HyperVivoPods/releases)
[![Platform](https://img.shields.io/badge/Platform-Android%2015%2B-green?style=flat-square&logo=android)](https://android.com)
[![Framework](https://img.shields.io/badge/Framework-LSPosed-blueviolet?style=flat-square)](https://github.com/LSPosed/LSPosed)
[![ROM](https://img.shields.io/badge/ROM-HyperOS%203%2F4-orange?style=flat-square)](https://hyperos.mi.com)
[![License](https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square)](https://www.gnu.org/licenses/gpl-3.0.html)

**[English](README_EN.md)** | **简体中文**

</div>

---

> **v1.0.0 — 首个正式版本。** 从原始项目独立而来，图标与全部 vivo 适配均为全新设计。

HyperVivoPods 是一个 LSPosed 模块，把 **vivo / iQOO TWS 耳机**深度集成进小米 HyperOS：在系统蓝牙设置页、融合设备中心、超级岛、焦点通知和系统弹窗中，提供与 vivo 官方耳机 App 一致的控制体验。

模块通过逆向 vivo 官方 App 的 **GAIA over RFCOMM** 私有协议与耳机通信，不依赖 vivo 官方 App 即可读取真实电量、切换降噪、切换 **DeepX 立体声效**、管理双设备连接等。内置 40+ 款 vivo / iQOO 机型适配，未收录机型会回退到通用的全功能配置。

> 本项目只面向 **vivo / iQOO 真无线耳机**。它不处理 OPPO 的 LE Audio / LC3 链路。

## 📷 真机预览

<table>
  <tr>
    <td align="center"><b>模块首页</b><br/><img src="docs/screenshots/02_module.png" width="200" alt="模块首页"/></td>
    <td align="center"><b>耳机详情</b><br/><img src="docs/screenshots/01_home.png" width="200" alt="耳机详情"/></td>
    <td align="center"><b>功能与多设备</b><br/><img src="docs/screenshots/03_features.png" width="200" alt="功能与多设备"/></td>
  </tr>
  <tr>
    <td align="center"><b>连接弹窗</b><br/><img src="docs/screenshots/04_popup.png" width="200" alt="连接弹窗"/></td>
    <td align="center"><b>电量超级岛</b><br/><img src="docs/screenshots/05_island.png" width="200" alt="电量超级岛"/></td>
    <td align="center"><b>融合设备中心</b><br/><img src="docs/screenshots/06_fusion_center.png" width="200" alt="融合设备中心"/></td>
  </tr>
</table>

*截图基于 REDMI K90 Pro Max（HyperOS 4 / Android 17）与 vivo TWS Air3 Pro 真机采集。*

## ✨ 功能

### 🎧 耳机控制

- **降噪控制** — 在「关闭 / 降噪 / 通透」之间切换，并同步到系统设置页，避免出现 vivo 不支持的无效档位
- **DeepX 立体声效** — vivo 官方 App 同款音效预设（GAIA `0x0118`），按机型能力显示可用预设
- **游戏低延时** — 低延时开关，支持连接时自动开启
- **电量显示** — 左耳 / 右耳 / 充电盒真实电量，含充电状态；写入系统设置页与融合设备中心
- **手势控制** — 双击、三击、长按、滑动调音量和来电触控，按机型能力显示可用选项
- **查找耳机** — 触发耳机响铃查找
- **佩戴检测** — 入耳 / 摘下状态检测
- **听力保护** — 听力保护开关
- **双设备连接管理** — 与官方 App 一致的横向卡片条，可查看已配对设备、切换连接、移除设备（按蓝牙 COD 显示手机 / 平板 / 电脑图标）
- **设备信息** — 型号、固件版本、序列号、MAC 地址
- **蓝牙音频参数** — A2DP 采样率 / 位深查看

### 🏝️ HyperOS 深度集成

- **超级岛** — 连接、入耳或充电时弹出电量超级岛，展开可查看三路电量；支持连接时显示开关和持续时间设置
- **焦点通知** — 连接或入耳时显示耳机焦点通知，快捷操作可自定义；支持连接时显示开关
- **系统设置页集成** — 在原生蓝牙耳机设置页注入 vivo 真实数据，并加入 DeepX 立体声效、查找耳机、游戏低延时、双设备连接、佩戴检测、听力保护等 vivo 专属开关
- **固件更新入口** — 系统设置页的固件入口跳转到 vivo 官方 App 设备详情页
- **融合设备中心** — 游戏模式卡片、空间音频（支持的机型）与耳机图片联动
- **快捷弹窗** — 点击通知或控制中心耳机卡片弹出浮窗，可自定义背景图、模糊、玻璃质感与底部快捷区（游戏低延时 / 空间音频）
- **设备互联伪装** — 伪装为受支持的小米耳机型号以接入系统能力，可扩展伪装能力位，并提供互联伪装总开关
- **状态栏耳机图标** — 修复新版 HyperOS 隐藏无线耳机图标的问题

### 🔧 模块设置

- **主题 / 壁纸 / 模糊效果** — 自定义界面外观
- **贴合度检测 / 黄金听感** — 支持的机型可进入校准与听感工具
- **多语言** — 简体中文 / English / 跟随系统
- **调试选项** — 弹窗、超级岛、焦点通知、RFCOMM 等调试入口
- **快捷重启作用域** — App 内一键重启已勾选作用域

## 📋 系统要求

- 小米 / Redmi 设备，运行 **HyperOS**（Android 15+，API 35+）；超级岛需要 HyperOS 3 / 4
- **LSPosed**，API 版本 ≥ 101（需同时安装 Xposed API 支持）
- 一副 **vivo / iQOO TWS 耳机**（通过 GAIA over RFCOMM 协议通信）

## 🚀 使用

1. 安装本模块的 APK。
2. 在 LSPosed 中启用 **HyperVivoPods**，并勾选以下作用域：

   | 作用域 | 用途 |
   | --- | --- |
   | `com.android.bluetooth` | 协议通信、音频策略、状态栏图标 |
   | `com.android.settings` | 系统蓝牙设置页集成 |
   | `com.xiaomi.bluetooth` | 超级岛、焦点通知、弹窗 |
   | `com.milink.service` | 融合设备中心 |

3. 使用 App 内右上角的一键重启，或手动重启上述作用域 / 重启手机。
4. 通过蓝牙连接你的 vivo / iQOO 耳机，打开 App 首页确认模块状态为「已激活」。
5. 授予通知权限，否则焦点通知与超级岛无法显示。

> **提示**：更新或修改「设备互联」伪装参数后，需要重启对应作用域才生效。

## 🔨 从源码构建

- JDK 22
- Android SDK（compileSdk 37）

```bash
./gradlew assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。Release 构建需要配置签名密钥。

## 🙏 致谢

- [HyperPods](https://github.com/Art-Chen/HyperPods) by Art_Chen — 原始项目，本项目基于其代码继续开发（GPL-3.0）
- [Miuix](https://github.com/compose-miuix-ui/miuix) — HyperOS 风格 Compose Multiplatform UI 组件库，App 界面使用的 UI 库（Apache-2.0）
- [HyperIsland](https://github.com/1812z/HyperIsland) by 1812z — 液态玻璃与毛玻璃 UI 组件的实现参考，部分界面组件改编自该项目（GPL-3.0）

## 📄 许可证

本项目采用 **GPL-3.0** 许可证。
