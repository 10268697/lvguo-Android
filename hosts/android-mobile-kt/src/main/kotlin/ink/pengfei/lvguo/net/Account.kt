package ink.pengfei.lvguo.net

import ink.pengfei.lvguo.core.CoreBridge
import ink.pengfei.lvguo.store.Store
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** 云端账号与书架同步外观类（全部委托给 CoreBridge）。 */
object Account {
    class AccountException(msg: String, @JvmField val sessionExpired: Boolean) : IOException(msg)

    /** 云端条目（历史 / 收藏 / 预约通用）。 */
    class Entry {
        @JvmField var seriesId = ""
        @JvmField var title = ""
        @JvmField var cover = ""
        @JvmField var vid = ""
        @JvmField var desc = ""
        @JvmField var publishText = ""
        @JvmField var episodeIndex = 0
        @JvmField var episodeCount = 0
        @JvmField var positionMs = 0
        @JvmField var durationMs = 0
        @JvmField var time = 0L
        @JvmField var watchedMs = 0L
        @JvmField var progressTime = 0L
        @JvmField var online = true
    }

    class Reservations {
        @JvmField val items = mutableListOf<Entry>()
        @JvmField var onlineTotal = 0
        @JvmField var offlineTotal = 0
    }

    @JvmStatic
    @Throws(Exception::class)
    fun profile(): Session.Profile {
        Session.refreshFromCore()
        return Session.profile()
    }

    @JvmStatic
    @Throws(Exception::class)
    fun heartbeat(): Boolean = CoreBridge.call("me", null)?.optBoolean("loggedIn", false) ?: false

    @JvmStatic
    fun logoutRemote(unused: String?) { CoreBridge.callQuiet("logout", null) }

    @JvmStatic
    @Throws(Exception::class)
    fun history(limit: Int): MutableList<Entry> {
        val data = CoreBridge.call("history.list", JSONObject().put("limit", Math.max(1, limit)))
        return parseEntries(data?.optJSONArray("items"))
    }

    @JvmStatic
    fun deletedHistoryTimes(seriesIds: List<String>?): MutableMap<String, Long> = HashMap()

    @JvmStatic
    @Throws(Exception::class)
    fun deleteHistory(entries: List<Store.Item>?) {
        if (entries == null) return
        for (it in entries) {
            if (it.seriesId.isNullOrEmpty()) continue
            CoreBridge.call("history.delete", JSONObject().put("seriesId", it.seriesId))
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun uploadProgress(seriesId: String?, vid: String?, episodeIndex: Int, positionMs: Int, durationMs: Int, episodeCount: Int) {
        if (seriesId.isNullOrEmpty()) return
        val item = Store.watched(seriesId)
        val p = JSONObject()
            .put("seriesId", seriesId)
            .put("vid", vid ?: "")
            .put("index", episodeIndex)
            .put("positionMs", Math.max(0, positionMs))
            .put("episodeCount", Math.max(0, episodeCount))
        if (item != null) {
            if (item.title != null) p.put("title", item.title)
            if (item.cover != null) p.put("cover", item.cover)
        }
        CoreBridge.call("progress.report", p)
    }

    @JvmStatic
    fun reportHistory(seriesId: String?, title: String?, vid: String?, episodeIndex: Int, cover: String?, episodeCount: Int, positionMs: Int) {
        val p = JSONObject()
        try {
            p.put("seriesId", seriesId ?: "")
                .put("title", title ?: "")
                .put("vid", vid ?: "")
                .put("index", episodeIndex)
                .put("cover", cover ?: "")
                .put("episodeCount", Math.max(0, episodeCount))
                .put("positionMs", Math.max(0, positionMs))
            CoreBridge.call("progress.report", p)
        } catch (ignored: Exception) {}
    }

    @JvmStatic
    @Throws(Exception::class)
    fun favorites(): MutableList<Entry> = parseEntries(CoreBridge.call("favorites.list", null)?.optJSONArray("items"))

    @JvmStatic
    @Throws(Exception::class)
    fun setFavorite(seriesId: String?, add: Boolean) {
        CoreBridge.call("favorite.set", JSONObject().put("seriesId", seriesId ?: "").put("add", add))
    }

    @JvmStatic
    @Throws(Exception::class)
    fun setFavorites(seriesIds: List<String>?, add: Boolean) {
        if (seriesIds == null) return
        for (id in seriesIds) if (id.isNotEmpty()) setFavorite(id, add)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun reservations(online: Boolean): Reservations {
        val data = CoreBridge.call("reservations.list", JSONObject().put("online", online))
        val res = Reservations()
        val list = parseEntries(data?.optJSONArray("items"))
        for (e in list) {
            e.online = online
            res.items.add(e)
        }
        if (online) res.onlineTotal = list.size else res.offlineTotal = list.size
        return res
    }

    @JvmStatic
    @Throws(Exception::class)
    fun setReservation(seriesId: String?, add: Boolean) {
        CoreBridge.call("reservation.set", JSONObject().put("seriesId", seriesId ?: "").put("add", add))
    }

    private fun parseEntries(arr: JSONArray?): MutableList<Entry> {
        val out = mutableListOf<Entry>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val e = Entry()
            e.seriesId = o.optString("seriesId")
            e.title = o.optString("title")
            e.cover = o.optString("cover")
            e.vid = o.optString("vid")
            e.desc = o.optString("desc")
            e.publishText = o.optString("publishText")
            e.episodeIndex = o.optInt("episodeIndex")
            e.episodeCount = o.optInt("episodeCount")
            e.positionMs = o.optInt("positionMs")
            e.durationMs = o.optInt("durationMs")
            e.time = o.optLong("time")
            e.watchedMs = o.optLong("watchedMs")
            e.progressTime = o.optLong("progressTime", e.time)
            e.online = o.optBoolean("online", true)
            if (e.seriesId.isNotEmpty()) out.add(e)
        }
        return out
    }
}
