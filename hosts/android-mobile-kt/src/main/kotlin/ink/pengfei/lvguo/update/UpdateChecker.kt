package ink.pengfei.lvguo.update

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 向更新服务查询最新版本。任何异常都吞掉并返回「查不到」，绝不向外抛。 */
internal object UpdateChecker {
    /** 当前安装包的版本号。 */
    fun versionCode(c: Context): Int = try {
        val pi = c.packageManager.getPackageInfo(c.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
    } catch (e: Throwable) { 0 }

    fun versionName(c: Context): String = try {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: ""
    } catch (e: Throwable) { "" }

    private var ua = "App"
    fun userAgent(): String = ua

    /** 结果：info 为 null 表示没有新版本或查询失败；ok 区分「已是最新」与「没查成」。 */
    class Result(@JvmField val ok: Boolean, @JvmField val info: UpdateInfo?)

    fun check(c: Context): Result {
        val cur = versionCode(c)
        val version = versionName(c)
        ua = c.packageName + "/" + version + " ($cur)"
        // 手机版：优先从 GitHub Releases 读取静态版本清单。
        val manifest = checkVersionJson(c, cur)
        if (manifest.ok) return manifest
        // 清单不可达时回退到原更新服务，保证更新能力不丢。
        return checkPackage(c, c.packageName, cur, version)
    }

    /** 从 GitHub Releases 的 version.json 检查；清单由发布流程生成，字段与原更新服务一致。 */
    private fun checkVersionJson(c: Context, cur: Int): Result {
        try {
            val h = URL(UpdateConfig.VERSION_URL).openConnection() as HttpURLConnection
            try {
                h.connectTimeout = UpdateConfig.CONNECT_TIMEOUT_MS
                h.readTimeout = UpdateConfig.READ_TIMEOUT_MS
                h.setRequestProperty("User-Agent", ua)
                h.setRequestProperty("Accept", "application/json")
                if (h.responseCode != 200) return Result(false, null)
                h.inputStream.use { input ->
                    val bo = ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0 || total >= 65536) break
                        bo.write(buf, 0, n)
                        total += n
                    }
                    val j = JSONObject(bo.toString("UTF-8"))
                    val info = UpdateInfo(j, cur)
                    // 清单本身即最新版本；没有更高版本号就当「已是最新」，不再回退旧服务。
                    if (!info.valid() || info.versionCode <= cur) return Result(true, null)
                    return Result(true, info)
                }
            } finally { h.disconnect() }
        } catch (e: Throwable) {
            return Result(false, null)
        }
    }

    private fun checkPackage(c: Context, packageName: String, cur: Int, version: String): Result {
        try {
            if (cur < 0) return Result(false, null)
            ua = packageName + "/" + version + " ($cur)"
            val url = UpdateConfig.BASE + "/api/v1/check?app=" + URLEncoder.encode(packageName, "UTF-8") +
                    "&versionCode=$cur&channel=" + UpdateConfig.channel(c)
            val h = URL(url).openConnection() as HttpURLConnection
            try {
                h.connectTimeout = UpdateConfig.CONNECT_TIMEOUT_MS
                h.readTimeout = UpdateConfig.READ_TIMEOUT_MS
                h.setRequestProperty("User-Agent", ua)
                h.setRequestProperty("Accept", "application/json")
                if (h.responseCode != 200) return Result(false, null)
                h.inputStream.use { input ->
                    val bo = ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0 || total >= 65536) break
                        bo.write(buf, 0, n)
                        total += n
                    }
                    val j = JSONObject(bo.toString("UTF-8"))
                    if (!j.optBoolean("update")) return Result(true, null)
                    val info = UpdateInfo(j, cur)
                    // A stale registry must never make a newer install "upgrade" to a numerically older release.
                    if (info.valid() && info.versionCode > cur && olderNumericVersion(info.versionName, version))
                        return Result(true, null)
                    return if (info.valid() && info.versionCode > cur) Result(true, info) else Result(false, null)
                }
            } finally { h.disconnect() }
        } catch (e: Throwable) {
            return Result(false, null)
        }
    }

    private fun olderNumericVersion(candidate: String?, current: String?): Boolean {
        if (candidate == null || current == null ||
            !candidate.matches("\\d+(?:\\.\\d+)*".toRegex()) ||
            !current.matches("\\d+(?:\\.\\d+)*".toRegex())
        ) return false
        val next = candidate.split("\\.".toRegex()).toTypedArray()
        val installed = current.split("\\.".toRegex()).toTypedArray()
        val count = Math.max(next.size, installed.size)
        for (i in 0 until count) {
            val n: Long
            val cv: Long
            try {
                n = if (i < next.size) next[i].toLong() else 0
                cv = if (i < installed.size) installed[i].toLong() else 0
            } catch (ignored: NumberFormatException) { return false }
            if (n != cv) return n < cv
        }
        return false
    }
}
