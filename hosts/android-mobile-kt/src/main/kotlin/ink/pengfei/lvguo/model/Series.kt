package ink.pengfei.lvguo.model

import java.util.Locale

/** 剧（系列） */
class Series {
    @JvmField var seriesId: String? = null
    @JvmField var title: String? = null
    @JvmField var episodeCount: Int = 0
    @JvmField var playCount: Long = 0L
    @JvmField var cover: String? = null
    @JvmField var intro: String? = null
    @JvmField var rank: Int = 0
    @JvmField var showRank: Boolean = false
    @JvmField var category: String? = null
    @JvmField var actors: String? = null
    @JvmField var firstVid: String? = null
    @JvmField var durationSec: Int = 0

    fun playText(): String {
        if (playCount <= 0) return ""
        if (playCount >= 100_000_000L) {
            return String.format(Locale.US, "%.1f亿次播放", playCount / 100_000_000.0)
        }
        if (playCount >= 10_000L) {
            return String.format(Locale.US, "%.1f万次播放", playCount / 10_000.0)
        }
        return "$playCount 次播放"
    }

    fun epText(): String = if (episodeCount > 0) "全${episodeCount}集" else ""
}
