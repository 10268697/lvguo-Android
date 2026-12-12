package ink.pengfei.lvguo.net

import android.os.Build
import java.util.Locale

/** 提供与红果上游兼容的默认图片与媒体 User-Agent 字符串。 */
object RedFruitUserAgent {
    private const val VERSION_CODE = "74132"
    private const val TTNET_SUFFIX = "; Cronet/TTNetVersion:04657795 2026-01-23 QuicVersion:c67e9834 2025-09-08)"

    @JvmStatic
    fun app(): String = build(false)

    @JvmStatic
    fun video(): String = build(true)

    private fun build(includeTtNet: Boolean): String {
        val ua = StringBuilder()
            .append("com.phoenix.read/").append(VERSION_CODE)
            .append(" (Linux; U; Android ").append(Build.VERSION.RELEASE)
            .append("; ").append(Locale.getDefault().toString())
        val model = Build.MODEL
        if (!model.isNullOrEmpty()) ua.append("; ").append(model)
        val buildId = Build.ID
        if (!buildId.isNullOrEmpty()) ua.append("; Build/").append(buildId)
        return if (includeTtNet) ua.append(TTNET_SUFFIX).toString() else ua.append(')').toString()
    }
}
