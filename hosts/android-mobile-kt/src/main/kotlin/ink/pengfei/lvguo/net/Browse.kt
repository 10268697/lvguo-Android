package ink.pengfei.lvguo.net

import ink.pengfei.lvguo.core.CoreBridge
import ink.pengfei.lvguo.model.Series
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** 首页信息流、榜单、分类筛选与评论接口外观类（全部委托给 CoreBridge）。 */
object Browse {
    @JvmField val CH_RECOMMEND = "16"

    @Volatile private var cachedFilterGroups = JSONArray()
    @Volatile private var cachedChannels = mutableListOf<Array<String>>()

    class Result {
        @JvmField val items = mutableListOf<Series>()
        @JvmField var next = 0
        @JvmField var more = false
        @JvmField var session = ""
        @JvmField var selector: JSONObject? = null
    }

    @JvmStatic
    @Synchronized
    fun cachedFilters(): JSONArray = cachedFilterGroups

    @JvmStatic
    fun preloadFilters() {
        ink.pengfei.lvguo.App.io().execute {
            try { categoryOptions("all") } catch (ignored: Exception) {}
            try { page("all", Repo.BOARD_RECOMMEND, "", 0, "") } catch (ignored: Exception) {}
            try { if (Session.loggedIn()) forYou(CH_RECOMMEND, 0, true) } catch (ignored: Exception) {}
            try { page("all", Repo.BOARD_HOT, "", 0, "") } catch (ignored: Exception) {}
            try { page("all", Repo.BOARD_NEW, "", 0, "") } catch (ignored: Exception) {}
        }
    }

