package ink.pengfei.lvguo.model

import java.util.Locale

/** 清晰度档位 */
class Gear {
    @JvmField var definition: String? = null
    @JvmField var codec: String? = null
    @JvmField var fps: Float = 0f
    @JvmField var width: Int = 0
    @JvmField var height: Int = 0
    @JvmField var size: Long = 0L
    @JvmField var mainUrl: String? = null
    @JvmField var backupUrl: String? = null
    @JvmField val backupUrls: MutableList<String> = ArrayList()
    @JvmField var expiresAtMillis: Long = 0L
    @JvmField var encrypted: Boolean = false
    @JvmField var spadeA: String? = null
    @JvmField var kid: String? = null

    /** 短剧是竖屏，720p 的短边才是 720，取短边做清晰度度量。 */
    fun shortSide(): Int {
        val side = minOf(width, height)
        if (side > 0) return side
        definition?.let {
            val m = Regex("(\\d{3,4})").find(it)
            if (m != null) return m.groupValues[1].toIntOrNull() ?: 0
        }
        return 0
    }

    fun isH264(): Boolean {
        val c = codec.orEmpty().lowercase(Locale.US).trim()
        return c == "h264" || c == "avc" || c == "avc1" || c.contains("h.264")
    }

    fun isH265(): Boolean {
        val c = codec.orEmpty().lowercase(Locale.US).trim()
        return c == "h265" || c == "hevc" || c.contains("h.265")
    }

    fun isProprietary(): Boolean {
        val c = codec.orEmpty().lowercase(Locale.US)
        return c.contains("bytevc") || c.contains("bvc") || c.contains("vvc")
    }

    /** 数字越小越优先：H.264 > H.265 > 未知 > ByteVC。 */
    fun codecRank(): Int = when {
        isH264() -> 0
        isH265() -> 1
        isProprietary() -> 3
        else -> 2
    }
}
