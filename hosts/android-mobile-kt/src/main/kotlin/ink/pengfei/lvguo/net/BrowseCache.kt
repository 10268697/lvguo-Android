package ink.pengfei.lvguo.net

import android.util.AtomicFile
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * 浏览数据本地持久化缓存：首页推荐 / 榜单 / 分类首屏的 Core 原始响应。
 * 目的：App 每次冷启动先读磁盘缓存秒出旧数据，同时后台静默拉取新数据写回缓存。
 */
object BrowseCache {
    private const val FILE = "browse_cache.json"
    const val TTL_MS = 10 * 60 * 1000L

    private val MEM = ConcurrentHashMap<String, Entry>()
    @Volatile private var disk: JSONObject? = null
    private val LOCK = Any()

    private class Entry(val at: Long, val data: JSONObject)

    private fun file(): File = File(ink.pengfei.lvguo.App.ctx().filesDir, FILE)

    /** 读取磁盘缓存（懒加载一次到内存）。 */
    @Synchronized
    private fun disk(): JSONObject {
        if (disk != null) return disk!!
        var obj = JSONObject()
        try {
            val f = file()
            if (f.isFile) {
                val raw = readAll(f)
                if (raw != null && raw.isNotEmpty()) obj = JSONObject(String(raw, StandardCharsets.UTF_8))
            }
        } catch (ignored: Exception) {}
        disk = obj
        return disk!!
    }

    /** 读取缓存的原始响应；不存在返回 null。 */
    @JvmStatic
    fun get(key: String?): JSONObject? {
        if (key.isNullOrEmpty()) return null
        val mem = MEM[key]
        if (mem != null) return mem.data
        try {
            val node = disk().optJSONObject(key) ?: return null
            val data = node.optJSONObject("d") ?: return null
            val at = node.optLong("t", 0L)
            MEM[key] = Entry(at, data)
            return data
        } catch (e: Exception) {
            return null
        }
    }

    /** 缓存是否新鲜（未过 TTL）。陈旧数据仍可用 get() 取到用于秒出。 */
    @JvmStatic
    fun fresh(key: String?): Boolean {
        if (key.isNullOrEmpty()) return false
        val mem = MEM[key]
        val at: Long
        if (mem != null) at = mem.at
        else {
            try {
                val node = disk().optJSONObject(key) ?: return false
                at = node.optLong("t", 0L)
            } catch (e: Exception) { return false }
        }
        return at > 0 && System.currentTimeMillis() - at < TTL_MS
    }

    /** 写入缓存（内存立即更新，磁盘后台异步落盘）。 */
    @JvmStatic
    fun put(key: String?, data: JSONObject?) {
        if (key.isNullOrEmpty() || data == null) return
        val at = System.currentTimeMillis()
        MEM[key] = Entry(at, data)
        synchronized(LOCK) {
            try {
                disk().put(key, JSONObject().put("t", at).put("d", data))
            } catch (ignored: Exception) { return }
        }
        ink.pengfei.lvguo.App.io().execute { flush() }
    }

    /** 同步落盘（写入串行，磁盘与内存一致）。 */
    private fun flush() {
        synchronized(LOCK) {
            val af = AtomicFile(file())
            var out: FileOutputStream? = null
            try {
                out = af.startWrite()
                out.write(disk().toString().toByteArray(StandardCharsets.UTF_8))
                af.finishWrite(out)
                out = null
            } catch (e: Exception) {
                if (out != null) af.failWrite(out)
            }
        }
    }

    @Throws(Exception::class)
    private fun readAll(f: File): ByteArray? {
        val input: InputStream = AtomicFile(f).openRead()
        try {
            val bos = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                bos.write(buf, 0, n)
            }
            return bos.toByteArray()
        } finally {
            input.close()
        }
    }

    /** 仅调试/设置里手动清理时使用。 */
    @JvmStatic
    fun clear() {
        synchronized(LOCK) {
            MEM.clear()
            disk = JSONObject()
            val f = file()
            if (f.isFile) f.delete()
        }
    }
}