    @JvmStatic
    @Synchronized
    fun feedChannels(): MutableList<Array<String>> {
        if (cachedChannels.isNotEmpty()) return ArrayList(cachedChannels)
        try {
            val home = CoreBridge.call("home", null)
            val arr = home?.optJSONArray("channels")
            val list = mutableListOf<Array<String>>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    val id = c.optString("id")
                    val label = c.optString("label")
                    if (id.isNotEmpty() && label.isNotEmpty()) list.add(arrayOf(id, label))
                }
            }
            if (list.isNotEmpty()) {
                cachedChannels = list
                return ArrayList(list)
            }
        } catch (ignored: Exception) {}
        return mutableListOf(arrayOf(CH_RECOMMEND, "推荐"))
    }

    /** 首屏缓存键：只缓存 offset=0 的第一页，并纳入登录态区分。 */
    private fun cacheKey(prefix: String, variant: String): String =
        "$prefix|${if (Session.loggedIn()) "in" else "out"}|$variant"

    /** 后台静默刷新缓存：不阻塞调用方，失败即忽略。 */
    private fun refreshCache(key: String, params: JSONObject, action: String) {
        ink.pengfei.lvguo.App.io().execute {
            try {
                val res = CoreBridge.call(action, params)
                if (res != null && res.length() > 0) BrowseCache.put(key, res)
            } catch (ignored: Exception) {}
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun forYou(offset: Int): Result = forYou(CH_RECOMMEND, offset, false)

    @JvmStatic
    @Throws(Exception::class)
    fun forYou(channel: String?, offset: Int): Result = forYou(channel, offset, false)

    @JvmStatic
    @Throws(Exception::class)
    fun forYou(channel: String?, offset: Int, first: Boolean): Result {
        val ch = if (channel.isNullOrEmpty()) CH_RECOMMEND else channel
        val p = JSONObject().put("channel", ch).put("offset", Math.max(0, offset))
        if (offset == 0) {
            val key = cacheKey("foryou", ch)
            val cached = BrowseCache.get(key)
            if (cached != null) {
                refreshCache(key, p, "foryou")
                val pageObj = cached.optJSONObject("page")
                val r = parseResult(pageObj ?: cached)
                r.session = "" // 旧会话不复用，翻页由 Core 重建
                return r
            }
        }
        val res = CoreBridge.call("foryou", p)
        if (offset == 0) BrowseCache.put(cacheKey("foryou", ch), res)
        val pageObj = res?.optJSONObject("page")
        return parseResult(pageObj ?: res)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun page(board: String?, filter: String?, offset: Int, session: String?): Result =
        page("all", board, filter, offset, session)

    @JvmStatic
    @Throws(Exception::class)
    fun page(type: String?, board: String?, filter: String?, offset: Int, session: String?): Result {
        if (!filter.isNullOrEmpty()) {
            val sel = JSONObject().put("精选", filter)
            return categoryPage(type, board, sel, offset, session)
        }
        val p = JSONObject()
            .put("board", if (board.isNullOrEmpty()) Repo.BOARD_RECOMMEND else board)
            .put("offset", Math.max(0, offset))
            .put("session", session ?: "")
        if (offset == 0) {
            val key = cacheKey("rank", board ?: "")
            val cached = BrowseCache.get(key)
            if (cached != null) {
                refreshCache(key, p, "rank")
                val r = parseResult(cached)
                r.session = ""
                return r
            }
        }
        val res = CoreBridge.call("rank", p)
        if (offset == 0) BrowseCache.put(cacheKey("rank", board ?: ""), res)
        return parseResult(res)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun categoryOptions(type: String?): JSONObject? {
        val t = if (type.isNullOrEmpty()) "all" else type
        val p = JSONObject().put("type", t)
        val key = "catopt|$t"
        val cached = BrowseCache.get(key)
        if (cached != null) {
            applyFilterGroups(cached)
            refreshCache(key, p, "category.options")
            return cached
        }
        val res = CoreBridge.call("category.options", p)
        if (res != null && res.length() > 0) BrowseCache.put(key, res)
        if (res != null) applyFilterGroups(res)
        return res
    }

    private fun applyFilterGroups(res: JSONObject?) {
        val boards = res?.optJSONArray("boards") ?: return
        if (boards.length() > 0) {
            val b0 = boards.optJSONObject(0)
            if (b0 != null && b0.optJSONArray("groups") != null) {
                cachedFilterGroups = b0.optJSONArray("groups")
            }
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun categoryPage(type: String?, board: String?, selected: JSONObject?, offset: Int, session: String?): Result {
        val t = if (type.isNullOrEmpty()) "all" else type
        val p = JSONObject()
            .put("type", t)
            .put("board", board ?: "")
            .put("selected", selected ?: JSONObject())
            .put("offset", Math.max(0, offset))
            .put("session", session ?: "")
        if (offset == 0) {
            val key = cacheKey("cat", "$t|${board ?: ""}|${selected?.toString() ?: ""}")
            val cached = BrowseCache.get(key)
            if (cached != null) {
                refreshCache(key, p, "category.list")
                val r = parseResult(cached)
                r.session = ""
                return r
            }
        }
        val res = CoreBridge.call("category.list", p)
        if (offset == 0) BrowseCache.put(cacheKey("cat", "$t|${board ?: ""}|${selected?.toString() ?: ""}"), res)
        return parseResult(res)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun filters(selector: JSONObject?, board: String?): JSONArray = cachedFilterGroups

    /** 拉取分集原生时间轴弹幕。 */
    @JvmStatic
    @Throws(Exception::class)
    fun danmaku(id: String?, episodeId: String?, durationSec: Int): JSONObject? {
        val p = JSONObject()
            .put("id", id ?: "")
            .put("vid", episodeId ?: "")
            .put("durationMs", if (durationSec > 0) durationSec.toLong() * 1000L else 0L)
            .put("all", true)
        return CoreBridge.call("danmaku", p)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun comments(id: String?, cursor: String?): JSONObject? = comments(id, null, cursor)

    /**
     * 评论区列表。
     *
     * 注意 Core 的 `comments` 只认字符串游标 `cursor`（不是 offset）。首页传空串，
     * 后续翻页必须把上一页返回的 `cursor` 原样带回去，否则永远是第一页。
     */
    @JvmStatic
    @Throws(Exception::class)
    fun comments(id: String?, episodeId: String?, cursor: String?): JSONObject? {
        val p = JSONObject()
            .put("id", id ?: "")
            .put("vid", episodeId ?: "")
            .put("cursor", cursor ?: "")
        val res = CoreBridge.call("comments", p)
        val src = res?.optJSONArray("items")
        val mapped = JSONArray()
        if (src != null) {
            for (i in 0 until src.length()) {
                val it = src.optJSONObject(i) ?: continue
                val row = JSONObject()
                var cid = it.optString("id")
                if (cid.isEmpty()) cid = "${id}_$i"
                row.put("comment_id", cid)
                row.put("text", it.optString("text"))
                row.put("digg_count", it.optLong("likes"))
                row.put("liked", it.optBoolean("liked", false))
                row.put("reply_count", it.optLong("replyCount"))
                row.put("is_mine", it.optBoolean("isMine", false))
                row.put("created", it.optLong("created"))
                row.put("images", it.optJSONArray("images") ?: JSONArray())
                row.put(
                    "user_info",
                    JSONObject()
                        .put("user_name", it.optString("user", "观众"))
                        .put("user_avatar", it.optString("avatar", ""))
                )
                mapped.put(row)
            }
        }
        val out = JSONObject()
        out.put("comment", mapped)
        out.put("comment_cnt", res?.optLong("total") ?: mapped.length().toLong())
        out.put("next_cursor", res?.optString("cursor").orEmpty())
        out.put("has_more", res?.optBoolean("has_more", false) ?: false)
        return out
    }

    /** 发表一条（顶层）评论。 */
    @JvmStatic
    @Throws(Exception::class)
    fun sendComment(id: String?, episodeId: String?, text: String?): JSONObject? {
        val p = JSONObject()
            .put("id", id ?: "")
            .put("vid", episodeId ?: "")
            .put("text", text ?: "")
        return CoreBridge.call("comments.send", p)
    }

    /** 回复某条评论。 */
    @JvmStatic
    @Throws(Exception::class)
    fun replyComment(id: String?, episodeId: String?, commentId: String?, text: String?): JSONObject? {
        val p = JSONObject()
            .put("seriesId", id ?: "")
            .put("vid", episodeId ?: "")
            .put("commentId", commentId ?: "")
            .put("text", text ?: "")
        return CoreBridge.call("comments.reply", p)
    }

    @JvmStatic
    fun commentText(row: JSONObject?): String {
        if (row == null) return ""
        val t = row.optString("text")
        if (t.isNotEmpty()) return t
        return row.optString("content")
    }

    @JvmStatic
    fun commentImages(row: JSONObject?): JSONArray {
        val arr = row?.optJSONArray("images")
        return arr ?: JSONArray()
    }

    @JvmStatic
    @Throws(Exception::class)
    fun search(query: String?): MutableList<Series> = OnlineSearch.page(query, 1).items

    @JvmStatic
    fun collect(value: Any?, out: MutableList<Series>?, seen: MutableSet<String>?) {
        // 兼容接口保留：搜索直连 Core
    }

    @JvmStatic
    fun categoryNames(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        if (!raw.trim().startsWith("[")) return raw
        return try {
            val a = JSONArray(raw)
            val sb = StringBuilder()
            for (i in 0 until a.length()) {
                var v = a.optString(i)
                if (v == null || v.isEmpty()) {
                    val o = a.optJSONObject(i)
                    if (o != null) v = o.optString("name", o.optString("category_name"))
                }
                if (v != null && v.trim().isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append(',')
                    sb.append(v.trim())
                }
            }
            sb.toString()
        } catch (ignored: Exception) {
            raw
        }
    }

    private fun parseResult(res: JSONObject?): Result {
        val r = Result()
        if (res == null) return r
        val list = Repo.parseSeriesList(res.optJSONArray("items"))
        r.items.addAll(list)
        r.next = res.optInt("next", list.size)
        r.more = res.optBoolean("more", false)
        r.session = res.optString("session", "")
        Catalog.merge(list)
        return r
    }
}
