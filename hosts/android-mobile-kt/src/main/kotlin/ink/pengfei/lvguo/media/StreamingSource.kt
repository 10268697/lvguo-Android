package ink.pengfei.lvguo.media

import android.media.MediaDataSource
import ink.pengfei.lvguo.net.RedFruitUserAgent
import ink.pengfei.lvguo.model.Gear
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Collections
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/** HTTP range reads with bounded block cache and per-sample CENC decryption. */
class StreamingSource(private val gear: Gear, private val progress: Progress?) : MediaDataSource() {
    fun interface Progress { fun received(bytes: Long) }

    @Volatile private var size: Long = gear.size
    @Volatile private var closed = false
    @Volatile private var preferBackup = false
    @Volatile private var lastReadFailureAt = 0L

    private val networkNanos = AtomicLong()
    private val cryptoNanos = AtomicLong()
    private val readNanos = AtomicLong()
    private val fetchCount = AtomicLong()
    private val receivedBytesCounter = AtomicLong()
    private val active = Collections.newSetFromMap(ConcurrentHashMap<HttpURLConnection, Boolean>())
    private val requests = ConcurrentHashMap<Long, FutureTask<ByteArray>>()

    private var timingHeader: ByteArray? = null
    private var timingOffset = 0L
    private val blocks = object : LinkedHashMap<Long, ByteArray>(20, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean = size > 16
    }

    @Throws(Exception::class)
    constructor(gear: Gear) : this(gear, null)

    init {
        try {
            block(0)
            if (size <= 0) throw IOException("视频长度不可用")
            if (android.os.Build.VERSION.SDK_INT <= 28) {
                var at = 0L
                var found = false
                for (n in 0 until 64) {
                    if (at + 8 > size) break
                    val h = ByteArray(16)
                    val count = readRaw(at, h, 0, Math.min(16L, size - at).toInt())
                    if (count < 8) break
                    var box = u32(h, 0)
                    var header = 8
                    if (box == 1L) {
                        box = (u32(h, 8) shl 32) or u32(h, 12)
                        header = 16
                    }
                    if (box == 0L) box = size - at
                    if (box < header || at + box > size) throw IOException("视频索引损坏")
                    if (h[4] == 'm'.code.toByte() && h[5] == 'o'.code.toByte() &&
                        h[6] == 'o'.code.toByte() && h[7] == 'v'.code.toByte()
                    ) {
                        if (box > 8 * 1024 * 1024) throw IOException("视频索引过大")
                        val metadata = ByteArray(box.toInt())
                        if (readRaw(at, metadata, 0, metadata.size) != metadata.size) throw EOFException()
                        if (Mp4Timing.normalize(metadata)) {
                            timingHeader = metadata
                            timingOffset = at
                            android.util.Log.i("TVPlayback", "Normalized legacy MP4 movie clock")
                        }
                        found = true
                        break
                    }
                    at += box
                }
                if (!found) throw IOException("未找到视频索引")
                for (entry in blocks.entries) decrypt(entry.key, entry.value)
            }
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    fun failedRecently(windowMs: Long): Boolean {
        val at = lastReadFailureAt
        return at > 0 && android.os.SystemClock.elapsedRealtime() - at <= windowMs
    }

    companion object {
        private const val BLOCK = 256 * 1024
        private const val AHEAD_BLOCKS = 3
        private val AHEAD = ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            LinkedBlockingQueue<Runnable>(6)) { r ->
            Thread(r, "VideoReadAhead").apply { priority = Thread.MIN_PRIORITY; isDaemon = true }
        }
        private val CLOSER = ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            LinkedBlockingQueue<Runnable>(32)) { r -> Thread(r, "VideoConnectionClose").apply { isDaemon = true } }

        private fun u32(b: ByteArray, at: Int): Long =
            ((b[at].toLong() and 255L) shl 24) or ((b[at + 1].toLong() and 255L) shl 16) or
                ((b[at + 2].toLong() and 255L) shl 8) or (b[at + 3].toLong() and 255L)

        private fun addCandidate(urls: MutableList<String>, value: String?) {
            if (!value.isNullOrEmpty() && !urls.contains(value)) urls.add(value)
        }
    }

