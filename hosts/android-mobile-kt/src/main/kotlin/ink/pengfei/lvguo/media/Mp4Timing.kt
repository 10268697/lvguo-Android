package ink.pengfei.lvguo.media

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.math.BigInteger

/** Equal-length movie-clock normalization for legacy Android MP4 extractors. */
object Mp4Timing {
    private fun u32(d: ByteArray, p: Int): Long =
        ((d[p].toLong() and 255L) shl 24) or ((d[p + 1].toLong() and 255L) shl 16) or
            ((d[p + 2].toLong() and 255L) shl 8) or (d[p + 3].toLong() and 255L)

    private fun value(d: ByteArray, p: Int, width: Int): Long {
        var n = 0L
        for (i in 0 until width) n = (n shl 8) or (d[p + i].toLong() and 255L)
        return n
    }

    private fun put(d: ByteArray, p: Int, width: Int, number: Long) {
        var n = number
        for (i in width - 1 downTo 0) {
            d[p + i] = n.toByte()
            n = n ushr 8
        }
    }

    private class Box(val p: Int, val end: Int, val type: String)

    private fun boxes(d: ByteArray, p0: Int, end: Int): MutableList<Box> {
        val out = mutableListOf<Box>()
        var p = p0
        while (p < end) {
            if (p + 8 > end) throw IOException("Incomplete MP4 box")
            val n = u32(d, p)
            if (n < 8 || n > end - p) throw IOException("Unsupported MP4 box")
            out.add(Box(p + 8, p + n.toInt(), String(d, p + 4, 4, Charsets.US_ASCII)))
            p += n.toInt()
        }
        return out
    }

    private fun child(d: ByteArray, b: Box, type: String): Box? {
        for (c in boxes(d, b.p, b.end)) if (type == c.type) return c
        return null
    }

    private fun requireBox(b: Box, p: Int, width: Int) {
        if (p < b.p || p + width > b.end) throw IOException("Incomplete MP4 timing")
    }

    private fun scale(d: ByteArray, b: Box, p: Int, width: Int, from: Long, to: Long) {
        requireBox(b, p, width)
        val n = value(d, p, width)
        if (n == -1L || (width == 4 && n == 0xffffffffL)) return
        if (n < 0) throw IOException("Unsupported MP4 duration")
        val result = BigInteger.valueOf(n).multiply(BigInteger.valueOf(to))
            .add(BigInteger.valueOf(from / 2)).divide(BigInteger.valueOf(from))
        if (result.bitLength() > if (width == 4) 32 else 63) throw IOException("MP4 duration overflow")
        put(d, p, width, result.toLong())
    }

    /** Change movie units only; track timestamps, samples and edit media_time stay intact. */
    @JvmStatic
    fun normalize(metadata: ByteArray): Boolean {
        try {
            val d = metadata.clone()
            val top = boxes(d, 0, d.size)
            if (top.size != 1 || top[0].type != "moov") return false
            val moov = top[0]
            val movie = child(d, moov, "mvhd") ?: return false
            val mvVersion = d[movie.p].toInt() and 255
            if (mvVersion > 1) return false
            val clock = movie.p + if (mvVersion == 1) 20 else 12
            requireBox(movie, clock, 4)
            val from = u32(d, clock)
            var to = 0L
            for (track in boxes(d, moov.p, moov.end)) {
                if (track.type != "trak") continue
                val mdia = child(d, track, "mdia") ?: continue
                val h = child(d, mdia, "hdlr") ?: continue
                val m = child(d, mdia, "mdhd") ?: continue
                requireBox(h, h.p + 8, 4)
                if (String(d, h.p + 8, 4, Charsets.US_ASCII) != "soun") continue
                val ver = d[m.p].toInt() and 255
                if (ver > 1) return false
                val pos = m.p + if (ver == 1) 20 else 12
                requireBox(m, pos, 4)
                val rate = u32(d, pos)
                if (to != 0L && to != rate) return false
                to = rate
            }
            if (from == 0L || to == 0L || from == to) return false
            scale(d, movie, clock + 4, if (mvVersion == 1) 8 else 4, from, to)
            put(d, clock, 4, to)
            for (track in boxes(d, moov.p, moov.end)) {
                if (track.type != "trak") continue
                val tk = child(d, track, "tkhd")
                if (tk != null) {
                    val ver = d[tk.p].toInt() and 255
                    if (ver > 1) return false
                    scale(d, tk, tk.p + if (ver == 1) 28 else 20, if (ver == 1) 8 else 4, from, to)
                }
                val edits = child(d, track, "edts") ?: continue
                val el = child(d, edits, "elst") ?: continue
                val ver = d[el.p].toInt() and 255
                if (ver > 1) return false
                requireBox(el, el.p, 8)
                val count = u32(d, el.p + 4)
                val step = if (ver == 1) 20 else 12
                if (count > (el.end - el.p - 8) / step) return false
                for (i in 0 until count.toInt()) scale(d, el, el.p + 8 + i * step, if (ver == 1) 8 else 4, from, to)
            }
            System.arraycopy(d, 0, metadata, 0, d.size)
            return true
        } catch (ignored: Exception) {
            return false
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun normalizeFile(file: File) {
        RandomAccessFile(file, "rw").use { io ->
            var at = 0L
            while (at + 8 <= io.length()) {
                io.seek(at)
                var size = io.readInt().toLong() and 0xffffffffL
                val type = io.readInt()
                var head = 8
                if (size == 1L) {
                    size = io.readLong()
                    head = 16
                }
                if (size == 0L) size = io.length() - at
                if (size < head || size > io.length() - at) return
                if (type == 0x6d6f6f76) {
                    if (size > 8 * 1024 * 1024) return
                    val data = ByteArray(size.toInt())
                    io.seek(at)
                    io.readFully(data)
                    if (normalize(data)) {
                        io.seek(at)
                        io.write(data)
                    }
                    return
                }
                at += size
            }
        }
    }
}
