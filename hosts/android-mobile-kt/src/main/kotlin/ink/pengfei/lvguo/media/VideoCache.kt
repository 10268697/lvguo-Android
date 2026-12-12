package ink.pengfei.lvguo.media

import android.content.Context
import ink.pengfei.lvguo.net.RedFruitUserAgent
import ink.pengfei.lvguo.model.Gear
import ink.pengfei.lvguo.net.Repo
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Arrays
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask

/** Local decrypted media, shared by playback and background preloading. */
object VideoCache {
    fun interface Progress { fun onProgress(percent: Int) }

    const val MAX_SHORT_SIDE = 1080
    private const val MAX_BYTES = 512L * 1024 * 1024
    private val JOBS = ConcurrentHashMap<String, Job>()
    private val PREFETCH: ExecutorService = Executors.newSingleThreadExecutor()

    @JvmStatic
    fun dir(c: Context): File {
        var d = c.getExternalFilesDir("videos")
        if (d == null) d = File(c.cacheDir, "videos")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun name(vid: String, def: String?): String = vid + "_" + (def ?: "auto") + ".mp4"

    @JvmStatic
    fun cached(c: Context, vid: String, def: String?): File? {
        val f = File(dir(c), name(vid, def))
        if (!f.isFile || f.length() <= 1024) return null
        if (android.os.Build.VERSION.SDK_INT <= 28) {
            try { Mp4Timing.normalizeFile(f) } catch (error: IOException) { return null }
        }
        return f
    }

    @JvmStatic
    fun playable(gears: MutableList<Gear>?): MutableList<Gear> {
        val capped = mutableListOf<Gear>()
        if (gears != null) for (g in gears) {
            if (g.shortSide() > 0 && g.shortSide() <= MAX_SHORT_SIDE) capped.add(g)
        }
        return capped
    }

    @JvmStatic
    fun pick(gears: MutableList<Gear>?, prefer: String?): Gear? =
        Repo.pickGear(playable(gears), prefer ?: "720p", MAX_SHORT_SIDE)

    @JvmStatic
    @Throws(Exception::class)
    fun prepare(
        c: Context, vid: String, gears: MutableList<Gear>?,
        prefer: String?, maxShortSide: Int, cb: Progress?,
    ): File {
        val limit = if (maxShortSide > 0) Math.min(maxShortSide, MAX_SHORT_SIDE) else MAX_SHORT_SIDE
        val gear = Repo.pickGear(playable(gears), prefer, limit) ?: throw IllegalStateException("没有可用播放源")
        return prepare(c, vid, gear, cb)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun prepare(c: Context, vid: String, gear: Gear, cb: Progress?): File {
        if (gear.shortSide() <= 0 || gear.shortSide() > MAX_SHORT_SIDE) {
            throw IllegalArgumentException("播放清晰度超出支持范围")
        }
        val hit = cached(c, vid, gear.definition)
        if (hit != null) {
            hit.setLastModified(System.currentTimeMillis())
            cb?.onProgress(100)
            return hit
        }
        val key = File(dir(c), name(vid, gear.definition)).absolutePath
        val created = Job(c.applicationContext, key, vid, gear)
        val job = JOBS.putIfAbsent(key, created) ?: created
        if (cb != null) job.listeners.add(cb)
        try {
            job.task.run()
            return job.task.get()
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is Exception) throw cause
            throw IOException("视频缓存失败", cause)
        } finally {
            if (cb != null) job.listeners.remove(cb)
        }
    }

    private class Job(
        private val context: Context,
        private val key: String,
        private val vid: String,
        private val gear: Gear,
    ) : Callable<File> {
        val listeners = CopyOnWriteArrayList<Progress>()
        val task = FutureTask(this)

        @Throws(Exception::class)
        override fun call(): File {
            val tmp = File("$key.part")
            try {
                cached(context, vid, gear.definition)?.let { return it }
                var downloadError: IOException? = null
                val urls = mutableListOf<String>()
                if (!gear.mainUrl.isNullOrEmpty()) urls.add(gear.mainUrl!!)
                for (url in gear.backupUrls) {
                    if (url.isNotEmpty() && !urls.contains(url)) urls.add(url)
                }
                if (!gear.backupUrl.isNullOrEmpty() && !urls.contains(gear.backupUrl!!)) urls.add(gear.backupUrl!!)
                for (url in urls) {
                    try {
                        download(url, tmp) { report(it) }
                        downloadError = null
                        break
                    } catch (error: IOException) {
                        if (Thread.currentThread().isInterrupted || error is InterruptedIOException) throw error
                        downloadError = error
                    }
                }
                if (downloadError != null) throw downloadError
                if (tmp.length() < 1024) throw IOException("视频下载不完整")
                if (android.os.Build.VERSION.SDK_INT <= 28) Mp4Timing.normalizeFile(tmp)
                val result = File(key)
                if (!tmp.renameTo(result)) throw IOException("视频缓存写入失败")
                report(100)
                trim(context)
                return result
            } finally {
                if (tmp.exists()) tmp.delete()
                JOBS.remove(key, this)
            }
        }

        private fun report(percent: Int) {
            for (listener in listeners) {
                try { listener.onProgress(percent) } catch (ignored: RuntimeException) {}
            }
        }
    }

    @Throws(IOException::class)
    private fun download(url: String, file: File, cb: (Int) -> Unit) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10000
        connection.readTimeout = 20000
        connection.setRequestProperty("User-Agent", RedFruitUserAgent.video())
        try {
            val status = connection.responseCode
            if (status < 200 || status >= 300) throw IOException("视频下载 HTTP $status")
            val total = connection.contentLength
            connection.inputStream.use { input: InputStream ->
                FileOutputStream(file).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var count: Int
                    var read = 0
                    var last = -1
                    while (true) {
                        count = input.read(buffer)
                        if (count == -1) break
                        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                        out.write(buffer, 0, count)
                        read += count
                        if (total > 0) {
                            val p = Math.min(99, read * 100L / total).toInt()
                            if (p != last) { last = p; cb(p) }
                        }
                    }
                    if (total > 0 && read != total) throw IOException("视频下载不完整")
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    @JvmStatic
    fun prefetch(c: Context, vid: String?, gears: MutableList<Gear>?, prefer: String?, maxShortSide: Int) {
        if (vid.isNullOrEmpty()) return
        val app = c.applicationContext
        PREFETCH.execute {
            try { prepare(app, vid, gears, prefer, maxShortSide, null) } catch (ignored: Exception) {}
        }
    }

    @JvmStatic
    @Synchronized
    fun trim(c: Context) {
        val files = dir(c).listFiles { _, n -> n.endsWith(".mp4") } ?: return
        var total = 0L
        for (file in files) total += file.length()
        Arrays.sort(files) { a, b -> java.lang.Long.compare(a.lastModified(), b.lastModified()) }
        for (file in files) {
            if (total <= MAX_BYTES) break
            if (JOBS.containsKey(file.absolutePath)) continue
            val length = file.length()
            if (file.delete()) total -= length
        }
    }

    @JvmStatic
    fun clear(c: Context) {
        val files = dir(c).listFiles() ?: return
        for (file in files) {
            if (!JOBS.containsKey(file.absolutePath) && !file.name.endsWith(".part")) file.delete()
        }
    }

    /** One-time upgrade cleanup for legacy files whose size-only cache check could reuse broken media. */
    @JvmStatic
    fun clearLegacyForUpgrade(c: Context) {
        val active = dir(c)
        clearDirectory(active)
        val cacheFallback = File(c.cacheDir, "videos")
        if (cacheFallback != active) clearDirectory(cacheFallback)
    }

    private fun clearDirectory(directory: File) {
        val files = directory.listFiles() ?: return
        for (file in files) {
            if (JOBS.containsKey(file.absolutePath)) continue
            if (file.isDirectory) clearDirectory(file)
            file.delete()
        }
    }

    @JvmStatic
    fun usedBytes(c: Context): Long {
        val files = dir(c).listFiles() ?: return 0L
        var total = 0L
        for (file in files) total += file.length()
        return total
    }
}
