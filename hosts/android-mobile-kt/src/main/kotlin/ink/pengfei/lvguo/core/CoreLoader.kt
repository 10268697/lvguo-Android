package ink.pengfei.lvguo.core

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/** 单文件 Core 动态库加载器：内置基线优先，热更需版本更新且连续成功才保留。 */
object CoreLoader {
    private const val TAG = "LvguoCoreLoader"
    private const val CORE_HOT_DIR = "core_hot"
    private const val CORE_LIB_FILE = "liblvguo_core.so"
    private const val CORE_VERSION_FILE = "version.txt"
    private const val ATTEMPT_FILE = ".attempt"
    private const val CORE_LIB_NAME = "lvguo_core"

    @Volatile
    private var loaded = false

    @Volatile
    private var loadedFromHot = false

    @Volatile
    private var appCtx: Context? = null

    @JvmStatic
    fun hotDir(ctx: Context): File = File(ctx.filesDir, CORE_HOT_DIR)

    @JvmStatic
    fun hotFile(ctx: Context): File = File(hotDir(ctx), CORE_LIB_FILE)

    private fun hotVersionFile(ctx: Context): File = File(hotDir(ctx), CORE_VERSION_FILE)

    @JvmStatic
    fun isLoadedFromHot(): Boolean = loadedFromHot

    @JvmStatic
    @Synchronized
    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        appCtx = ctx.applicationContext ?: ctx

        val hot = hotFile(ctx)
        val attempt = File(hotDir(ctx), ATTEMPT_FILE)
        val versionFile = hotVersionFile(ctx)

        if (!hot.isFile) {
            safeDelete(versionFile)
        } else if (hot.length() <= 16 * 1024L) {
            Log.w(TAG, "[lvguo-core] 热更文件不完整，清理并加载内置基线")
            safeDelete(hot); safeDelete(attempt); safeDelete(versionFile)
        } else {
            val baselineVer = baselineVersion(ctx)
            val hotVer = readVersion(versionFile)
            val newer = hotVer.isNotEmpty() && (baselineVer.isEmpty() || isNewer(hotVer, baselineVer))
            if (!newer) {
                if (hotVer.isEmpty()) {
                    Log.w(TAG, "[lvguo-core] 热更版本缺失，清理热更并加载内置基线")
                } else {
                    Log.w(TAG, "[lvguo-core] 热更 $hotVer <= 内置 ${baselineVer.ifEmpty { "未知" }}，清理热更并加载内置基线")
                }
                safeDelete(hot); safeDelete(attempt); safeDelete(versionFile)
            } else {
                val count = readAttemptCount(attempt)
                if (count >= 2) {
                    Log.w(TAG, "[lvguo-core] 热更连续启动失败 $count 次，清理并加载内置基线")
                    safeDelete(hot); safeDelete(attempt); safeDelete(versionFile)
                } else {
                    writeAttemptCount(attempt, count + 1)
                    try {
                        System.load(hot.absolutePath)
                        loadedFromHot = true
                        loaded = true
                        Log.i(TAG, "[lvguo-core] 热更 $hotVer > 内置 ${baselineVer.ifEmpty { "未知" }}，加载热更核心：${hot.absolutePath}")
                        return
                    } catch (err: Throwable) {
                        Log.w(TAG, "[lvguo-core] 热更加载失败：${err.message}，清理并加载内置基线")
                        safeDelete(hot); safeDelete(attempt); safeDelete(versionFile)
                    }
                }
            }
        }

        System.loadLibrary(CORE_LIB_NAME)
        loadedFromHot = false
        loaded = true
        Log.i(TAG, "[lvguo-core] 加载内置基线")
    }

    @JvmStatic
    fun markHealthy(ctx: Context) {
        safeDelete(File(hotDir(ctx), ATTEMPT_FILE))
    }

    @JvmStatic
    fun invalidateHot(ctx: Context) {
        safeDelete(hotFile(ctx))
        safeDelete(File(hotDir(ctx), ATTEMPT_FILE))
        safeDelete(hotVersionFile(ctx))
    }

    @JvmStatic
    fun recordHotVersion(version: String?) {
        val ctx = appCtx ?: return
        val v = version?.trim().orEmpty()
        if (v.isEmpty() || !hotFile(ctx).isFile) return
        writeVersion(hotVersionFile(ctx), v)
    }

    private fun baselineVersion(ctx: Context): String = try {
        ctx.assets.open("core_version.txt").use { input ->
            val buf = ByteArray(32)
            val n = input.read(buf)
            if (n <= 0) "" else String(buf, 0, n, StandardCharsets.UTF_8).trim()
        }
    } catch (_: Throwable) {
        ""
    }

    private fun readVersion(file: File): String {
        if (!file.isFile) return ""
        return try {
            FileInputStream(file).use { input ->
                val buf = ByteArray(32)
                val n = input.read(buf)
                if (n <= 0) "" else String(buf, 0, n, StandardCharsets.UTF_8).trim()
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun writeVersion(file: File, version: String) {
        try {
            val dir = file.parentFile
            if (dir != null && !dir.exists()) dir.mkdirs()
            val tmp = File(dir, file.name + ".tmp")
            FileOutputStream(tmp, false).use { it.write(version.toByteArray(StandardCharsets.UTF_8)) }
            if (!tmp.renameTo(file)) {
                safeDelete(file)
                tmp.renameTo(file)
            }
        } catch (_: Throwable) {
        }
    }

    @JvmStatic
    fun isNewer(candidate: String, current: String): Boolean {
        val a = versionParts(candidate)
        val b = versionParts(current)
        for (i in 0..2) if (a[i] != b[i]) return a[i] > b[i]
        return false
    }

    private fun versionParts(v: String?): IntArray {
        val out = intArrayOf(0, 0, 0)
        if (v == null) return out
        var head = v.trim()
        if (head.startsWith("v") || head.startsWith("V")) head = head.substring(1)
        var cut = head.indexOf('-')
        if (cut < 0) cut = head.indexOf('+')
        if (cut >= 0) head = head.substring(0, cut)
        val parts = head.split("\\.".toRegex())
        for (i in 0 until minOf(3, parts.size)) {
            out[i] = parts[i].trim().toIntOrNull() ?: 0
        }
        return out
    }

    private fun readAttemptCount(file: File): Int {
        if (!file.isFile) return 0
        return try {
            FileInputStream(file).use { input ->
                val buf = ByteArray(16)
                val n = input.read(buf)
                if (n <= 0) 0 else String(buf, 0, n, StandardCharsets.UTF_8).trim().toIntOrNull() ?: 0
            }
        } catch (_: Throwable) {
            0
        }
    }

    private fun writeAttemptCount(file: File, count: Int) {
        try {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            FileOutputStream(file, false).use { it.write(count.toString().toByteArray(StandardCharsets.UTF_8)) }
        } catch (_: Throwable) {
        }
    }

    private fun safeDelete(file: File?) {
        try {
            if (file != null && file.exists()) file.delete()
        } catch (_: Throwable) {
        }
    }
}
