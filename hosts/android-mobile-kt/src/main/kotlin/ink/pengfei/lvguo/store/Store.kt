package ink.pengfei.lvguo.store

import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.net.Account
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.net.Session
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * 收藏 / 播放历史的本地镜像：与红果账号云端同步（见 LibrarySync），本地只做缓存，
 * 起播和列表零网络等待；增删改经 Sync 钩子写回云端。
 */
object Store {
    @JvmField val HISTORY_LIMIT = 100000
    @JvmField val FAVORITE_LIMIT = 100000

    private fun trim(rows: JSONArray, limit: Int) { while (rows.length() > limit) rows.remove(0) }

    class Item {
        @JvmField var seriesId: String? = null
        @JvmField var title: String? = null
        @JvmField var cover: String? = null
        @JvmField var lastEpisode = 0
        @JvmField var episodeIndex = 0
        /** 该剧当前可播的 vid（第 1 集或上次看到的集） */
        @JvmField var vid: String? = null
        @JvmField var time = 0L
        @JvmField var progressTime = 0L
        @JvmField var positionMs = 0
        @JvmField var durationMs = 0
        @JvmField var episodeCount = 0
        @JvmField var watchedMs = 0L
    }

    /** 云同步钩子：登录后由 sync.Cloud 注册。 */
    interface Sync {
        fun favorite(seriesId: String?, add: Boolean)
        fun historyDeleted(entries: List<Item>)
        fun historyCleared(localEntries: List<Item>, requestedAt: Long): Long
        fun progress(seriesId: String?, vid: String?, episodeIndex: Int, positionMs: Int, durationMs: Int)
    }

    /** 数据变化监听。 */
    interface Listener { fun onLibraryChanged() }

    @Volatile private var sync: Sync? = null
    @JvmStatic fun setSync(hook: Sync?) { sync = hook }

    private val listeners = mutableListOf<Listener>()

    @JvmStatic
    fun listen(l: Listener) { synchronized(listeners) { if (!listeners.contains(l)) listeners.add(l) } }

    @JvmStatic
    fun unlisten(l: Listener) { synchronized(listeners) { listeners.remove(l) } }

    @JvmStatic
    fun notifyChanged() {
        val copy: List<Listener>
        synchronized(listeners) { copy = ArrayList(listeners) }
        val h = Handler(Looper.getMainLooper())
        h.post { for (l in copy) try { l.onLibraryChanged() } catch (ignored: RuntimeException) {} }
    }

    private val LOCK = Any()
    private val DISK_LOCK = Any()
    private var sData: JSONObject? = null
    private var nextWrite = 0L
    private var written = 0L

    private fun file(): File = File(App.ctx().filesDir, "library.json")

    private fun data(): JSONObject {
        synchronized(LOCK) {
            if (sData != null) return sData!!
            sData = try {
                JSONObject(String(readAll(file()), Charsets.UTF_8))
            } catch (t: Throwable) {
                JSONObject()
            }
            return sData!!
        }
    }

    private fun flush() {
        val snapshot: ByteArray
        val serial: Long
        synchronized(this) {
            if (sData == null) return
            try {
                snapshot = sData!!.toString().toByteArray(Charsets.UTF_8)
                serial = ++nextWrite
            } catch (e: Exception) { return }
        }
        synchronized(DISK_LOCK) {
            if (serial <= written) return
            val f = AtomicFile(file())
            var out: FileOutputStream? = null
            try {
                out = f.startWrite()
                out.write(snapshot)
                f.finishWrite(out)
                written = serial
            } catch (error: Exception) {
                if (out != null) f.failWrite(out)
            }
        }
    }

    @Throws(Exception::class)
    private fun readAll(f: File): ByteArray {
        val input = AtomicFile(f).openRead()
        val out = ByteArrayOutputStream()
        val b = ByteArray(8192)
        while (true) {
            val n = input.read(b)
            if (n < 0) break
            out.write(b, 0, n)
        }
        input.close()
        return out.toByteArray()
    }

    private fun arr(key: String): JSONArray {
        var a = data().optJSONArray(key)
        if (a == null) {
            a = JSONArray()
            try { data().put(key, a) } catch (ignored: Throwable) {}
        }
        return a
    }

