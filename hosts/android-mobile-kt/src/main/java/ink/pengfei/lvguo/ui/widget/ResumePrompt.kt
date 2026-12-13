package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.PlaybackHostActivity
import ink.pengfei.lvguo.PlayerActivity
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.Catalog
import ink.pengfei.lvguo.net.LibrarySync
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.store.Store
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.Ui
import java.util.Locale
import kotlin.math.min

/**
 * 启动时「继续观看」：上次没看完的剧弹窗询问，按确定续播，返回或「关闭」不播。
 * 设置 → 播放 →「启动续播」可改成「直接继续播放」或「不提示」。
 */
object ResumePrompt {
    private var shownThisLaunch = false

    fun interface CanShow {
        fun allowed(): Boolean
    }

    /** Wait for cloud history to be merged; never automatically resume an unverified old row. */
    @JvmStatic
    fun afterHistoryReady(host: Activity, canShow: CanShow) {
        if (shownThisLaunch || App.prefs().getInt("resume_on_launch", 0) == 2) return
        val generation = Session.generation()
        LibrarySync.whenHistoryReady { success ->
            if (!success) return@whenHistoryReady
            host.window.decorView.post {
                if (host.isFinishing || host.isDestroyed || generation != Session.generation() || !canShow.allowed()) return@post
                maybeShow(host)
            }
        }
    }

    /** 只在每次启动时调用一次。 */
    /** @return 是否弹了窗或直接去续播了（这时不再叠加别的启动提示） */
    @JvmStatic
    fun maybeShow(host: Activity): Boolean {
        if (shownThisLaunch || !LibrarySync.historyReady()) return false
        shownThisLaunch = true
        val mode = App.prefs().getInt("resume_on_launch", 0)
        if (mode == 2) return false
        val history = Store.history()
        if (history.isEmpty()) return false
        val last = history[0]
        if (last.seriesId == null || Store.completed(last.seriesId)) return false
        if (mode == 1) {
            play(host, last)
            return true
        }
        show(host, last)
        return true
    }

    @JvmStatic
    fun play(host: Activity, it: Store.Item) {
        val intent = Intent(host, PlayerActivity::class.java)
        intent.putExtra("series_id", it.seriesId)
        intent.putExtra("title", it.title)
        intent.putExtra("cover", Store.bestCover(it.seriesId, it.cover))
        intent.putExtra("index", it.episodeIndex)
        if (it.vid != null) intent.putExtra(PlaybackHostActivity.EXTRA_VID, it.vid)
        intent.putExtra(PlaybackHostActivity.EXTRA_EPISODE_NO, it.lastEpisode)
        var pos = it.positionMs
        if (it.durationMs > 0 && pos >= it.durationMs - 1500) pos = 0
        intent.putExtra("position_ms", pos)
        if (host is PlaybackHostActivity) host.releaseForExternalPlayback()
        host.startActivity(intent)
    }

