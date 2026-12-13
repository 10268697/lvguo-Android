package ink.pengfei.lvguo.ui.page

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.ui.Page
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.widget.CardGrid
import ink.pengfei.lvguo.ui.widget.FocusScrollView
import ink.pengfei.lvguo.ui.widget.PosterCard
import java.util.HashSet

/**
 * 「查看全部」页：横向行里只放前 10 部，最后一张「查看全部」进到这里，用网格一次看全。
 * 数据可以是一份现成的列表（观看历史、收藏），也可以是分页接口（榜单、推荐）——滚到底自动加载，不用按「加载更多」。
 */
open class ListPage : Page {
    /** 分页数据源：返回这一页的剧，以及下一页的游标（没有更多时 more=false）。 */
    fun interface Source {
        fun load(cursor: Int): Chunk?
    }

    class Chunk(@JvmField val items: List<Series>, @JvmField val next: Int, @JvmField val more: Boolean)

    /** 给每张卡片额外绑定行为（比如长按删除），可为空。 */
    fun interface Binder {
        fun bind(card: PosterCard, s: Series)
    }

    companion object {
        /** 现成列表的便捷写法。 */
        @JvmStatic
        fun of(title: String, all: List<Series>, binder: Binder?): ListPage {
            return ListPage(title, { ListPage.Chunk(ArrayList(all), all.size, false) }, binder)
        }
    }

    private val title: String
    private val source: Source
    private val binder: Binder?
    private var grid: CardGrid? = null
    private var count: TextView? = null
    private var status: TextView? = null
    private var scroll: ScrollView? = null
    private val seen = HashSet<String>()
    private var cursor = 0
    private var generation = 0
    private var loading = false
    private var more = true
    private var started = false

    constructor(title: String, source: Source, binder: Binder?) {
        this.title = title
        this.source = source
        this.binder = binder
    }

    override fun build(): View {
        val c = ctx!!
        val root = FrameLayout(c)
        root.setBackgroundColor(Ui.BG)
        root.setTag("ListPage")
        scroll = FocusScrollView(c)
        scroll!!.isVerticalScrollBarEnabled = false
        scroll!!.clipToPadding = false
        val col = Ui.column(c)
        Ui.padding(col, 16f, 24f, 16f, 32f)
        col.clipChildren = false
        val head = Ui.row(c)
        head.gravity = Gravity.BOTTOM
        head.addView(Ui.text(c, title, 24f, Ui.TEXT, true))
        count = Ui.text(c, "", 15f, Ui.TEXT_3, false)
        val cl = Ui.lp(-2, -2)
        cl.leftMargin = Ui.dp(c, 14f)
        cl.bottomMargin = Ui.dp(c, 4f)
        head.addView(count, cl)
        col.addView(head, Ui.lp(-1, -2))
        val tip = Ui.text(c, "点击卡片查看 · 返回回到上一页", 13f, Ui.TEXT_3, false)
        val tl = Ui.lp(-2, -2)
        tl.topMargin = Ui.dp(c, 6f)
        col.addView(tip, tl)
        grid = CardGrid(c, Ui.GRID_CARD_W, Ui.GRID_CARD_H, 18)
        grid!!.setLeftAligned(true)
        grid!!.setOnPick { host!!.openDetail(it) }
        if (binder != null) grid!!.setOnBindCard { card, s -> binder.bind(card, s) }
        grid!!.setOnNearEnd { load() }
        val gl = Ui.lp(-1, -2)
        gl.topMargin = Ui.dp(c, 24f)
        col.addView(grid, gl)
        status = Ui.text(c, "", 14f, Ui.TEXT_3, false)
        status!!.gravity = Gravity.CENTER
        Ui.padding(status!!, 0f, 18f, 0f, 0f)
        col.addView(status, Ui.lp(-1, -2))
        scroll!!.addView(col, FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        scroll!!.viewTreeObserver.addOnScrollChangedListener {
            val child = scroll!!.getChildAt(0)
            if (child != null && child.height - scroll!!.scrollY - scroll!!.height < Ui.dp(c, 500f)) load()
        }
        return root
    }

    override fun onShow() {
        if (started) return
        started = true
        grid!!.showLoading()
        load()
    }

    private fun load() {
        if (loading || !more) return
        loading = true
        val token = generation
        val at = cursor
        App.io().execute {
            try {
                val chunk = source.load(at) ?: return@execute
                host!!.runOnUiThread {
                    if (token != generation) return@runOnUiThread
                    loading = false
                    cursor = chunk.next
                    more = chunk.more
                    val add = ArrayList<Series>()
                    for (s in chunk.items) if (s.seriesId != null && seen.add(s.seriesId!!)) add.add(s)
                    val first = grid!!.count() == 0
                    grid!!.append(add)
                    count!!.text = if (more) "" else "共 ${seen.size} 部"
                    status!!.text = if (seen.isEmpty()) "这里还没有内容" else if (more) "" else "已经到底了"
                    if (first && grid!!.count() > 0) grid!!.focusFirst()
                    // 这一页都是重复的、或者还不够铺满三屏行，就继续往下取（不用等用户滚到底）
                    if (more && (add.isEmpty() || seen.size < 30)) load()
                }
            } catch (e: Exception) {
                host!!.runOnUiThread {
                    if (token != generation) return@runOnUiThread
                    loading = false
                    grid!!.finishLoading()
                    status!!.text = "加载失败，稍后再试"
                }
            }
        }
    }

    /** 删除一部（例如从观看历史/收藏里移除）后就地更新，焦点留在附近。 */
    fun remove(seriesId: String) {
        if (grid == null || !seen.remove(seriesId)) return
        grid!!.remove(seriesId)
        count!!.text = if (more) "" else "共 ${seen.size} 部"
        if (seen.isEmpty()) {
            status!!.text = "这里还没有内容"
            host!!.closeOverlay()
        }
    }

    override fun focusFirst() {
        if (grid != null && grid!!.count() > 0) grid!!.focusFirst()
    }
}
