package ink.pengfei.lvguo.update

import android.content.Context
import android.content.pm.PackageManager

/** 检查更新的唯一配置点。应用 ID 取自运行时包名，版本号取自安装包自身。 */
internal object UpdateConfig {
    /** GitHub 渠道：CI Release 构建的包，检查更新走 GitHub Releases 的 version.json。 */
    const val GITHUB_VERSION_URL = "https://github.com/10268697/lvguo-Android/releases/latest/download/version.json"

    /** 分发渠道渠道：与 CI 同一套 keystore 签名，检查更新走分发渠道的 version.json。 */
    const val SITE_VERSION_URL = ""

    /**
     * 按分发渠道取检查更新的地址，互不混淆：
     * 包内 meta-data lvguo.update.source（github / site）由构建时 -PlvguoUpdateSource 决定。
     */
    fun versionUrl(c: Context): String {
        return try {
            val ai = c.packageManager.getApplicationInfo(c.packageName, PackageManager.GET_META_DATA)
            if (ai.metaData?.getString("lvguo.update.source") == "site") SITE_VERSION_URL else GITHUB_VERSION_URL
        } catch (ignored: Throwable) {
            GITHUB_VERSION_URL
        }
    }

    /** 原更新登记服务，仅作为 GitHub Releases 不可达时的兜底。 */
    @Volatile
    var BASE = "https://update.pengfei.ink"

    /** 渠道由安装包清单的 lvguo.update.channel 决定（stable / test），默认正式版。 */
    fun channel(c: Context): String {
        try {
            val ai = c.packageManager.getApplicationInfo(c.packageName, PackageManager.GET_META_DATA)
            val v = ai.metaData?.getString("lvguo.update.channel")
            if (v != null && v.matches("[a-z][a-z0-9_-]{0,19}".toRegex())) return v
        } catch (ignored: Throwable) {
        }
        return "stable"
    }

    /** 自动检查的最短间隔（测试渠道 1 分钟）。 */
    fun checkInterval(c: Context): Long = if ("test" == channel(c)) 60_000L else CHECK_INTERVAL_MS

    const val CHECK_INTERVAL_MS = 10 * 60_000L
    const val CONNECT_TIMEOUT_MS = 4_000
    const val READ_TIMEOUT_MS = 6_000
}