    @JvmStatic
    @Synchronized
    fun completed(id: String?): Boolean {
        for (key in arrayOf("fav", "history")) {
            val rows = arr(key)
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                if (id == row.optString("id") && row.optInt("completed_total") > 0) {
                    val detail = Repo.cachedDetail(id)
                    if (detail == null || detail.episodes.size <= row.optInt("completed_total")) return true
                }
            }
        }
        return false
    }

    /** 一次扫描得到所有已看完的剧 id。 */
    @JvmStatic
    @Synchronized
    fun completedIds(): MutableSet<String> {
        val out = HashSet<String>()
        for (key in arrayOf("fav", "history")) {
            val rows = arr(key)
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                if (row.optInt("completed_total") <= 0) continue
                val id = row.optString("id")
                if (out.contains(id)) continue
                val detail = Repo.cachedDetail(id)
                if (detail == null || detail.episodes.size <= row.optInt("completed_total")) out.add(id)
            }
        }
        return out
    }

    @JvmStatic
    @Synchronized
    fun markCompleted(id: String?, total: Int) {
        if (id == null || total <= 0) return
        for (key in arrayOf("fav", "history")) {
            val rows = arr(key)
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                if (id == row.optString("id")) try {
                    row.put("completed_total", total)
                    if (row.optInt("count", 0) < total) row.put("count", total)
                } catch (ignored: Exception) {}
            }
        }
        flush()
        notifyChanged()
    }

    @JvmStatic
    @Synchronized
    fun replaceFromCloudIfCurrent(key: String?, entries: List<Account.Entry>?, generation: Long) {
        if (generation == Session.generation()) replaceFromCloud(key, entries)
    }

    /** 用云端数据整表替换本地镜像（新的在前传入）。保留本地已有的封面补全与「已看完」标记。 */
    @JvmStatic
    @Synchronized
    fun replaceFromCloud(key: String?, entries: List<Account.Entry>?) {
        if (entries == null) return
        val old = arr(key!!)
        val previous = HashMap<String, JSONObject>()
        for (i in 0 until old.length()) {
            val o = old.optJSONObject(i) ?: continue
            previous[o.optString("id")] = o
        }
        if ("history" == key) { mergeHistory(entries, previous); return }
        if ("fav" == key) { mergeFavorites(entries, previous); return }
        val rows = JSONArray()
        for (i in entries.indices.reversed()) {          // 存储顺序是旧→新
            val e = entries[i]
            val before = previous[e.seriesId]
            try {
                val o = JSONObject()
                o.put("id", e.seriesId)
                o.put("title", if (e.title.isNullOrEmpty()) (before?.optString("title") ?: "") else e.title)
                val cover = if (usableCover(e.cover)) e.cover else before?.optString("cover") ?: ""
                o.put("cover", cover)
                if (e.vid != null) o.put("vid", e.vid)
                else if (before != null && before.has("vid")) o.put("vid", before.optString("vid"))
                o.put("ep", e.episodeIndex + 1)
                o.put("epIdx", e.episodeIndex)
                o.put("pos", e.positionMs)
                o.put("watched_ms", Math.max(e.watchedMs, before?.optLong("watched_ms", 0) ?: 0))
                o.put("dur", if (before != null && before.optInt("epIdx", -1) == e.episodeIndex) before.optInt("dur") else e.durationMs)
                o.put("ts", if (e.time > 0) e.time else System.currentTimeMillis())
                if (e.episodeCount > 0) o.put("count", e.episodeCount)
                if (before != null && before.optInt("completed_total") > 0) o.put("completed_total", before.optInt("completed_total"))
                rows.put(o)
            } catch (ignored: Exception) {}
        }
        try { data().put(key, rows) } catch (ignored: Exception) {}
        flush()
    }

    /** Keep unconfirmed local favorite changes visible while the cloud list catches up. */
    private fun mergeFavorites(cloud: List<Account.Entry>, previous: Map<String, JSONObject>) {
        val merged = LinkedHashMap<String, JSONObject>()
        for (i in cloud.indices.reversed()) {
            val e = cloud[i]
            val before = previous[e.seriesId]
            try {
                val row = JSONObject()
                row.put("id", e.seriesId)
                row.put("title", if (e.title.isNullOrEmpty()) (before?.optString("title") ?: "") else e.title)
                row.put("cover", if (usableCover(e.cover)) e.cover else before?.optString("cover") ?: "")
                val freshProgress = e.progressTime > 0
                val keptProgress = before != null && before.optLong("progress_ts", 0) > 0
                if (freshProgress && e.vid != null) row.put("vid", e.vid)
                else if (keptProgress && before!!.has("vid")) row.put("vid", before.optString("vid"))
                else if (e.vid != null) row.put("vid", e.vid)
                else if (before != null && before.has("vid")) row.put("vid", before.optString("vid"))
                val episodeIndex = if (freshProgress) e.episodeIndex
                else if (keptProgress) before!!.optInt("epIdx", e.episodeIndex)
                else e.episodeIndex
                row.put("ep", episodeIndex + 1)
                row.put("epIdx", episodeIndex)
                row.put("ts", if (e.time > 0) e.time else System.currentTimeMillis())
                if (e.episodeCount > 0) row.put("count", e.episodeCount)
                if (freshProgress) {
                    row.put("pos", e.positionMs); row.put("dur", e.durationMs)
                    row.put("watched_ms", e.watchedMs); row.put("progress_ts", e.progressTime)
                } else if (keptProgress) {
                    row.put("pos", before!!.optInt("pos", 0)); row.put("dur", before.optInt("dur", 0))
                    row.put("watched_ms", before.optLong("watched_ms", 0))
                    row.put("progress_ts", before.optLong("progress_ts", 0))
                }
                if (before != null && before.optInt("completed_total") > 0) row.put("completed_total", before.optInt("completed_total"))
                merged[e.seriesId] = row
            } catch (ignored: Exception) {}
        }
        val pending = data().optJSONObject("fav_pending")
        if (pending != null) {
            val it = pending.keys()
            while (it.hasNext()) {
                val id = it.next()
                if (!pending.optBoolean(id)) { merged.remove(id); continue }
                if (merged.containsKey(id)) continue
                val before = previous[id]
                try {
                    val row = if (before != null) JSONObject(before.toString()) else JSONObject()
                    row.put("id", id)
                    if (!row.has("ts")) row.put("ts", System.currentTimeMillis())
                    merged[id] = row
                } catch (ignored: Exception) {}
            }
        }
        val sorted = ArrayList(merged.values)
        sorted.sortWith { a, b -> java.lang.Long.compare(a.optLong("ts"), b.optLong("ts")) }
        val rows = JSONArray()
        for (row in sorted) rows.put(row)
        trim(rows, FAVORITE_LIMIT)
        try { data().put("fav", rows) } catch (ignored: Exception) {}
        flush()
    }

    /** Discard the previous account's local library without syncing deletions. */
    @JvmStatic
    @Synchronized
    fun clearAccountData() {
        for (key in arrayOf("fav", "like", "history", "fav_pending")) data().remove(key)
        flush()
        notifyChanged()
    }

    /** 观看历史合并：云端为准，但本地刚看过、比云端更新的记录不能被旧数据盖掉。 */
    private fun mergeHistory(cloud: List<Account.Entry>, local: Map<String, JSONObject>) {
        val merged = LinkedHashMap<String, JSONObject>()
        var newestCloud = 0L
        for (e in cloud) {
            newestCloud = Math.max(newestCloud, e.time)
            val before = local[e.seriesId]
            if (before != null && before.optBoolean("pending_sync")) {
                try {
                    before.put("cloud_seen", true)
                    if (sameHistoryEpisode(e, before))
                        before.put("watched_ms", Math.max(e.watchedMs, before.optLong("watched_ms", 0)))
                } catch (ignored: Exception) {}
            }
            if (before != null && HistoryConflict.keepPending(before.optBoolean("pending_sync"), before.optLong("ts", 0), e.time)) {
                merged[e.seriesId] = before
                continue
            }
            try {
                val o = JSONObject()
                o.put("id", e.seriesId)
                o.put("cloud_seen", true)
                o.put("title", if (e.title.isNullOrEmpty()) (before?.optString("title") ?: "") else e.title)
                o.put("cover", if (usableCover(e.cover)) e.cover else before?.optString("cover") ?: "")
                if (e.vid != null) o.put("vid", e.vid)
                else if (before != null && before.has("vid")) o.put("vid", before.optString("vid"))
                o.put("ep", e.episodeIndex + 1)
                o.put("epIdx", e.episodeIndex)
                o.put("pos", e.positionMs)
                o.put("watched_ms", if (sameHistoryEpisode(e, before)) Math.max(e.watchedMs, before?.optLong("watched_ms", 0) ?: 0) else Math.max(0, e.watchedMs))
                o.put("dur", if (before != null && before.optInt("epIdx", -1) == e.episodeIndex) before.optInt("dur") else e.durationMs)
                o.put("ts", if (e.time > 0) e.time else System.currentTimeMillis())
                if (e.episodeCount > 0) o.put("count", e.episodeCount)
                else if (before != null && before.optInt("count") > 0) o.put("count", before.optInt("count"))
                if (before != null && before.optInt("completed_total") > 0) o.put("completed_total", before.optInt("completed_total"))
                merged[e.seriesId] = o
            } catch (ignored: Exception) {}
        }
        for (o in local.values) {
            val id = o.optString("id")
            if (!merged.containsKey(id) && o.optBoolean("pending_sync")) merged[id] = o
        }
        val rows = ArrayList(merged.values)
        rows.sortWith { x, y -> java.lang.Long.compare(x.optLong("ts"), y.optLong("ts")) }   // 存储顺序：旧 → 新
        val out = JSONArray()
        for (o in rows) out.put(o)
        trim(out, HISTORY_LIMIT)
        try { data().put("history", out) } catch (ignored: Exception) {}
        flush()
    }

    private fun sameHistoryEpisode(entry: Account.Entry, local: JSONObject?): Boolean {
        if (local == null || local.optInt("epIdx", -1) != entry.episodeIndex) return false
        val localVid = local.optString("vid", "")
        return entry.vid.isNullOrEmpty() || entry.vid == localVid
    }

    @JvmStatic
    @Synchronized
    fun isIn(key: String?, seriesId: String?): Boolean {
        val a = arr(key!!)
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (seriesId == o.optString("id")) return true
        }
        return false
    }

    @JvmStatic
    @Synchronized
    fun put(key: String?, seriesId: String?, title: String?, cover: String?, vid: String?) {
        putInternal(key, seriesId, title, cover, vid, true)
    }

    private fun putInternal(key: String?, seriesId: String?, title: String?, cover: String?, vid: String?, syncFavorite: Boolean) {
        if (seriesId == null) return
        val favorite = "fav" == key && syncFavorite
        if (favorite && Session.loggedIn()) favoriteIntent(seriesId, true)
        val a = arr(key!!)
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (seriesId == o.optString("id")) {
                try {
                    var dirty = false
                    if (usableCover(cover) && cover != o.optString("cover", "")) { o.put("cover", cover); dirty = true }
                    if (!title.isNullOrEmpty() && title != o.optString("title", "")) { o.put("title", title); dirty = true }
                    if (vid != null && vid != o.optString("vid", null)) { o.put("vid", vid); dirty = true }
                    if (dirty) flush()
                } catch (ignored: Throwable) {}
                if (favorite) sync?.favorite(seriesId, true)
                return
            }
        }
        try {
            val o = JSONObject()
            o.put("id", seriesId)
            o.put("title", title ?: "")
            o.put("cover", cover ?: "")
            if (vid != null) o.put("vid", vid)
            o.put("ts", System.currentTimeMillis())
            if ("fav" == key) {
                val watched = watched(seriesId)
                if (watched != null && completed(seriesId)) {
                    val detail = Repo.cachedDetail(seriesId)
                    if (detail != null) o.put("completed_total", detail.episodes.size)
                }
            }
            a.put(o)
            flush()
            if (favorite) sync?.favorite(seriesId, true)
        } catch (ignored: Throwable) {}
    }

    /** 批量移出收藏：整库只落盘一次。 */
    @JvmStatic
    @Synchronized
    fun removeFavorites(ids: Collection<String>?) {
        if (ids == null) return
        val loggedIn = Session.loggedIn()
        val a = arr("fav")
        var pending = data().optJSONObject("fav_pending")
        if (pending == null) pending = JSONObject()
        val removedIds = mutableListOf<String>()
        try {
            for (id in ids) {
                if (id == null) continue
                if (loggedIn) pending.put(id, false)
                var removed = false
                for (i in a.length() - 1 downTo 0) {
                    val o = a.optJSONObject(i)
                    if (o != null && id == o.optString("id")) { a.remove(i); removed = true }
                }
                if (removed) removedIds.add(id)
            }
            if (loggedIn) data().put("fav_pending", pending)
        } catch (ignored: Exception) {}
        flush()
        val hook = sync
        if (hook != null) for (id in removedIds) hook.favorite(id, false)
    }

    @JvmStatic
    @Synchronized
    fun remove(key: String?, seriesId: String?) {
        val favorite = "fav" == key
        if (favorite && Session.loggedIn()) favoriteIntent(seriesId, false)
        if ("history" == key && sync != null && Session.loggedIn() && isIn(key, seriesId)) {
            val entry = watched(seriesId)
            if (entry != null) sync!!.historyDeleted(listOf(entry))
            return
        }
        val a = arr(key!!)
        var removed = false
        for (i in a.length() - 1 downTo 0) {
            val o = a.optJSONObject(i)
            if (o != null && seriesId == o.optString("id")) { a.remove(i); removed = true }
        }
        flush()
        val hook = sync
        if (hook != null && removed) {
            if ("fav" == key) hook.favorite(seriesId, false)
            else if ("history" == key) {
                val entry = watched(seriesId)
                if (entry != null) hook.historyDeleted(listOf(entry))
            }
        }
    }

    @JvmStatic
    @Synchronized
    fun toggle(key: String?, seriesId: String?, title: String?, cover: String?, vid: String?) {
        if (isIn(key, seriesId)) remove(key, seriesId)
        else put(key, seriesId, title, cover, vid)
    }

    @JvmStatic
    @Synchronized
    fun isFavorite(id: String?): Boolean { favorites(); return id != null && isIn("fav", id) }

    @JvmStatic
    @Synchronized
    fun isLiked(id: String?): Boolean = isIn("like", id)

    @JvmStatic
    @Synchronized
    fun toggleFavorite(id: String?, t: String?, c: String?, vid: String?) = toggle("fav", id, t, c, vid)

    @JvmStatic
    @Synchronized
    fun toggleLike(id: String?, t: String?, c: String?, vid: String?) = toggle("like", id, t, c, vid)

    @JvmStatic
    @Synchronized
    fun clearHistory(): Long {
        val entries = history()
        val ids = mutableListOf<String>()
        for (item in entries) item.seriesId?.let { ids.add(it) }
        val hook = sync
        if (hook != null && Session.loggedIn()) return hook.historyCleared(entries, System.currentTimeMillis())
        applyHistoryDeletion(ids, Long.MAX_VALUE)
        return 0
    }

    /** Called only after the cloud confirms deletion; never invokes the sync hook again. */
    @JvmStatic
    @Synchronized
    fun applyHistoryDeletionIfCurrent(ids: List<String>?, requestedAt: Long, generation: Long) {
        if (generation == Session.generation()) applyHistoryDeletion(ids, requestedAt)
    }

    @JvmStatic
    @Synchronized
    fun applyCloudHistoryDeletionsIfCurrent(deleted: Map<String, Long>?, generation: Long) {
        if (generation != Session.generation() || deleted.isNullOrEmpty()) return
        val rows = arr("history")
        for (i in rows.length() - 1 downTo 0) {
            val row = rows.optJSONObject(i) ?: continue
            val when_ = deleted[row.optString("id")]
            if (when_ != null && HistoryConflict.deletedAfterLocal(row.optLong("ts", 0), when_)) rows.remove(i)
        }
        flush()
    }

    @JvmStatic
    @Synchronized
    fun applyHistoryDeletion(ids: List<String>?, requestedAt: Long) {
        val deleted = HashSet(ids ?: emptyList())
        val rows = arr("history")
        for (i in rows.length() - 1 downTo 0) {
            val row = rows.optJSONObject(i) ?: continue
            if (row.optString("id") in deleted && row.optLong("ts", 0) <= requestedAt) rows.remove(i)
        }
        flush()
        notifyChanged()
    }

    // ------------------------------------------------------------ 历史

    @JvmStatic
    @Synchronized
    fun usableCover(cover: String?): Boolean =
        cover != null && (cover.startsWith("https://") || cover.startsWith("http://"))

    /** 依据现有收藏、喜欢、历史，补回缺失的封面地址。 */
    @JvmStatic
    @Synchronized
    fun bestCover(seriesId: String?, provided: String?): String? {
        if (usableCover(provided)) return provided
        if (seriesId == null) return null
        for (key in arrayOf("fav", "like", "history")) {
            val a = arr(key)
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                if (seriesId == o.optString("id")) {
                    val c = o.optString("cover", "")
                    if (usableCover(c)) return c
                }
            }
        }
        return null
    }

    /** 在剧集详情和播放时对历史数据做无损补全。 */
    @JvmStatic
    @Synchronized
    fun updateCover(seriesId: String?, cover: String?) {
        if (seriesId == null || !usableCover(cover)) return
        for (key in arrayOf("fav", "like", "history")) {
            val a = arr(key)
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                if (seriesId == o.optString("id")) {
                    try { o.put("cover", cover) } catch (ignored: Throwable) {}
                }
            }
        }
        flush()
    }

    @JvmStatic
    @Synchronized
    fun markHistory(seriesId: String?, title: String?, episode: Int, episodeIndex: Int, vid: String?) {
        markHistory(seriesId, title, episode, episodeIndex, vid, null)
    }

    @JvmStatic
    @Synchronized
    fun markHistory(seriesId: String?, title: String?, episode: Int, episodeIndex: Int, vid: String?, cover: String?) {
        if (seriesId == null) return
        val a = arr("history")
        var keep: JSONObject? = null
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (seriesId == o.optString("id")) { keep = o; a.remove(i); break }
        }
        try {
            if (keep == null) keep = JSONObject()
            keep!!.put("id", seriesId)
            keep.put("title", title ?: "")
            val best = bestCover(seriesId, cover)
            if (usableCover(best)) keep.put("cover", best)
            if (keep.optInt("epIdx", -1) != episodeIndex) {
                keep.put("pos", 0); keep.put("dur", 0); keep.put("watched_ms", 0)
            }
            clearSubmissionMarkers(keep)
            keep.put("ep", episode)
            keep.put("epIdx", episodeIndex)
            if (vid != null) { keep.remove("vid"); keep.put("vid", vid) }
            keep.put("ts", System.currentTimeMillis())
            keep.put("pending_sync", true)
            a.put(keep)
            trim(a, HISTORY_LIMIT)
            flush()
        } catch (ignored: Throwable) {}
    }

    @JvmStatic
    @Synchronized
    fun list(key: String?): MutableList<Item> {
        val out = mutableListOf<Item>()
        val a = arr(key!!)
        for (i in a.length() - 1 downTo 0) {     // 新的在前
            val o = a.optJSONObject(i) ?: continue
            val it = Item()
            it.seriesId = o.optString("id")
            it.title = o.optString("title")
            it.cover = bestCover(it.seriesId, o.optString("cover"))
            it.lastEpisode = o.optInt("ep", 0)
            it.episodeIndex = o.optInt("epIdx", 0)
            it.vid = o.optString("vid", null)
            it.time = o.optLong("ts", 0)
            it.progressTime = o.optLong("progress_ts", 0)
            it.positionMs = o.optInt("pos")
            it.durationMs = o.optInt("dur")
            it.episodeCount = o.optInt("count")
            it.watchedMs = o.optLong("watched_ms", 0)
            out.add(it)
        }
        return out
    }

    @JvmStatic
    @Synchronized
    fun watched(id: String?): Item? = history().firstOrNull { it.seriesId == id }

    @JvmStatic
    @Synchronized
    fun setFavorite(id: String?, title: String?, cover: String?, vid: String?, enabled: Boolean) {
        favorites()
        if (enabled) put("fav", id, title, cover, vid)
        else if (isIn("fav", id)) remove("fav", id)
        else {
            if (Session.loggedIn()) favoriteIntent(id, false)
            sync?.favorite(id, false)
        }
    }

    private fun favoriteIntent(id: String?, enabled: Boolean) {
        if (id == null) return
        var pending = data().optJSONObject("fav_pending")
        if (pending == null) pending = JSONObject()
        try { pending.put(id, enabled); data().put("fav_pending", pending); flush() } catch (ignored: Exception) {}
    }

    class FavoriteChange(@JvmField val seriesId: String, @JvmField val add: Boolean)

    @JvmStatic
    @Synchronized
    fun pendingFavorites(): MutableList<FavoriteChange> {
        val result = mutableListOf<FavoriteChange>()
        val pending = data().optJSONObject("fav_pending") ?: return result
        val it = pending.keys()
        while (it.hasNext()) {
            val id = it.next()
            result.add(FavoriteChange(id, pending.optBoolean(id)))
        }
        return result
    }

    @JvmStatic
    @Synchronized
    fun favoriteIntentIsCurrent(id: String?, add: Boolean, generation: Long): Boolean {
        if (generation != Session.generation()) return false
        val pending = data().optJSONObject("fav_pending") ?: return false
        return pending.has(id) && pending.optBoolean(id) == add
    }

    @JvmStatic
    @Synchronized
    fun favoriteSyncedIfCurrent(id: String?, add: Boolean, generation: Long) {
        if (!favoriteIntentIsCurrent(id, add, generation)) return
        val pending = data().optJSONObject("fav_pending") ?: return
        pending.remove(id)
        if (pending.length() == 0) data().remove("fav_pending")
        flush()
    }

    @JvmStatic
    @Synchronized
    fun progress(id: String?, episodeIndex: Int, position: Int, duration: Int) {
        val rows = arr("history")
        for (n in rows.length() - 1 downTo 0) {
            val row = rows.optJSONObject(n) ?: continue
            if (id == row.optString("id") && row.optInt("epIdx", -1) == episodeIndex) {
                if (row.optInt("pos", -1) != Math.max(0, position)) clearSubmissionMarkers(row)
                try {
                    row.put("pos", Math.max(0, position))
                    row.put("dur", Math.max(0, duration))
                    row.put("ts", System.currentTimeMillis())
                    row.put("pending_sync", true)
                    val total = row.optInt("count", 0)
                    if (total > 0 && row.optInt("ep", 0) >= total && duration > 0 && position >= duration - 15000)
                        row.put("completed_total", total)
                } catch (ignored: Exception) {}
                App.io().execute { flush() }
                val hook = sync
                if (hook != null) hook.progress(id, row.optString("vid", null), episodeIndex, position, duration)
                return
            }
        }
    }

    /** Pending local playback survives network failures and process restarts. */
    @JvmStatic
    @Synchronized
    fun pendingProgress(): MutableList<Item> {
        val pending = mutableListOf<Item>()
        val ids = HashSet<String>()
        val rows = arr("history")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (row.optBoolean("pending_sync")) ids.add(row.optString("id"))
        }
        if (ids.isEmpty()) return pending
        for (item in list("history")) if (item.seriesId in ids) pending.add(item)
        return pending
    }

    /** Unknown ids can produce synthetic deletion markers; query only records seen in cloud. */
    @JvmStatic
    @Synchronized
    fun pendingIdsSeenInCloud(): MutableList<String> {
        val ids = mutableListOf<String>()
        val rows = arr("history")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (HistoryConflict.queryDeletion(row.optBoolean("pending_sync"), row.optBoolean("cloud_seen")))
                ids.add(row.optString("id"))
        }
        return ids
    }

    @JvmStatic
    @Synchronized
    fun progressSynced(id: String?, episode: Int, position: Int, generation: Long) {
        if (generation != Session.generation()) return
        val rows = arr("history")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (id == row.optString("id") && row.optInt("epIdx", -1) == episode && row.optInt("pos", -1) == position) {
                row.remove("pending_sync"); clearSubmissionMarkers(row); flush(); return
            }
        }
    }

    /** Confirm accepted snapshots against the complete cloud list, not only its first page. */
    @JvmStatic
    @Synchronized
    fun confirmCloudProgressIfCurrent(entries: List<Account.Entry>?, generation: Long) {
        if (generation != Session.generation()) return
        val byId = HashMap<String, Account.Entry>()
        if (entries == null) return
        for (entry in entries) {
            val previous = byId[entry.seriesId]
            if (previous == null || entry.time > previous.time) byId[entry.seriesId] = entry
        }
        val rows = arr("history")
        var changed = false
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (!row.optBoolean("pending_sync")) continue
            val entry = byId[row.optString("id")] ?: continue
            val episode = row.optInt("epIdx", -1)
            val position = row.optInt("pos", -1)
            val vid = row.optString("vid", "")
            if (progressRateSubmittedAt(row.optString("id"), vid, episode, position, generation) == 0L) continue
            if (row.optInt("submitted_episode", -1) != episode || row.optInt("submitted_pos", -1) != position ||
                vid != row.optString("submitted_vid", "")) continue
            if (HistoryConflict.confirmsProgress(row.optLong("submitted_at", 0), episode, position, vid,
                    entry.time, entry.episodeIndex, entry.positionMs, entry.vid)) {
                row.remove("pending_sync"); clearSubmissionMarkers(row); changed = true
            }
        }
        if (changed) flush()
    }

    /** Server accepted this exact progress snapshot; cloud history may appear later. */
    @JvmStatic
    @Synchronized
    fun progressSubmitted(id: String?, vid: String?, episode: Int, position: Int, time: Long, generation: Long) {
        if (!pendingProgressIsCurrent(id, vid, episode, position, generation)) return
        val rows = arr("history")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (id == row.optString("id")) {
                try {
                    row.put("submitted_at", time); row.put("submitted_pos", position)
                    row.put("submitted_episode", episode); row.put("submitted_vid", vid); flush()
                } catch (ignored: Exception) {}
                return
            }
        }
    }

    @JvmStatic
    @Synchronized
    fun progressSubmittedAt(id: String?, vid: String?, episode: Int, position: Int, generation: Long): Long {
        if (!pendingProgressIsCurrent(id, vid, episode, position, generation)) return 0
        val rows = arr("history")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (id == row.optString("id") && row.optInt("submitted_episode", -1) == episode &&
                row.optInt("submitted_pos", -1) == position && vid == row.optString("submitted_vid"))
                return row.optLong("submitted_at", 0)
        }
        return 0
    }

    /** Mark the APK's separate read_progress/upload request as accepted for this snapshot. */
    @JvmStatic
    @Synchronized
    fun progressRateSubmitted(id: String?, vid: String?, episode: Int, position: Int, time: Long, generation: Long) {
        if (!pendingProgressIsCurrent(id, vid, episode, position, generation)) return
        val rows = arr("history")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (id == row.optString("id")) {
                try {
                    row.put("split_progress_uploads", true)
                    row.put("rate_submitted_at", time); row.put("rate_submitted_pos", position)
                    row.put("rate_submitted_episode", episode); row.put("rate_submitted_vid", vid)
                    flush()
                } catch (ignored: Exception) {}
                return
            }
        }
    }

    /** Start tracking history and progress RPC acknowledgements independently. */
    @JvmStatic
    @Synchronized
    fun splitProgressSubmissions(id: String?, vid: String?, episode: Int, position: Int, generation: Long) {
        if (!pendingProgressIsCurrent(id, vid, episode, position, generation)) return
        val rows = arr("history")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (id == row.optString("id")) {
                try { row.put("split_progress_uploads", true); flush() }
                catch (ignored: Exception) {}
                return
            }
        }
    }

    /** Return 0 for a failed/missing progress RPC; old combined acknowledgements remain valid. */
    @JvmStatic
    @Synchronized
    fun progressRateSubmittedAt(id: String?, vid: String?, episode: Int, position: Int, generation: Long): Long {
        if (!pendingProgressIsCurrent(id, vid, episode, position, generation)) return 0
        val rows = arr("history")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (id != row.optString("id")) continue
            if (row.optInt("rate_submitted_episode", -1) == episode && row.optInt("rate_submitted_pos", -1) == position &&
                vid == row.optString("rate_submitted_vid", ""))
                return row.optLong("rate_submitted_at", 0)
            if (!row.optBoolean("split_progress_uploads") && row.optInt("submitted_episode", -1) == episode &&
                row.optInt("submitted_pos", -1) == position && vid == row.optString("submitted_vid", ""))
                return row.optLong("submitted_at", 0)
        }
        return 0
    }

    /** 一次性：清掉尚未被云端确认的「观看历史已提交」标记，让这些记录重新上报。 */
    @JvmStatic
    @Synchronized
    fun resendUnconfirmedHistoryOnce() {
        val prefs = App.prefs()
        if (prefs.getInt("history_resend_version", 0) >= 2) return
        val rows = arr("history")
        var changed = false
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (!row.optBoolean("pending_sync") || !row.has("submitted_at")) continue
            row.remove("submitted_at"); row.remove("submitted_pos")
            row.remove("submitted_episode"); row.remove("submitted_vid")
            changed = true
        }
        if (changed) flush()
        prefs.edit().putInt("history_resend_version", 2).apply()
    }

    private fun clearSubmissionMarkers(row: JSONObject) {
        row.remove("submitted_at"); row.remove("submitted_pos")
        row.remove("submitted_episode"); row.remove("submitted_vid")
        row.remove("rate_submitted_at"); row.remove("rate_submitted_pos")
        row.remove("rate_submitted_episode"); row.remove("rate_submitted_vid")
        row.remove("split_progress_uploads")
    }

    /** Avoid sending a queued snapshot after newer playback or an account change. */
    @JvmStatic
    @Synchronized
    fun pendingProgressIsCurrent(id: String?, vid: String?, episode: Int, position: Int, generation: Long): Boolean {
        if (generation != Session.generation()) return false
        val rows = arr("history")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (id == row.optString("id")) {
                return row.optBoolean("pending_sync") && vid == row.optString("vid") &&
                        row.optInt("epIdx", -1) == episode && (position < 0 || row.optInt("pos", -1) == position)
            }
        }
        return false
    }

    @JvmStatic
    @Synchronized
    fun history(): MutableList<Item> {
        val rows = arr("history")
        if (rows.length() > HISTORY_LIMIT) { trim(rows, HISTORY_LIMIT); flush() }
        return list("history")
    }

    @JvmStatic
    @Synchronized
    fun favorites(): MutableList<Item> {
        synchronized(LOCK) {
            if (!data().optBoolean("merged_likes_v15")) {
                for (item in list("like")) if (arr("fav").length() < FAVORITE_LIMIT)
                    put("fav", item.seriesId, item.title, item.cover, item.vid)
                try { data().put("merged_likes_v15", true) } catch (ignored: Exception) {}
                flush()
            }
            if (arr("fav").length() > FAVORITE_LIMIT) { trim(arr("fav"), FAVORITE_LIMIT); flush() }
            return list("fav")
        }
    }

    @JvmStatic
    @Synchronized
    fun likes(): MutableList<Item> = list("like")
}
