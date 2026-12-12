package ink.pengfei.lvguo.update

import org.json.JSONObject
import java.util.Locale

/** 服务端返回的一个可用新版本。 */
internal class UpdateInfo {
    @JvmField val versionName: String
    @JvmField val url: String
    @JvmField val sha256: String
    @JvmField val notes: String
    @JvmField val kind: String
    @JvmField val versionCode: Int
    @JvmField val lastFullVersionCode: Int
    @JvmField val size: Long

    constructor(j: JSONObject) : this(j, 0)

    constructor(j: JSONObject, currentVersionCode: Int) {
        versionName = j.optString("versionName")
        versionCode = j.optInt("versionCode")
        url = j.optString("url")
        sha256 = j.optString("sha256").lowercase(Locale.US)
        notes = j.optString("notes")
        size = j.optLong("size")
        val rawKind = j.optString("kind", "full")
        val lastFull = j.optInt("lastFullVersionCode", if ("full" == rawKind) versionCode else 0)
        lastFullVersionCode = lastFull
        // 若当前旧版本与最新版之间存在未安装的 full 重要更新，即使最新版标记为 signature 也必须按 full 弹窗。
        kind = if ("signature" == rawKind && currentVersionCode > 0 && lastFull > currentVersionCode) "full" else rawKind
    }

    /** 只更新了签名播放模块：已能热更新，不打扰用户，只在关于页展示。 */
    fun quiet(): Boolean = "signature" == kind

    /** 字段齐全且下载地址是 https，才认为可信。 */
    fun valid(): Boolean =
        versionCode > 0 && versionName.isNotEmpty() && url.startsWith("https://") && sha256.length == 64 && size > 0

    fun fileName(): String = "update-$versionCode.apk"
}
