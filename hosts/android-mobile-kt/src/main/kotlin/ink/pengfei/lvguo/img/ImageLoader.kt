package ink.pengfei.lvguo.img

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import android.widget.ImageView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.R
import ink.pengfei.lvguo.net.RedFruitUserAgent
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Arrays
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 海报加载器：内存 LRU → 磁盘 LRU → 网络。
 *  - 不用第三方图片库：包体、启动开销、线程数都不可控；海报场景只需"降采样 + 缓存"。
 *  - RGB_565：海报无透明通道，直接省一半内存（170×230 一张约 78KB）。
 *  - 磁盘缓存是必须的：TV 上反复进出详情页，没有磁盘缓存每次都要重下。
 *  - 同一 URL 并发请求合并：首页同一部剧常出现在多个横排。
 */
object ImageLoader {
    private const val DISK_MAX = 220 * 1024 * 1024   // 220MB
    private const val TIMEOUT = 12000

    private fun pool(size: Int, name: String): ExecutorService =
        Executors.newFixedThreadPool(size) { r ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                r.run()
            }, name)
        }

    private val PREVIEWS = pool(4, "poster-preview")
    private val IMAGES = pool(2, "poster-loader")

    private val MEM: LruCache<String, Bitmap>
    private val MAIN = Handler(Looper.getMainLooper())

    /** 同一 URL 的并发请求合并：等待队列里的 ImageView 会在解码完成后统一回填 */
    private val WAITERS = ConcurrentHashMap<String, MutableList<WeakReference<ImageView>>>()
    private val PRELOADING: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    init {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024).toInt()
        MEM = object : LruCache<String, Bitmap>(Math.max(4 * 1024, Math.min(16 * 1024, maxKb / 10))) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
        }
    }

    /** 同一张图会被不同控件以不同尺寸请求，分桶避免互相顶掉 */
    private fun key(url: String, reqW: Int): String = if (reqW <= 0) url else "$url@${reqW / 64}"

    /** 后台预加载封面到内存与磁盘缓存（不绑定控件，供刷剧切剧立即展示封面）。 */
    @JvmStatic
    fun preload(input: String?, reqW: Int) {
        val url = ImageUrls.compatible(input) ?: return
        if (url.isEmpty()) return
        val k = key(url, reqW)
        if (MEM.get(k) != null || !PRELOADING.add(k)) return
        IMAGES.execute {
            try {
                if (MEM.get(k) != null) return@execute
                var bmp: Bitmap? = null
                val f = diskFile(url)
                if (f.exists() && f.length() > 0) bmp = decode(f, reqW)
                if (bmp == null) bmp = download(url, reqW)
                if (bmp != null) MEM.put(k, bmp)
            } catch (ignored: Throwable) {
            } finally {
                PRELOADING.remove(k)
            }
        }
    }

    @JvmStatic
    @Synchronized
    fun load(input: String?, view: ImageView?, reqW: Int, reqH: Int) {
        val url = ImageUrls.compatible(input)
        if (view == null) return
        val previous = view.getTag(R.id.img_tag)
        if (url == null || url != previous) view.setTag(R.id.img_quality_stage, 0)
        view.setTag(R.id.img_tag, url)
        if (url == null || url.isEmpty()) { view.setImageDrawable(null); return }
        val k = key(url, reqW)
        val hit = MEM.get(k)
        if (hit != null) {
            view.setTag(R.id.img_quality_stage, 2)
            view.setImageBitmap(hit)
            return
        }
        view.setImageDrawable(null)

        val existing = WAITERS[k]
        if (existing != null) {
            synchronized(existing) { existing.add(WeakReference(view)) }
            return
        }
        val list = mutableListOf(WeakReference(view))
        WAITERS[k] = list

        val f = diskFile(url)
        PREVIEWS.execute {
            var preview: Bitmap? = null
            try {
                if (f.exists() && f.length() > 0) preview = decode(f, 48)
                else {
                    val low = ImageUrls.preview(url)
                    if (low != null) {
                        val lowFile = diskFile(low)
                        preview = if (lowFile.exists()) decode(lowFile, 48) else download(low, 48)
                    }
                }
            } catch (ignored: Throwable) {
            }
            if (preview != null) publish(list, url, preview, 1)
        }
        IMAGES.execute { fetchAndPublish(url, k, reqW, f, list, 0) }
    }

    /**
     * 统一在 ImageLoader 锁内校验等待队列与摘除 WAITERS，避免新绑定卡片尚未完成首帧布局
     * （isShown() 暂为 false）时高清任务提前丢弃，导致卡片永久停在 48px 模糊预览图。
     */
    private fun fetchAndPublish(
        url: String, k: String, reqW: Int, f: File,
        list: MutableList<WeakReference<ImageView>>, attempt: Int,
    ) {
        var anyBound = false
        var anyShown = false
        synchronized(this) {
            if (WAITERS[k] !== list) return
            synchronized(list) {
                for (ref in list) {
                    val target = ref.get()
                    if (target != null && url == target.getTag(R.id.img_tag)) {
                        anyBound = true
                        if (target.isShown) { anyShown = true; break }
                    }
                }
            }
            if (!anyBound) {
                WAITERS.remove(k, list)
                return
            }
            if (!anyShown && attempt < 3) {
                MAIN.postDelayed({ IMAGES.execute { fetchAndPublish(url, k, reqW, f, list, attempt + 1) } }, 150)
                return
            }
        }
        var bmp: Bitmap? = null
        try {
            if (f.exists() && f.length() > 0) bmp = decode(f, reqW)
            if (bmp == null) {
                bmp = download(url, reqW)
                // 高清图偶发网络抖动时自动重试一次，避免停留在 48px 模糊预览图
                if (bmp == null) {
                    try { Thread.sleep(280) } catch (ignored: InterruptedException) {}
                    bmp = download(url, reqW)
                }
            }
        } catch (ignored: Throwable) {
        }
        val ws: MutableList<WeakReference<ImageView>>?
        synchronized(this) { ws = WAITERS.remove(k) }
        if (bmp == null) return
        MEM.put(k, bmp)
        if (ws != null) publish(ws, url, bmp, 2)
    }

    private fun publish(views: MutableList<WeakReference<ImageView>>, url: String, bitmap: Bitmap, stage: Int) {
        MAIN.post {
            synchronized(views) {
                for (ref in views) {
                    val target = ref.get() ?: continue
                    if (url != target.getTag(R.id.img_tag)) continue
                    // 仅对低清预览要求 isShown()；高清图(stage>=2)只要仍绑定该 URL 就直接覆盖
                    if (stage < 2 && !target.isShown) continue
                    val current = target.getTag(R.id.img_quality_stage)
                    val shown = current as? Int ?: 0
                    if (stage > shown) {
                        target.setImageBitmap(bitmap)
                        target.setTag(R.id.img_quality_stage, stage)
                    }
                }
            }
        }
    }

    private fun decode(f: File, reqW: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, o)
        var sample = 1
        if (reqW > 0 && o.outWidth > 0) {
            while (o.outWidth / (sample * 2) >= reqW) sample *= 2
        }
        val o2 = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
            inDither = false
        }
        val hit = BitmapFactory.decodeFile(f.absolutePath, o2)
        if (hit != null) return hit
        // 历史缓存里的 HEIC / HEIF：部分设备 BitmapFactory 不支持，继续用 ImageDecoder 尝试。
        if (android.os.Build.VERSION.SDK_INT >= 28 && f.length() < 10 * 1024 * 1024) {
            try {
                val input = java.io.FileInputStream(f)
                val out = ByteArrayOutputStream()
                val data = ByteArray(16384)
                var n: Int
                while (input.read(data).also { n = it } > 0) out.write(data, 0, n)
                input.close()
                return decodeBytes(out.toByteArray(), reqW)
            } catch (ignored: Throwable) {
            }
        }
        return null
    }

    private fun download(url: String, reqW: Int): Bitmap? {
        var c: HttpURLConnection? = null
        try {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = TIMEOUT
            c.readTimeout = TIMEOUT
            c.setRequestProperty("User-Agent", RedFruitUserAgent.app())
            val input = c.inputStream

            // 一次读进内存再解码：海报通常 40–120KB，分两次请求反而更慢
            val bos = ByteArrayOutputStream(64 * 1024)
            val buf = ByteArray(16 * 1024)
            var n: Int
            while (input.read(buf).also { n = it } >= 0) {
                if (bos.size() + n > 4 * 1024 * 1024) throw IOException("Image too large")
                bos.write(buf, 0, n)
            }
            input.close()
            val data = bos.toByteArray()

            val bmp = decodeBytes(data, reqW)
            if (bmp != null) saveDiskBytes(url, data)
            if (bmp == null) {
                android.util.Log.w("HGIMG", "decode fail len=" + data.size + " magic=" + hex(data, 16))
            }
            return bmp
        } catch (t: Throwable) {
            android.util.Log.w("HGIMG", "net fail " + t.javaClass.simpleName + " " + t.message + " url=" + url)
            return null
        } finally {
            c?.disconnect()
        }
    }

    private fun hex(d: ByteArray, n: Int): String {
        val sb = StringBuilder()
        for (i in 0 until Math.min(n, d.size)) {
            sb.append(Character.forDigit((d[i].toInt() shr 4) and 0xF, 16))
                .append(Character.forDigit(d[i].toInt() and 0xF, 16))
        }
        return sb.toString()
    }

    /**
     * 封面是 HEIC（服务端只给这一个格式，改后缀签名会失效）。
     * 先走 BitmapFactory；失败再用 ImageDecoder —— 后者在部分机型上
     * 走的是更完整的 HEIF 解码通道，两者互补。
     */
    private fun decodeBytes(data: ByteArray, reqW: Int): Bitmap? {
        try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, o)
            var sample = 1
            if (reqW > 0 && o.outWidth > 0) {
                while (o.outWidth / (sample * 2) >= reqW) sample *= 2
            }
            val o2 = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
                inDither = false
            }
            val b = BitmapFactory.decodeByteArray(data, 0, data.size, o2)
            if (b != null) return b
        } catch (ignored: Throwable) {
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) return Api28.decode(data, reqW)
        return null
    }

    /** Keep new platform types out of the class verified on Android 6/7 TVs. */
    private object Api28 {
        fun decode(data: ByteArray, reqW: Int): Bitmap? {
            try {
                val src = android.graphics.ImageDecoder.createSource(ByteBuffer.wrap(data))
                return android.graphics.ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    if (reqW > 0 && w > reqW * 2) {
                        val s = reqW.toFloat() / w
                        decoder.setTargetSize(reqW, Math.max(1, (h * s).toInt()))
                    }
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setMemorySizePolicy(android.graphics.ImageDecoder.MEMORY_POLICY_LOW_RAM)
                }
            } catch (t: Throwable) {
                android.util.Log.w("HGIMG", "ImageDecoder fail " + t.javaClass.simpleName + " " + t.message)
            }
            return null
        }
    }

    // ------------------------------------------------------------ 磁盘

    private fun dir(): File {
        val d = File(App.ctx().cacheDir, "img")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun md5(s: String): String {
        try {
            val r = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder()
            for (b in r) sb.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16))
                .append(Character.forDigit(b.toInt() and 0xF, 16))
            return sb.toString()
        } catch (t: Throwable) {
            return Integer.toHexString(s.hashCode())
        }
    }

    private fun diskFile(url: String): File = File(dir(), md5(url.replace("http://", "").replace("https://", "")))

    /** 图片缓存保存服务端原图，不把卡片尺寸的降采样图片写回。 */
    private fun saveDiskBytes(url: String, data: ByteArray) {
        val f = diskFile(url)
        val tmp = File(f.absolutePath + ".t")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(data)
                out.flush()
            }
        } catch (ignored: Throwable) {
            tmp.delete()
            return
        }
        if (!tmp.renameTo(f)) tmp.delete()
        trimAsync()
    }

    @Volatile
    private var lastTrim: Long = 0

    private fun trimAsync() {
        val now = System.currentTimeMillis()
        if (now - lastTrim < 30000) return
        lastTrim = now
        App.io().execute {
            val fs = dir().listFiles() ?: return@execute
            if (fs.isEmpty()) return@execute
            var total = 0L
            for (f in fs) total += f.length()
            if (total <= DISK_MAX) return@execute
            Arrays.sort(fs) { a, b -> java.lang.Long.compare(a.lastModified(), b.lastModified()) }
            for (f in fs) {
                if (total <= DISK_MAX) break
                val len = f.length()
                if (f.delete()) total -= len
            }
        }
    }

    @JvmStatic
    fun trimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        ) MEM.evictAll()
        else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) MEM.trimToSize(MEM.maxSize() / 2)
    }

    @JvmStatic
    fun clearMemory() { MEM.evictAll() }

    @JvmStatic
    fun clearDisk() {
        val fs = dir().listFiles() ?: return
        for (f in fs) f.delete()
    }

    @JvmStatic
    fun diskBytes(): Long {
        val fs = dir().listFiles() ?: return 0
        var total = 0L
        for (f in fs) total += f.length()
        return total
    }

    @JvmStatic
    fun memoryCount(): Int = MEM.snapshot().size

    @JvmStatic
    fun memoryBytes(): Long = MEM.size() * 1024L

    @JvmStatic
    fun stat(): String {
        val fs = dir().listFiles()
        var total = 0L
        if (fs != null) for (f in fs) total += f.length()
        return "图片缓存 " + (total / 1024 / 1024) + " MB · 内存图片 " + MEM.snapshot().size + " 张（" + (MEM.size() / 1024) + " MB）"
    }
}
