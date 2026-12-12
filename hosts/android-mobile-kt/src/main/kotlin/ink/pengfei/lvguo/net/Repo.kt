package ink.pengfei.lvguo.net

import ink.pengfei.lvguo.core.CoreBridge
import ink.pengfei.lvguo.model.Episode
import ink.pengfei.lvguo.model.Gear
import ink.pengfei.lvguo.model.Series
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.HashMap
import java.util.HashSet
import java.util.LinkedHashMap

/** 剧集榜单、详情、分季与播放地址外观类（全部由单一 liblvguo_core.so 提供能力）。 */
object Repo {
    @JvmField val BOARD_HOT = "ranklist_hot_play_sc"
    @JvmField val BOARD_RECOMMEND = "ranklist_hot_sc"
    @JvmField val BOARD_NEW = "ranklist_new_rank_sc"
    @JvmField val TAB_VIDEO = "26"
    @JvmField val DEFAULT_CELL = "7470092475068071998"
    @JvmField val DEVICE_LEVEL_H265 = 2

    private const val MAX_MEM_CACHE = 256

    private fun <V> lru(limit: Int) = object : LinkedHashMap<String, V>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean = size > limit
    }

    private val DETAIL_CACHE = lru<Detail>(MAX_MEM_CACHE)
    private val SEASON_CACHE = lru<List<Season>>(MAX_MEM_CACHE)
    private val PLAY_CACHE = lru<List<Gear>>(96)
    private val PLAY_CACHE_TS = HashMap<String, Long>()
    private val FRESH_PLAY_VIDS = HashSet<String>()
    private const val PLAY_CACHE_TTL_MS = 60_000L

    class Detail {
        @JvmField var title = ""
        @JvmField var cover = ""
        @JvmField var intro = ""
        @JvmField var episodeCount = 0
        @JvmField var multiSeason = false
        @JvmField var seasonIndex = 0
        @JvmField var relatedAlbumId = ""
        @JvmField var payType = -1
        @JvmField var rating = ""
        @JvmField var heatText = ""
        @JvmField var hotTag = ""
        @JvmField var playCount = 0L
        @JvmField val actors = mutableListOf<String>()
        @JvmField val episodes = mutableListOf<Episode>()

        fun free(): Boolean = payType == -1 || payType == 0
    }

    class Season {
        @JvmField var id = ""
        @JvmField var title = ""
        @JvmField var cover = ""
        @JvmField var number = 0
        @JvmField var episodes = 0
    }

    @JvmStatic
    fun parseSeriesList(arr: JSONArray?): MutableList<Series> {
        val out = mutableListOf<Series>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val s = Series()
            s.seriesId = o.optString("id")
            if (s.seriesId!!.isEmpty()) s.seriesId = o.optString("seriesId")
            s.title = o.optString("title")
            s.cover = o.optString("cover")
            s.episodeCount = o.optInt("episodes", o.optInt("episodeCount"))
            s.playCount = o.optLong("plays", o.optLong("playCount"))
            s.intro = o.optString("intro")
            s.category = o.optString("category")
            s.firstVid = o.optString("firstVid")
            s.rank = o.optInt("rank")
            s.showRank = s.rank > 0
            if (s.seriesId!!.isNotEmpty()) out.add(s)
        }
        return out
    }

    @JvmStatic
    @Throws(Exception::class)
    fun rank(board: String?, cellId: String?, limit: Int): MutableList<Series> {
        val p = JSONObject()
            .put("board", if (board.isNullOrEmpty()) BOARD_RECOMMEND else board)
            .put("offset", 0)
        val res = CoreBridge.call("rank", p)
        val list = parseSeriesList(res?.optJSONArray("items"))
        Catalog.merge(list)
        if (limit > 0 && list.size > limit) return ArrayList(list.subList(0, limit))
        return list
    }

    @JvmStatic
    @Synchronized
    fun cachedDetail(seriesId: String?): Detail? = seriesId?.let { DETAIL_CACHE[it] }

    @JvmStatic
    @Synchronized
    fun memoryDetail(seriesId: String?): Detail? = cachedDetail(seriesId)

    @JvmStatic
    @Throws(Exception::class)
    fun detail(seriesId: String?): Detail = fetchDetail(seriesId, false)

    @JvmStatic
    @Throws(Exception::class)
    fun retryDetail(seriesId: String?): Detail = fetchDetail(seriesId, true)

    @Throws(Exception::class)
    private fun fetchDetail(seriesId: String?, bypassMem: Boolean): Detail {
        if (seriesId.isNullOrEmpty()) throw IllegalArgumentException("剧集 ID 为空")
        if (!bypassMem) {
            val hit = memoryDetail(seriesId)
            if (hit != null && hit.episodes.isNotEmpty()) return hit
        }
        val resp = CoreBridge.call("detail", JSONObject().put("id", seriesId).put("lite", true))
        val o = resp?.optJSONObject("detail") ?: throw IOException("详情数据为空")
        val d = Detail()
        d.title = o.optString("title")
        d.cover = o.optString("cover")
        d.intro = o.optString("intro")
        d.episodeCount = o.optInt("count")
        d.rating = o.optString("rating")
        d.heatText = o.optString("heat")
        d.hotTag = o.optString("tag")
        d.playCount = o.optLong("plays")
        d.multiSeason = o.optBoolean("multiSeason")
        d.seasonIndex = o.optInt("seasonIndex")
        d.relatedAlbumId = o.optString("relatedAlbumId")
        val acts = o.optJSONArray("actors")
        if (acts != null) {
            for (i in 0 until acts.length()) {
                val a = acts.optString(i).trim()
                if (a.isNotEmpty()) d.actors.add(a)
            }
        }
        val eps = o.optJSONArray("episodes")
        if (eps != null) {
            for (i in 0 until eps.length()) {
                val eo = eps.optJSONObject(i) ?: continue
                val e = Episode()
                e.index = eo.optInt("index", i + 1)
                e.title = eo.optString("title")
                e.vid = eo.optString("vid")
                e.durationSec = eo.optInt("duration")
                e.cover = eo.optString("cover")
                if (!e.vid.isNullOrEmpty()) d.episodes.add(e)
            }
        }
        if (d.episodeCount <= 0) d.episodeCount = d.episodes.size
        synchronized(this) { DETAIL_CACHE[seriesId] = d }
        return d
    }

    @JvmStatic
    fun prefetch(seriesIds: Collection<String>?): MutableMap<String, Detail> {
        val out = LinkedHashMap<String, Detail>()
        if (seriesIds == null) return out
        for (id in seriesIds) {
            if (id.isEmpty()) continue
            try { out[id] = detail(id) } catch (ignored: Exception) {}
        }
        return out
    }

    @JvmStatic
    @Throws(Exception::class)
    fun seasons(seriesId: String?, albumId: String?): MutableList<Season> = fetchSeasons(seriesId, false)

    @JvmStatic
    @Throws(Exception::class)
    fun seasonsQuick(seriesId: String?, albumId: String?): MutableList<Season> = fetchSeasons(seriesId, true)

    @JvmStatic
    @Synchronized
    fun cachedSeasonsQuick(seriesId: String?, albumId: String?): List<Season>? = seriesId?.let { SEASON_CACHE[it] }

    @Throws(Exception::class)
    private fun fetchSeasons(seriesId: String?, quick: Boolean): MutableList<Season> {
        val res = CoreBridge.call(
            "seasons",
            JSONObject().put("id", seriesId ?: "").put("quick", quick)
        )
        val arr = res?.optJSONArray("items")
        val out = mutableListOf<Season>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val s = Season()
                s.id = o.optString("id")
                s.title = o.optString("title")
                s.cover = o.optString("cover")
                s.number = o.optInt("number")
                s.episodes = o.optInt("episodes")
                if (s.id.isNotEmpty()) out.add(s)
            }
        }
        if (out.isNotEmpty() && seriesId != null) {
            synchronized(this) { SEASON_CACHE[seriesId] = out }
        }
        return out
    }

    @JvmStatic
    @Synchronized
    fun invalidatePlay(vid: String?) {
        if (!vid.isNullOrEmpty()) {
            PLAY_CACHE.remove(vid)
            PLAY_CACHE_TS.remove(vid)
            FRESH_PLAY_VIDS.add(vid)
        }
    }

    @JvmStatic
    fun refreshPlaybackProfile(vid: String?) { invalidatePlay(vid) }

    @JvmStatic
    @Synchronized
    fun memoryPlay(vid: String?, deviceLevel: Int): List<Gear>? {
        if (vid == null) return null
        val cachedAt = PLAY_CACHE_TS[vid]
        if (cachedAt == null || android.os.SystemClock.elapsedRealtime() - cachedAt >= PLAY_CACHE_TTL_MS) {
            PLAY_CACHE.remove(vid)
            PLAY_CACHE_TS.remove(vid)
            return null
        }
        return PLAY_CACHE[vid]
    }

    @JvmStatic
    @Throws(Exception::class)
    fun play(vid: String?, deviceLevel: Int): MutableList<Gear> {
        if (vid.isNullOrEmpty()) return mutableListOf()
        val forceFresh: Boolean
        synchronized(this) { forceFresh = FRESH_PLAY_VIDS.remove(vid) }
        val req = JSONObject().put("vid", vid)
        if (forceFresh) req.put("fresh", true)
        val res = CoreBridge.call("play", req)
        val arr = res?.optJSONArray("gears")
        val out = mutableListOf<Gear>()
        val base = CoreBridge.mediaBaseUrl()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val g = Gear()
                g.definition = o.optString("definition", "720p")
                g.codec = o.optString("codec", "h264")
                g.width = o.optInt("width")
                g.height = o.optInt("height")
                g.size = o.optLong("size")
                g.encrypted = false // 解密工作已由 liblvguo_core.so 本地流媒体服务完成
                g.mainUrl = buildMediaUrl(base, vid, g.definition)
                out.add(g)
            }
        }
        if (out.isEmpty()) {
            val fallbackUrl = res?.optString("mediaUrl") ?: ""
            if (fallbackUrl.isNotEmpty()) {
                val g = Gear()
                g.definition = res?.optString("definition", "720p")
                g.codec = "h264"
                g.width = res?.optInt("width", 720) ?: 720
                g.height = res?.optInt("height", 1280) ?: 1280
                g.encrypted = false
                g.mainUrl = fallbackUrl
                out.add(g)
            }
        }
        synchronized(this) {
            if (out.isNotEmpty()) {
                PLAY_CACHE[vid] = out
                PLAY_CACHE_TS[vid] = android.os.SystemClock.elapsedRealtime()
            }
        }
        return out
    }

    private fun buildMediaUrl(base: String?, vid: String?, definition: String?): String {
        if (base.isNullOrEmpty()) return ""
        return try {
            val q = URLEncoder.encode(definition ?: "720p", StandardCharsets.UTF_8.name())
            "$base/media/$vid.mp4?q=$q"
        } catch (e: Exception) {
            "$base/media/$vid.mp4"
        }
    }

    @JvmStatic
    fun pickGear(gears: List<Gear>?, prefer: String?, maxShortSide: Int): Gear? {
        if (gears.isNullOrEmpty()) return null
        val allowed = gears.filter { it != null && it.shortSide() <= maxShortSide }.toMutableList()
        if (allowed.isEmpty()) allowed.addAll(gears)

        if (!prefer.isNullOrEmpty()) {
            val exact = allowed.filter { prefer == it.definition }.minByOrNull { it.codecRank() }
            if (exact != null) return exact
        }

        var best: Gear? = null
        for (g in allowed) {
            if (best == null) { best = g; continue }
            if (g.shortSide() > best!!.shortSide() ||
                (g.shortSide() == best!!.shortSide() && g.codecRank() < best!!.codecRank())
            ) best = g
        }
        return best
    }
}
