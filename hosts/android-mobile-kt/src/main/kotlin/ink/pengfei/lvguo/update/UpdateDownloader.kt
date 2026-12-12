package ink.pengfei.lvguo.update

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/** 断点续传下载 + SHA-256 校验。线程内同步执行，调用方放到后台线程。 */
internal class UpdateDownloader {
    fun interface Progress { fun on(done: Long, total: Long) }

    @Volatile
    private var cancelled = false
    fun cancel() { cancelled = true }
    fun isCancelled(): Boolean = cancelled

    companion object {
        fun dir(c: Context): File {
            val d = File(c.cacheDir, "updates")
            d.mkdirs()
            return d
        }

        fun verify(f: File, info: UpdateInfo): Boolean {
            if (f.length() != info.size) return false
            try {
                FileInputStream(f).use { input ->
                    val md = MessageDigest.getInstance("SHA-256")
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        md.update(buf, 0, n)
                    }
                    val sb = StringBuilder()
                    for (b in md.digest()) sb.append(String.format(Locale.US, "%02x", b))
                    return sb.toString() == info.sha256
                }
            } catch (e: Exception) { return false }
        }

        private fun sleep(ms: Long) {
            try { Thread.sleep(ms) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
        }
    }

    /** 成功返回校验通过的 apk；失败 / 取消返回 null（失败不抛异常）。 */
    fun download(c: Context, info: UpdateInfo, p: Progress?): File? {
        val out = File(dir(c), info.fileName())
        val part = File(dir(c), info.fileName() + ".part")
        try {
            if (out.isFile && verify(out, info)) return out
            out.delete()
            for (attempt in 0 until 4) {
                if (cancelled) break
                try {
                    fetch(info, part, p)
                    if (cancelled) return null
                    if (part.length() == info.size && verify(part, info) && part.renameTo(out)) return out
                    part.delete()   // 大小或校验不对：丢弃重来
                } catch (e: Exception) {
                    sleep(1500L * (attempt + 1))
                }
            }
        } catch (ignored: Throwable) {
        }
        return null
    }

    @Throws(Exception::class)
    private fun fetch(info: UpdateInfo, part: File, p: Progress?) {
        var have = if (part.isFile) part.length() else 0
        if (have == info.size && info.size > 0) return
        if (have > info.size) { part.delete(); have = 0 }
        val h = URL(info.url).openConnection() as HttpURLConnection
        try {
            h.connectTimeout = UpdateConfig.CONNECT_TIMEOUT_MS
            h.readTimeout = UpdateConfig.READ_TIMEOUT_MS
            h.setRequestProperty("User-Agent", UpdateChecker.userAgent())
            if (have > 0) h.setRequestProperty("Range", "bytes=$have-")
            val code = h.responseCode
            if (code == 416) { part.delete(); throw IOException("HTTP 416") }
            if (code == 200) have = 0                       // 服务器不支持续传：从头来
            else if (code != 206) throw IOException("HTTP $code")
            h.inputStream.use { input ->
                RandomAccessFile(part, "rw").use { f ->
                    f.setLength(have)
                    f.seek(have)
                    val buf = ByteArray(64 * 1024)
                    var done = have
                    var lastTick = 0L
                    while (!cancelled) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        f.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (p != null && now - lastTick > 250) { lastTick = now; p.on(done, info.size) }
                    }
                    p?.on(done, info.size)
                }
            }
        } finally { h.disconnect() }
    }
}
