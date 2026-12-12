package ink.pengfei.lvguo.net

import ink.pengfei.lvguo.model.Series
import java.util.LinkedHashMap
import java.util.Locale

/** 轻量内存剧集索引缓存，供详情/历史页面快速回填标签与标题。 */
object Catalog {
    private val CACHE = object : LinkedHashMap<String, Series>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Series>?): Boolean = size > 600
    }

    @JvmStatic
    @Synchronized
    fun merge(items: List<Series>?) {
        if (items == null) return
        for (s in items) {
            if (s.seriesId != null && s.seriesId!!.isNotEmpty()) {
                CACHE[s.seriesId!!] = s
            }
        }
        while (CACHE.size > 600) {
            val oldest = CACHE.keys.iterator().next()
            CACHE.remove(oldest)
        }
    }

    @JvmStatic
    @Synchronized
    fun cached(): List<Series> = ArrayList(CACHE.values)

    @JvmStatic
    fun stale(): Boolean = CACHE.isEmpty()

    @JvmStatic
    fun refresh(): List<Series> = try {
        val list = Repo.rank(Repo.BOARD_RECOMMEND, Repo.DEFAULT_CELL, 40)
        merge(list)
        list
    } catch (e: Exception) {
        cached()
    }

    @JvmStatic
    fun warm() { refresh() }

    @JvmStatic
    fun search(src: List<Series>?, query: String?): List<Series> {
        val out = mutableListOf<Series>()
        if (src == null || query == null) return out
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return out
        for (s in src) {
            val hay = ((s.title ?: "") + " " + (s.category ?: "") + " " + (s.actors ?: ""))
                .lowercase(Locale.ROOT)
            if (hay.contains(q)) out.add(s)
        }
        return out
    }
}
