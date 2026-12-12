<div align="center">

<img src="docs/assets/icon.png" width="128" height="128" alt="绿果手机版">

# 绿果手机版
**竖屏触屏，随手追剧——全新 Kotlin/Compose 重写的绿果安卓客户端。**

播放引擎 **`lvguo-core`（Rust，ABI v1）** · UI **Jetpack Compose + miuix 液态玻璃**

[![Latest Release](https://img.shields.io/github/v/release/10268697/lvguo-Android?style=flat-square)](../../releases/latest)
[![Core ABI](https://img.shields.io/badge/core-1.2.4%20(ABI%20v1)-16a34a?style=flat-square)](#仓库结构)
[![Android](https://img.shields.io/badge/Android-13%2B-3ddc84?style=flat-square&logo=android&logoColor=white)](#下载与安装)
[![Arch](https://img.shields.io/badge/arch-arm64--v8a-0d9488?style=flat-square)](#下载与安装)
[![APK Size](https://img.shields.io/badge/APK-~6%20MB-blue?style=flat-square)](#下载与安装)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue?style=flat-square)](LICENSE)

[下载最新版](../../releases/latest) · [功能特性](#功能特性) · [界面预览](#界面预览) · [仓库结构](#仓库结构) · [构建项目](#构建项目) · [自动发布](#自动发布) · [致谢](#致谢)
</div>

---

## 简介

这是一个**全新 Kotlin 构建**的短剧安卓客户端：UI 层用 Kotlin + Jetpack Compose 从零重写（玻璃底栏与液态玻璃组件基于 [miuix](https://github.com/compose-miuix-ui/miuix) 0.9.5-rc06），播放器沿用 Android View 体系接入 Media3/ExoPlayer，核心引擎复用 Rust 编写的 `lvguo-core`（单一 `liblvguo_core.so`，JNI 稳定 ABI v1）。与早期 fork 的 Java TV 版宿主**没有代码继承关系**，仅共享核心引擎。

- UI：Kotlin / Jetpack Compose / miuix 0.9.5-rc06（液态玻璃底栏、玻璃圆钮）
- 播放器：Media3 / ExoPlayer（View 体系，嵌在 Compose 主壳中）
- 核心：Rust `lvguo-core`（榜单 / 详情 / 播放地址 / 弹幕 / 登录 / 收藏追剧预约）
- Android：**13+（minSdk 33）**，仅 **arm64-v8a**
- 体积：**约 6 MB**（R8 混淆 + 资源收缩）
- 许可：GPL-3.0

---

## 下载与安装

| 渠道 | 地址 | 说明 |
|---|---|---|
| GitHub Releases | [最新版](../../releases/latest) | CI 自动构建，真实 keystore 签名；应用内更新走 GitHub `version.json` |
| 分发渠道 |  | 与 CI 同一套 keystore 签名；应用内更新走分发渠道 `version.json` |

两个渠道使用**同一套 keystore 签名**，互相覆盖安装无需卸载；更新源彼此独立——GitHub 渠道的包只从 GitHub Releases 检查更新，分发渠道渠道的包只从分发渠道检查更新，互不混淆（由包内 `lvguo.update.source` 元数据区分）。

---

## 功能特性

- **首页**：热播榜 TOP 1 大图 + 为你推荐三列海报流，顶部搜索直达。
- **刷剧**：竖屏沉浸式全屏播放；上下滑动切换剧集带竖向翻页过场动画；左右横滑跟手拖动进度，中央实时预览目标时间，松手才 seek。
- **播放页**：选集 / 倍速 / 画质 / 弹幕 / 追剧 / 评论 / 更多七键底栏；选集、弹幕设置、评论均为底部抽屉面板。
- **评论**：底部展开抽屉，本集评论与全剧剧评，分页加载。
- **弹幕**：6 档显示区域（1 行 / 2 行 / 1/4 屏 / 半屏 / 3/4 屏 / 全屏），播放器面板与设置页完全互通。
- **榜单**：推荐榜 / 热播榜 / 新剧榜 / 口碑榜 / 完结榜横向胶囊切换，TOP 徽章三列海报墙。
- **分类**：受众 / 背景 / 题材 / 人设多维筛选。
- **我的**：时段问候语、圆环头像、ID 点击复制、观看历史 / 我的追剧 / 我的预约三栏 Tab（横滑联动），观看历史长按删除。
- **登录**：红果短剧扫码登录，或「一键跳转红果」直达授权页确认，后台自动完成登录。
- **主题**：跟随系统 / 浅色 / 深色 / 按时间段自动切换。
- **系统栏**：普通页面 edge-to-edge 沉浸，播放 / 刷剧页不透明黑底。
- **软件更新**：应用内检查更新按分发渠道走各自 `version.json`；Core 随 APK 一同编译发布。

---

## 界面预览

以下截图均来自实机运行（720 × 1280 竖屏）。

<table align="center">
  <tr>
    <td align="center"><b>首页</b><br><img src="docs/screenshots/01-home.png" width="180" alt="首页"></td>
    <td align="center"><b>榜单</b><br><img src="docs/screenshots/02-rank.png" width="180" alt="榜单"></td>
    <td align="center"><b>刷剧</b><br><img src="docs/screenshots/04-feed.png" width="180" alt="刷剧"></td>
  </tr>
  <tr>
    <td align="center"><b>我的</b><br><img src="docs/screenshots/05-me.png" width="180" alt="我的"></td>
    <td align="center"><b>评论抽屉</b><br><img src="docs/screenshots/06-comments.png" width="180" alt="评论"></td>
    <td align="center"><b>弹幕设置</b><br><img src="docs/screenshots/07-danmaku.png" width="180" alt="弹幕设置"></td>
  </tr>
</table>

---

## 仓库结构

```
core/                    共享核心引擎（Rust，单一动态库 liblvguo_core.so）
hosts/android-mobile-kt/ 手机版宿主（Kotlin / Compose / miuix，Gradle 模块 :mobile）
hosts/android-mobile/    版本真相源 version.properties 与 version.json 生成脚本
.github/workflows/       tag 触发的自动构建 / 签名 / 发布流程
```

核心引擎以单个 `liblvguo_core.so` 形式提供给宿主，JNI 接口为稳定的 ABI v1；宿主通过 `CoreBridge`（Kotlin object）调用，`hostKind = android-mobile`。

---

## 构建项目

需要 JDK 21、Android SDK（build-tools 37.0.0、platforms;android-37.2）、Android NDK 26.3，以及 Rust 1.75+（含 `aarch64-linux-android` target）。

```bash
# 1. 交叉编译核心（arm64）
export NDK="$ANDROID_SDK_ROOT/ndk/26.3.11579264/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK/aarch64-linux-android23-clang"
export CC_aarch64_linux_android="$NDK/aarch64-linux-android23-clang"
export AR_aarch64_linux_android="$NDK/llvm-ar"
cargo build -p lvguo-core --release --target aarch64-linux-android

# 2. 复制核心库与版本资产到 Gradle 模块
mkdir -p hosts/android-mobile-kt/src/main/jniLibs/arm64-v8a
cp target/aarch64-linux-android/release/liblvguo_core.so hosts/android-mobile-kt/src/main/jniLibs/arm64-v8a/
cp core/assets/core_version.txt hosts/android-mobile-kt/src/main/assets/ 2>/dev/null || true

# 3. Gradle 打包（release 默认开启 R8 混淆 + 资源收缩）
./gradlew :mobile:assembleRelease
# 产物：hosts/android-mobile-kt/build/outputs/apk/release/mobile-release.apk
```

签名：CI 通过 `LVGUO_KEYSTORE` 等环境变量注入真实 keystore；本地未配置时自动回退 debug 签名。

---

## 自动发布

推送 tag `v<VERSION_NAME>`（例如 `v3.3.8`）触发 [`.github/workflows/mobile-release.yml`](.github/workflows/mobile-release.yml)：

1. 交叉编译 Rust 核心（arm64）
2. Gradle 构建两个变体：GitHub 渠道（默认）与分发渠道渠道（`-PlvguoUpdateSource=site`），均为真实 keystore 签名 + R8
3. Release 说明自动取自上一个 tag 以来的 commit 列表
4. 发布到 GitHub Releases：`lvguo-mobile-<ver>.apk`（GitHub 渠道）、`lvguo-mobile-<ver>-site.apk`（分发渠道渠道）、`version.json`

需要在仓库 Settings → Secrets 中配置 `ANDROID_KEYSTORE_BASE64`、`LVGUO_STORE_PASSWORD`、`LVGUO_KEY_PASSWORD`、`LVGUO_KEY_ALIAS` 四个密钥。分发渠道渠道的 APK 随后同步到分发渠道并生成分发渠道的 `version.json`（指向分发渠道下载地址）。

---

## 致谢

上游核心引擎来自 [Amor5207/lvguo-core](https://github.com/Amor5207/lvguo-core)；UI 参考实现来自 lvguo-mobile（Flutter）。

## 使用声明

本项目仅供个人学习与技术研究使用，请遵守相关法律法规，勿用于商业用途或传播到公共平台。使用本项目产生的任何后果由使用者自行承担。

## 开源协议

[GPL-3.0](LICENSE)