    @Throws(IOException::class)
    private fun block(number: Long): ByteArray {
        checkOpen()
        synchronized(blocks) { blocks[number]?.let { return it } }
        val created = FutureTask<ByteArray> { loadBlock(number) }
        val previous = requests.putIfAbsent(number, created)
        val task = previous ?: created
        try {
            task.run()
            return task.get(15, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            task.cancel(true)
            throw SocketTimeoutException("视频分段读取超时")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        } catch (e: CancellationException) {
            throw IOException("视频已关闭", e)
        } catch (e: ExecutionException) {
            throw IOException("视频分段读取失败", e.cause)
        } finally {
            requests.remove(number, task)
        }
    }

    @Throws(IOException::class)
    private fun checkOpen() {
        if (closed || Thread.currentThread().isInterrupted) throw InterruptedIOException("视频读取已取消")
    }

    @Throws(IOException::class)
    private fun decrypt(number: Long, data: ByteArray) {
        val header = timingHeader ?: return
        val pos = number * BLOCK
        val left = Math.max(pos, timingOffset)
        val right = Math.min(pos + data.size, timingOffset + header.size)
        if (left < right) System.arraycopy(header, (left - timingOffset).toInt(), data, (left - pos).toInt(), (right - left).toInt())
    }

    @Throws(IOException::class)
    private fun loadBlock(number: Long): ByteArray {
        synchronized(blocks) { blocks[number]?.let { return it } }
        var error: IOException? = null
        val urls = mutableListOf<String>()
        if (preferBackup) { addBackupCandidates(urls); addCandidate(urls, gear.mainUrl) }
        else { addCandidate(urls, gear.mainUrl); addBackupCandidates(urls) }
        for (url in urls) {
            checkOpen()
            if (url.isEmpty()) continue
            try {
                val data: ByteArray
                val start = System.nanoTime()
                fetchCount.incrementAndGet()
                try { data = fetch(url, number * BLOCK) } finally { networkNanos.addAndGet(System.nanoTime() - start) }
                checkOpen()
                decrypt(number, data)
                synchronized(blocks) { checkOpen(); blocks[number] = data }
                preferBackup = url != gear.mainUrl
                return data
            } catch (e: IOException) { error = e }
        }
        throw error ?: IOException("视频地址为空")
    }

    private fun addBackupCandidates(urls: MutableList<String>) {
        for (url in gear.backupUrls) addCandidate(urls, url)
        addCandidate(urls, gear.backupUrl)
    }

    @Throws(IOException::class)
    private fun fetch(url: String, begin: Long): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        active.add(c)
        c.connectTimeout = 5000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", RedFruitUserAgent.video())
        var end = begin + BLOCK - 1
        if (size > 0) end = Math.min(end, size - 1)
        c.setRequestProperty("Range", "bytes=$begin-$end")
        try {
            checkOpen()
            val status = c.responseCode
            if (status != 206 && status != 200) throw IOException("视频 HTTP $status")
            val range = c.getHeaderField("Content-Range")
            if (range != null && range.contains("/")) {
                try { size = range.substring(range.lastIndexOf('/') + 1).toLong() } catch (ignored: NumberFormatException) {}
            } else if (status == 200 && c.contentLength > 0) size = c.contentLength.toLong()
            c.inputStream.use { input ->
                ByteArrayOutputStream(BLOCK).use { out ->
                    if (status == 200 && begin > 0) {
                        var skipped = 0L
                        while (skipped < begin) {
                            checkOpen()
                            var n = input.skip(begin - skipped)
                            if (n <= 0) { if (input.read() < 0) throw EOFException(); n = 1 }
                            skipped += n
                        }
                    }
                    val buffer = ByteArray(32768)
                    var remaining = (end - begin + 1).toInt()
                    while (remaining > 0) {
                        checkOpen()
                        val n = input.read(buffer, 0, Math.min(buffer.size, remaining))
                        if (n < 0) break
                        val total = receivedBytesCounter.addAndGet(n.toLong())
                        progress?.received(total)
                        out.write(buffer, 0, n)
                        remaining -= n
                    }
                    if (out.size() == 0) throw EOFException("视频内容为空")
                    if (size > 0 && out.size() < Math.min(BLOCK, (size - begin).toInt())) throw EOFException("视频分段不完整")
                    return out.toByteArray()
                }
            }
        } finally {
            c.disconnect()
            active.remove(c)
        }
    }

    @Throws(IOException::class)
    private fun readRaw(pos: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        var done = 0
        while (done < count && pos + done < size) {
            val at = pos + done
            val data = block(at / BLOCK)
            val inside = (at % BLOCK).toInt()
            val n = Math.min(count - done, data.size - inside)
            if (n <= 0) break
            System.arraycopy(data, inside, buffer, offset + done, n)
            done += n
        }
        return done
    }

    @Synchronized
    @Throws(IOException::class)
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        checkOpen()
        if (position < 0) throw IOException("无效读取位置")
        if (size == 0) return 0
        if (position >= this.size) return -1
        val start = System.nanoTime()
        val count = try {
            readRaw(position, buffer, offset, size)
        } catch (error: IOException) {
            if (!closed) lastReadFailureAt = android.os.SystemClock.elapsedRealtime()
            throw error
        } finally {
            readNanos.addAndGet(System.nanoTime() - start)
        }
        if (count == 0) return -1
        readAhead((position + count - 1) / BLOCK + 1)
        return count
    }

    private fun readAhead(number: Long) {
        if (closed) return
        var at = number
        while (at < number + AHEAD_BLOCKS && at * BLOCK < size) {
            val next = at
            synchronized(blocks) { if (blocks.containsKey(next)) { at++; continue } }
            val task = FutureTask<ByteArray> { loadBlock(next) }
            if (requests.putIfAbsent(next, task) != null) { at++; continue }
            try {
                AHEAD.execute { try { task.run() } finally { requests.remove(next, task) } }
            } catch (ignored: RejectedExecutionException) {
                requests.remove(next, task)
            }
            at++
        }
    }

    /** Keep about 1 MiB of the next opening plus its index within the bounded cache. */
    @Throws(IOException::class)
    fun warmStart() {
        for (number in 1 until 4) {
            if (number.toLong() * BLOCK >= size) break
            block(number.toLong())
        }
    }

    fun stats(): String = "fetches=${fetchCount.get()} networkMs=${networkNanos.get() / 1000000} " +
        "cryptoMs=${cryptoNanos.get() / 1000000} readMs=${readNanos.get() / 1000000}"

    fun receivedBytes(): Long = receivedBytesCounter.get()

    override fun getSize(): Long = size

    override fun close() {
        closed = true
        for (task in requests.values) task.cancel(true)
        requests.clear()
        synchronized(blocks) { blocks.clear() }
        // Android HTTPS disconnect can write TLS shutdown bytes. Never do it on the UI thread.
        for (c in active) {
            try { CLOSER.execute { try { c.disconnect() } catch (ignored: RuntimeException) {} } }
            catch (ignored: RejectedExecutionException) {}
        }
    }
}
