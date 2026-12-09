<div align="center">

<img src="docs/assets/icon.png" width="128" height="128" alt="绿果手机版">

# 绿果手机版

**竖屏触屏，随手追剧——为手机打造的绿果客户端。**

核心引擎 **`lvguo-core`（1.2.4 · ABI v1）** × Android 竖屏触屏发行版（**3.2.5**）

[![Client Release](https://img.shields.io/badge/client-v3.2.5-2ea44f?style=flat-square)](../../releases/tag/v3.2.5)
[![Core ABI](https://img.shields.io/badge/core-1.2.4%20(ABI%20v1)-16a34a?style=flat-square)](#仓库结构)
[![Android](https://img.shields.io/badge/Android-6.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white)](#下载与安装)
[![Arch](https://img.shields.io/badge/arch-ARM64%20%7C%20ARMv7-0d9488?style=flat-square)](#下载与安装)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue?style=flat-square)](LICENSE)

[下载 v3.2.5](../../releases/latest) · [功能特性](#功能特性) · [界面预览](#界面预览) · [仓库结构](#仓库结构) · [构建项目](#构建项目) · [自动发布](#自动发布) · [致谢](#致谢)

<br>

<img src="docs/screenshots/01-home.png" width="300" alt="绿果手机版首页">

</div>

---

## 简介

这是从上游 `Amor5207/lvguo-core` 的 TV 版 fork 出来的**手机竖屏触控版本**，只保留手机版宿主（`hosts/android-mobile`）与共享核心（`core`）。界面按手机触屏重新排版：竖屏锁屏、手势拖动进度、倍速与选集、7 档弹幕显示区域、两级设置菜单、沉浸式系统栏适配，以及双架构（arm64-v8a / armeabi-v7a）单 APK 打包。

- 手机版版本：**3.2.5**
- 核心引擎：**lvguo-core 1.2.4（ABI v1）**
- Android：**6.0+**
- 许可：GPL-3.0

---

## 下载与安装

从本仓库 [Releases](../../releases/latest) 下载最新 `lvguo-mobile-*.apk` 安装即可。应用内的「设置 → 关于软件 → 软件更新」会从本仓库 Releases 的 `version.json` 检查新版本。

---

## 功能特性

- **触屏播放交互**：左右滑动前进/后退、拖动进度条、多倍速播放、弹窗选集、上下滑动切换剧集。
- **弹幕显示区域**：7 档可选（1 行 / 2 行 / 3 行 / 1/4 屏 / 半屏 / 3/4 屏 / 全屏）。
- **系统栏适配**：普通页面 edge-to-edge 沉浸；播放页与刷剧页保留正常状态栏/导航栏。
- **两级设置菜单**：一级图标 + 文字分类，二级子页面，便于手机触屏操作。
- **跨架构兼容**：单个 APK 内置 `arm64-v8a` 与 `armeabi-v7a` 双架构核心库。
- **软件更新**：从本仓库 GitHub Releases 检查；核心更新仍走官方 `core.update.check`。

---

## 界面预览

以下截图均来自 Android 模拟器实机运行（720 × 1280 竖屏）。

<table align="center">
  <tr>
    <td align="center"><b>首页</b><br><img src="docs/screenshots/01-home.png" width="180" alt="首页"></td>
    <td align="center"><b>榜单</b><br><img src="docs/screenshots/02-rank.png" width="180" alt="榜单"></td>
    <td align="center"><b>分类</b><br><img src="docs/screenshots/03-category.png" width="180" alt="分类"></td>
  </tr>
  <tr>
    <td align="center"><b>刷剧 / 播放</b><br><img src="docs/screenshots/04-feed.png" width="180" alt="刷剧播放"></td>
    <td align="center"><b>我的</b><br><img src="docs/screenshots/05-me.png" width="180" alt="我的"></td>
    <td align="center"><b>设置</b><br><img src="docs/screenshots/06-settings.png" width="180" alt="设置"></td>
  </tr>
</table>

- **首页**：热播榜 TOP 1 大图 + 为你推荐双列流，顶部搜索直达。
- **榜单**：全部 / 漫剧 / 真人剧 / AI 剧分类，推荐榜 / 热播榜 / 臻果榜多榜切换。
- **分类**：受众 / 背景 / 题材 / 人设多维筛选，首轮结果先出、后台续拉补齐。
- **刷剧**：竖屏沉浸式播放，底部选集 / 倍速 / 清晰度 / 弹幕 / 追剧控件齐全。
- **我的**：登录红果同步进度与收藏，观看历史与清空入口。
- **设置**：播放 / 弹幕 / 提醒 / 休息 / 偏好 / 数据 / 关于，一级图标 + 文字、二级子页面。

---

## 仓库结构

```
core/                    共享核心引擎（Rust，单一动态库 liblvguo_core.so）
hosts/android-mobile/    手机版宿主（Java/JNI + 构建脚本 + 编译依赖）
.github/workflows/       tag 触发的自动构建 / 签名 / 发布流程
```

核心引擎以单个 `liblvguo_core.so` 形式提供给宿主，JNI 接口为稳定的 ABI v1；宿主通过 `CoreBridge` 调用，与 TV 版接口一致，仅 `hostKind` 为 `android-mobile`。

---

## 构建项目

需要 JDK 21、Android SDK（build-tools 35、platform 35）、Android NDK 26.3，以及 Rust 1.75+（含 `aarch64-linux-android`、`armv7-linux-androideabi` 两个 target）。

```bash
# 1. 交叉编译核心（32/64 位）
export NDK="$ANDROID_SDK_ROOT/ndk/26.3.11579264/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK/aarch64-linux-android23-clang"
export CC_aarch64_linux_android="$NDK/aarch64-linux-android23-clang"
export AR_aarch64_linux_android="$NDK/llvm-ar"
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$NDK/armv7a-linux-androideabi23-clang"
export CC_armv7_linux_androideabi="$NDK/armv7a-linux-androideabi23-clang"
export AR_armv7_linux_androideabi="$NDK/llvm-ar"
cargo build -p lvguo-core --release --target aarch64-linux-android
cargo build -p lvguo-core --release --target armv7-linux-androideabi

# 2. 打包签名 APK
python3 hosts/android-mobile/build_apk.py \
  --abi all \
  --version-name 3.2.5 --version-code 3250 \
  --out out/lvguo-mobile-3.2.5.apk
```

`hosts/android-mobile/build_apk.py` 不依赖 Gradle，直接调用 Android SDK 的 `aapt2` / `javac` / `d8` / `zipalign` / `apksigner` 完成打包与签名。

---

## 自动发布

推送 tag `v<VERSION_NAME>`（例如 `v3.2.5`）会触发 [`.github/workflows/mobile-release.yml`](.github/workflows/mobile-release.yml)：自动编译核心、打包签名 APK、生成 `version.json` 并发布到 GitHub Releases。需要在仓库 Settings → Secrets 中配置 `ANDROID_KEYSTORE_BASE64`、`LVGUO_STORE_PASSWORD`、`LVGUO_KEY_PASSWORD`、`LVGUO_KEY_ALIAS` 四个密钥。

---

## 致谢

上游核心引擎来自 [Amor5207/lvguo-core](https://github.com/Amor5207/lvguo-core)。

## 使用声明

本项目仅供个人学习与技术研究使用，请遵守相关法律法规，勿用于商业用途或传播到公共平台。使用本项目产生的任何后果由使用者自行承担。

## 开源协议

[GPL-3.0](LICENSE)
