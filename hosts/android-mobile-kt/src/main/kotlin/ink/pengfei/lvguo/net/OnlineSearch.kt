package ink.pengfei.lvguo.net

import ink.pengfei.lvguo.core.CoreBridge
import ink.pengfei.lvguo.model.Series
import org.json.JSONArray
import org.json.JSONObject
import java.util.LinkedHashMap

/** 在线搜索与联想词接口（统一委托给 CoreBridge）。 */
object OnlineSearch {
    class Page {
        @JvmField val items = mutableListOf<Series>()
        @JvmField var number = 0
        @JvmField var total = 0
        @JvmField var more = false
    }

    class SuggestResult {
        @JvmField val words = mutableListOf<String>()
        @JvmField val series = mutableListOf<Series>()
    }

    private const val SUGGEST_TTL_MS = 120_000L
    private const val SUGGEST_CACHE_MAX = 24
    private class CacheEntry(val at: Long, val value: SuggestResult)

    private val SUGGEST_CACHE = object : LinkedHashMap<String, CacheEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean = size > SUGGEST_CACHE_MAX
    }

    @JvmStatic
    @Throws(Exception::class)
    fun suggestRich(query: String?): SuggestResult {
        val out = SuggestResult()
        if (query == null || query.trim().isEmpty()) return out
        val q = query.trim()
        val key = q.lowercase()
        val now = System.currentTimeMillis()
        synchronized(SUGGEST_CACHE) {
            val hit = SUGGEST_CACHE[key]
            if (hit != null && now - hit.at <= SUGGEST_TTL_MS) return hit.value
        }
        val data = CoreBridge.call("suggest", JSONObject().put("q", q)) ?: return out
        val arr = data.optJSONArray("items")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val w = arr.optString(i).trim()
                if (w.isNotEmpty()) out.words.add(w)
            }
        }
        val parsed = Repo.parseSeriesList(data.optJSONArray("series"))
        if (parsed.isNotEmpty()) {
            out.series.addAll(parsed)
            Catalog.merge(parsed)
        }
        if (out.words.isNotEmpty() || out.series.isNotEmpty()) {
            synchronized(SUGGEST_CACHE) { SUGGEST_CACHE[key] = CacheEntry(now, out) }
        }
        return out
    }

    @JvmStatic
    @Throws(Exception::class)
    fun suggest(query: String?): MutableList<String> = suggestRich(query).words

    @JvmStatic
    @Throws(Exception::class)
    fun page(query: String?, number: Int): Page {
        val p = JSONObject()
            .put("q", query?.trim() ?: "")
            .put("page", Math.max(1, number))
        val data = CoreBridge.call("search", p)
        val page = Page()
        page.number = data?.optInt("page", Math.max(1, number)) ?: Math.max(1, number)
        page.total = data?.optInt("total", 0) ?: 0
        page.more = data?.optBoolean("more", false) ?: false
        val parsed = Repo.parseSeriesList(data?.optJSONArray("items"))
        page.items.addAll(parsed)
        Catalog.merge(parsed)
        return page
    }
}