    private fun show(host: Activity, item: Store.Item) {
        val d = Dialog(host)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = Ui.row(host)
        panel.gravity = Gravity.CENTER_VERTICAL
        Ui.padding(panel, 24f, 24f, 28f, 24f)
        panel.background = Ui.roundStroke(host, Ui.SURFACE, 20f, Ui.SEPARATOR, 1f)

        val coverFrame = RoundFrame(host, 12f)
        coverFrame.background = Ui.round(host, Ui.SKELETON, 12f)
        val cover = ImageView(host)
        cover.scaleType = ImageView.ScaleType.CENTER_CROP
        coverFrame.addView(cover, FrameLayout.LayoutParams(-1, -1))
        panel.addView(coverFrame, Ui.lp(Ui.dp(host, 112f), Ui.dp(host, 158f)))

        val info = Ui.column(host)
        val top = Ui.row(host)
        top.gravity = Gravity.END or Gravity.TOP
        val close = Ui.action(host, "关闭", IconView.CLOSE, false)
        Ui.padding(close, 14f, 0f, 16f, 0f)
        close.minHeight = Ui.dp(host, 34f)
        top.addView(close, Ui.lp(-2, Ui.dp(host, 34f)))
        info.addView(top, Ui.lp(-1, Ui.dp(host, 46f)))
        val details = Ui.column(host)
        val title = Ui.text(host, item.title ?: "", 22f, Ui.TEXT, true)
        title.maxLines = 2
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        details.addView(title, Ui.lp(-1, -2))
        var where = "第 ${kotlin.math.max(1, item.lastEpisode)} 集"
        if (item.positionMs > 0) where += " · 看到 ${fmt(item.positionMs)}"
        val meta = Ui.text(host, where, 15f, Ui.TEXT_2, false)
        val ml = Ui.lp(-1, -2)
        ml.topMargin = Ui.dp(host, 8f)
        details.addView(meta, ml)
        val tags = Ui.text(host, "", 13f, Ui.TEXT_3, false)
        val cast = Ui.text(host, "", 13f, Ui.TEXT_3, false)
        for (t in arrayOf(tags, cast)) {
            t.isSingleLine = true
            t.ellipsize = android.text.TextUtils.TruncateAt.END
            t.maxWidth = Ui.dp(host, 320f)
            t.text = " "
            t.visibility = View.INVISIBLE
            val xl = Ui.lp(-2, -2)
            xl.topMargin = Ui.dp(host, 6f)
            details.addView(t, xl)
        }
        val sid = item.seriesId
        App.io().execute {
            try {
                val det = Repo.detail(sid)
                val parts = ArrayList<String>()
                if (det.episodes.size > 0) parts.add("全 ${det.episodes.size} 集")
                if (!det.hotTag.isNullOrEmpty()) parts.add(det.hotTag)
                var category = ""
                val all = Catalog.cached()
                if (all != null) for (x in all) if (sid == x.seriesId && x.category != null) {
                    category = x.category ?: ""
                    break
                }
                for (c in Browse.categoryNames(category).split(",")) {
                    if (c.trim().isNotEmpty() && parts.size < 4) parts.add(c.trim())
                }
                val tagText = android.text.TextUtils.join("  ·  ", parts)
                val actors = det.actors.subList(0, min(3, det.actors.size))
                val castText = if (actors.isEmpty()) "" else "主演  " + android.text.TextUtils.join(" / ", actors)
                host.runOnUiThread {
                    if (!d.isShowing) return@runOnUiThread
                    if (tagText.isNotEmpty()) { tags.text = tagText; tags.visibility = View.VISIBLE }
                    if (castText.isNotEmpty()) { cast.text = castText; cast.visibility = View.VISIBLE }
                }
            } catch (ignored: Exception) {
            }
        }
        info.addView(details, Ui.lp(-1, -2))
        val actions = Ui.row(host)
        actions.gravity = Gravity.END or Gravity.BOTTOM
        val go = Ui.action(host, "继续观看", IconView.PLAY, true)
        actions.addView(go, Ui.lp(-2, Ui.dp(host, 46f)))
        info.addView(actions, Ui.lp(-1, Ui.dp(host, 46f)))
        val il = Ui.lp(0, -2, 1f)
        il.leftMargin = Ui.dp(host, 22f)
        panel.addView(info, il)

        go.setOnClickListener { d.dismiss(); play(host, item) }
        close.setOnClickListener { d.dismiss() }
        d.setContentView(panel)
        Ui.popIn(panel)
        Ui.closeOnBack(d)
        d.show()
        val w = d.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(min(Ui.dp(host, 600f), host.resources.displayMetrics.widthPixels - Ui.dp(host, 40f)), -2)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.6f)
        }
        go.requestFocus()
        ImageLoader.load(Store.bestCover(item.seriesId, item.cover), cover, Ui.dp(host, 224f), Ui.dp(host, 316f))
    }

    private fun fmt(ms: Int): String {
        val s = kotlin.math.max(0, ms / 1000)
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }
}
