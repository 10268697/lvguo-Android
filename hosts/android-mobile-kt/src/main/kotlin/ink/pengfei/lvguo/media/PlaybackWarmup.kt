package ink.pengfei.lvguo.media

import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.store.Store
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Debounced metadata warmup; never downloads an entire episode on each focus change. */
object PlaybackWarmup {
    private val EXEC = Executors.newSingleThreadScheduledExecutor()
    private var pending: ScheduledFuture<*>? = null
    @Volatile private var last: String? = null
    @Volatile private var generation = 0

    @JvmStatic
    @Synchronized
    fun cancel() {
        generation++
        pending?.cancel(false)
        pending = null
    }

    @JvmStatic
    @Synchronized
    fun schedule(id: String?) {
        if (id == null || id == last) return
        pending?.cancel(false)
        val token = ++generation
        pending = EXEC.schedule({
            try {
                val detail = Repo.detail(id)
                if (token != generation) return@schedule
                if (detail.episodes.isNotEmpty()) {
                    var epIdx = 0
                    val watched = Store.watched(id)
                    if (watched != null && watched.episodeIndex >= 0 && watched.episodeIndex < detail.episodes.size) {
                        epIdx = watched.episodeIndex
                    }
                    Repo.play(detail.episodes[epIdx].vid, Repo.DEVICE_LEVEL_H265)
                }
                last = id
            } catch (ignored: Exception) {
            }
        }, 300, TimeUnit.MILLISECONDS)
    }
}
