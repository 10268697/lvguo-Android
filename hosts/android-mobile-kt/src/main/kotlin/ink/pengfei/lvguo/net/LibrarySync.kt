package ink.pengfei.lvguo.net

import ink.pengfei.lvguo.store.Store
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** 本地剧库与 Core 云端账号库双向同步协调器。 */
object LibrarySync : Store.Sync {
    private val SYNC_POOL: ExecutorService = Executors.newSingleThreadExecutor { r ->
        val t = Thread(r, "lvguo-sync")
        t.isDaemon = true
        t
    }

    @Volatile private var initialized = false
    @Volatile private var historyLoaded = false
    @Volatile private var historyOk = false
    private val HISTORY_WAITERS = mutableListOf<HistoryReady>()

    fun interface HistoryReady { fun finished(success: Boolean) }

    @JvmStatic
    @Synchronized
    fun init() {
        if (initialized) return
        initialized = true
        Store.setSync(this)
        SYNC_POOL.execute {
            Session.refreshFromCore()
            pullSyncInternal()
        }
    }

    @JvmStatic
    fun keepAlive() { SYNC_POOL.execute { Session.refreshFromCore() } }

    @JvmStatic
    fun keepAliveIfStale() { SYNC_POOL.execute { Session.refreshFromCore() } }

    @JvmStatic
    fun preloadHistory() { SYNC_POOL.execute { pullSyncInternal() } }

    @JvmStatic
    @Synchronized
    fun historyReady(): Boolean = historyLoaded

    @JvmStatic
    fun whenHistoryReady(callback: HistoryReady?) {
        if (callback == null) return
        val done: Boolean
        val ok: Boolean
        synchronized(this) {
            done = historyLoaded
            ok = historyOk
            if (!done) HISTORY_WAITERS.add(callback)
        }
        if (done) callback.finished(ok)
    }

    @JvmStatic
    fun pull() { SYNC_POOL.execute { pullSyncInternal() } }

    @JvmStatic
    fun flushProgress() {
        // Core 每次接收 progress.report 时即已同步落盘与排队上云
    }

    @JvmStatic
    @Synchronized
    fun historyClearStatus(id: Long): String = "done"

    private fun pullSyncInternal() {
        var ok = false
        val gen = Session.generation()
        try {
            val hist = Account.history(120)
            Store.replaceFromCloudIfCurrent("history", hist, gen)
            if (Session.loggedIn()) {
                val favs = Account.favorites()
                Store.replaceFromCloudIfCurrent("fav", favs, gen)
            }
            ok = true
        } catch (ignored: Throwable) {}

        val waiters: List<HistoryReady>
        synchronized(this) {
            historyLoaded = true
            historyOk = ok
            waiters = ArrayList(HISTORY_WAITERS)
            HISTORY_WAITERS.clear()
        }
        for (cb in waiters) {
            try { cb.finished(ok) } catch (ignored: RuntimeException) {}
        }
    }

    override fun favorite(seriesId: String?, add: Boolean) {
        SYNC_POOL.execute {
            try {
                if (Session.loggedIn()) Account.setFavorite(seriesId, add)
            } catch (ignored: Throwable) {}
        }
    }

    override fun historyDeleted(entries: List<Store.Item>) {
        SYNC_POOL.execute {
            try { Account.deleteHistory(entries) } catch (ignored: Throwable) {}
        }
    }

    override fun historyCleared(localEntries: List<Store.Item>, requestedAt: Long): Long {
        historyDeleted(localEntries)
        return System.currentTimeMillis()
    }

    override fun progress(seriesId: String?, vid: String?, episodeIndex: Int, positionMs: Int, durationMs: Int) {
        val cur = Store.watched(seriesId)
        val epCount = if (cur != null) Math.max(0, cur.episodeCount) else 0
        SYNC_POOL.execute {
            try {
                Account.uploadProgress(seriesId, vid, episodeIndex, positionMs, durationMs, epCount)
            } catch (ignored: Throwable) {}
        }
    }
}
