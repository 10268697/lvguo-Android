package ink.pengfei.lvguo.ui.page

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.PlaybackHostActivity
import ink.pengfei.lvguo.PlayerActivity
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.Catalog
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.store.Store
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.Page
import ink.pengfei.lvguo.ui.RootActivity
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.widget.CardGrid
import ink.pengfei.lvguo.ui.widget.FocusScrollView
import ink.pengfei.lvguo.ui.widget.HScrollRow
import ink.pengfei.lvguo.ui.widget.MoreTile
import ink.pengfei.lvguo.ui.widget.PosterCard
import org.json.JSONArray
import java.util.HashSet
import java.util.UUID
import kotlin.math.max

/**
 * 首页：上方是跟随焦点变化的「看板」（大标题 + 集数热度 + 简介，背后是 CoverBackdrop 的主视觉），
 * 下方是「继续观看」横排和「为你推荐」海报墙。看板固定不滚动，只有下方内容区滚动。
 */
open class HomePage : Page() {
    companion object {
        private const val BILLBOARD_DP = 240   // 手机竖屏顶部封面看板
        private val FEEDS = arrayOf("", "cate_36", "cate_37", "cate_395", "cate_739", "cate_308", "cate_165", "cate_760", "cate_1024", "cate_1040", "cate_19", "cate_466", "cate_43", "cate_273", "cate_127", "cate_390", "cate_303", "cate_1038", "cate_1049")
        private const val SHELF_MAX = 10

        /** 拼图用「还没露出来」的那几部（第 11 部起）的封面。 */
        @JvmStatic
        fun coversAfter(items: List<Series>, from: Int): List<String> {
            val out = ArrayList<String>()
            for (i in from until items.size) {
                if (out.size >= 4) break
                val cover = items[i].cover
                if (cover != null) out.add(cover)
            }
            for (i in items.indices) {
                if (out.size >= 4) break
                val cover = items[i].cover
                if (cover != null) out.add(cover)
            }
            return out
        }

        private fun chain(a: View.OnFocusChangeListener?, b: View.OnFocusChangeListener): View.OnFocusChangeListener {
            return View.OnFocusChangeListener { v, has ->
                a?.onFocusChange(v, has)
                b.onFocusChange(v, has)
            }
        }

        private fun copy(list: List<Series>): List<Series> = ArrayList(list)

        private fun seriesOf(it: Store.Item): Series {
            val s = Series()
            s.seriesId = it.seriesId
            s.title = it.title
            s.cover = Store.bestCover(it.seriesId, it.cover)
            s.firstVid = it.vid
            s.episodeCount = it.episodeCount
            return s
        }

        /** 榜单分页数据源（查看全部页用，滚到底自动续页）。 */
        private fun board(board: String): ListPage.Source {
            val session = arrayOf(UUID.randomUUID().toString())
            return ListPage.Source { cursor ->
                val r = Browse.page(board, "", cursor, session[0])
                if (r.session != null && r.session!!.isNotEmpty()) session[0] = r.session
                ListPage.Chunk(r.items, r.next, r.more && r.items.isNotEmpty())
            }
        }

        private fun rankLine(s: Series): String {
            return if (s.showRank && s.rank > 0) "热播榜 TOP ${s.rank}" else "今日推荐"
        }

        private fun tags(raw: String?, max: Int): List<String> {
            val out = ArrayList<String>()
            if (raw.isNullOrEmpty()) return out
            if (!raw.trim().startsWith("[")) {
                // 已转成「脑洞,重生」的纯文本
                for (n in raw.split("[,，|/]".toRegex())) {
                    val t = n.trim()
                    if (t.isNotEmpty() && out.size < max) out.add(t)
                }
                return out
            }
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    if (out.size >= max) break
                    val t = arr.optJSONObject(i)
                    val name = t?.optString("name") ?: ""
                    if (name.isNotEmpty()) out.add(name)
                }
            } catch (ignored: Exception) {
            }
            return out
        }

        private fun isInside(parent: View, v: View): Boolean {
            var cur: View? = v
            while (cur != null) {
                if (cur === parent) return true
                cur = cur.parent as? View
            }
            return false
        }
    }

    private var scroll: ScrollView? = null
    private var column: LinearLayout? = null
    private var resumeSection: LinearLayout? = null
    private var resumeRow: HScrollRow? = null
    private var grid: CardGrid? = null
    private var more: TextView? = null
    private var status: TextView? = null
    private var eyebrow: TextView? = null
    private var title: TextView? = null
    private var meta: TextView? = null
    private var intro: TextView? = null
    private var info: LinearLayout? = null
    private var first: View? = null
    private var gridTitle: View? = null
    private var loading = false
    private var started = false
    private var hasMore = true
    private var feedFirstPage = true
    private var billboardFromUser = false
    private var autoFocus = true
    private var cursor = 0
    private var navId = 0
    private var generation = 0
    private var feedIndex = 0
    private var feedsVisited = 0
    private var emptyPages = 0
    private var session = UUID.randomUUID().toString()
    private val seen = HashSet<String?>()
    private var shownId = ""
    private val detailFilled = HashSet<String>()
    private var channelRow: LinearLayout? = null
    private var channel = Browse.CH_RECOMMEND
    private val channelChips = ArrayList<TextView>()
    private var channelsLoaded = false
    private var favShelf: HScrollRow? = null
    private var hotShelf: HScrollRow? = null
    private var newShelf: HScrollRow? = null
    private var boardsLoaded = false
    private var listening = false
    private var lastContinueSig = ""
    private var lastContinueTopId = ""
    private var searchButton: TextView? = null

    private val libraryListener = object : Store.Listener {
        override fun onLibraryChanged() {
            if (root != null && root!!.isShown) {
                renderContinue()
                renderShelves()
            }
        }
    }

    override fun build(): View {
        val c = ctx!!
        val root = FrameLayout(c)
        // 内容区滚动时必须裁剪在看板下方，否则会画到看板文字上。
        root.clipChildren = true

        // ---------- 看板（固定）
        info = Ui.column(c)
        info!!.setPadding(Ui.dp(c, 16f), Ui.dp(c, 64f), 0, 0)   // 顶部给搜索/遥控按钮让位，避免压住标题
        eyebrow = Ui.text(c, "", 13f, Ui.ACCENT_TEXT, true)
        eyebrow!!.letterSpacing = .08f
        info!!.addView(eyebrow, Ui.lp(-2, -2))
        title = Ui.text(c, "", 28f, Ui.TEXT, true)
        title!!.maxLines = 2
        title!!.ellipsize = android.text.TextUtils.TruncateAt.END
        title!!.setLineSpacing(0f, 1f)
        title!!.letterSpacing = -.01f
        val tl = Ui.lp(-1, -2)
        tl.topMargin = Ui.dp(c, 10f)
        info!!.addView(title, tl)
        meta = Ui.text(c, "", 15f, Ui.TEXT_2, false)
        meta!!.isSingleLine = true
        val ml = Ui.lp(-1, -2)
        ml.topMargin = Ui.dp(c, 10f)
        info!!.addView(meta, ml)
        intro = Ui.ellipsis(c, "", 14f, Ui.TEXT_2, 2)
        intro!!.setLineSpacing(Ui.dp(c, 4f).toFloat(), 1f)
        val il = Ui.lp(-1, -2)
        il.topMargin = Ui.dp(c, 10f)
        info!!.addView(intro, il)
        val infoW = c.resources.displayMetrics.widthPixels - Ui.dp(c, 16f)
        val infoLp = FrameLayout.LayoutParams(infoW, Ui.dp(c, BILLBOARD_DP.toFloat()))   // 文字留在封面渐隐区内，不压到人脸
        root.addView(info, infoLp)

        // 右上角：只保留搜索（手机版已移除「手机遥控」TV 入口）
        val tools = Ui.row(c)
        searchButton = topButton("搜索短剧", IconView.SEARCH) { host!!.openSearch() }
        tools.addView(searchButton, Ui.lp(-2, -2))
        val tlp = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
        tlp.topMargin = Ui.dp(c, 12f)
        tlp.rightMargin = Ui.dp(c, 16f)
        root.addView(tools, tlp)
        searchButton!!.nextFocusUpId = searchButton!!.id
        first = null

        // ---------- 可滚动内容
        scroll = object : FocusScrollView(c) {
            override fun shouldScrollOnFocus(focused: View): Boolean {
                return focused !is PosterCard
            }
        }
        scroll!!.setFillViewport(true)
        scroll!!.isVerticalScrollBarEnabled = false
        scroll!!.overScrollMode = View.OVER_SCROLL_NEVER
        scroll!!.clipToPadding = true
        scroll!!.clipChildren = true
        scroll!!.isFocusable = false
        scroll!!.isVerticalFadingEdgeEnabled = true
        scroll!!.setFadingEdgeLength(Ui.dp(c, 18f))
        column = Ui.column(c)
        column!!.setPadding(Ui.dp(c, 16f), Ui.dp(c, 6f), Ui.dp(c, 16f), Ui.dp(c, 24f))
        column!!.clipChildren = false
        scroll!!.addView(column, FrameLayout.LayoutParams(-1, -2))
        val sl = FrameLayout.LayoutParams(-1, -1)
        sl.topMargin = Ui.dp(c, BILLBOARD_DP.toFloat())
        root.addView(scroll, sl)

        resumeSection = Ui.column(c)
        resumeSection!!.clipChildren = false
        resumeSection!!.addView(sectionTitle("继续观看", null), Ui.lp(-1, -2))
        resumeRow = HScrollRow(c, 18)
        resumeSection!!.addView(resumeRow, Ui.lp(-1, -2))
        val rsl = Ui.lp(-1, -2)
        rsl.bottomMargin = Ui.dp(c, 18f)
        column!!.addView(resumeSection, rsl)
        resumeSection!!.visibility = View.GONE

        // 首页只放：继续观看 / 为你推荐。榜单在「榜单」页、收藏在「我的」页，不在首页重复

        // 「为你推荐」标题后面跟频道（推荐 / 漫剧 / 真人剧，按账号下发；只有一个频道时不显示）
        val gt = Ui.row(c)
        gt.gravity = Gravity.CENTER_VERTICAL
        gt.addView(Ui.text(c, "为你推荐", 19f, Ui.TEXT, true), Ui.lp(-2, -2))
        channelRow = Ui.row(c)
        channelRow!!.clipChildren = false
        val crl = Ui.lp(-2, -2)
        crl.leftMargin = Ui.dp(c, 16f)
        gt.addView(channelRow, crl)
        gt.minimumHeight = Ui.dp(c, 44f)
        gt.clipChildren = false
        Ui.padding(gt, 0f, 0f, 0f, 6f)
        gridTitle = gt
        column!!.addView(gridTitle, Ui.lp(-1, -2))

        grid = CardGrid(c, Ui.GRID_CARD_W, Ui.GRID_CARD_H, 18)
        grid!!.setLeftAligned(true)
        grid!!.setOnPick { host!!.openDetail(it) }
        grid!!.setOnBindCard { card, s ->
            card.onHighlighted = { ink.pengfei.lvguo.media.PlaybackWarmup.schedule(s.seriesId) }
            card.onFocused = Runnable {
                billboardFromUser = true
                showInfo(s, rankLine(s))
                snapTo(card)
            }
        }
        column!!.addView(grid, Ui.lp(-1, -2))
        status = Ui.text(c, "", 13f, Ui.TEXT_3, false)
        status!!.gravity = Gravity.CENTER
        Ui.padding(status!!, 0f, 16f, 0f, 8f)
        column!!.addView(status, Ui.lp(-1, -2))
        more = Ui.action(c, "继续发现", -1, false)
        more!!.visibility = View.GONE   // 自动加载，不需要手动点
        grid!!.setOnNearEnd { loadMore() }
        more!!.setOnClickListener { loadMore() }
        val mlp = Ui.lp(-2, Ui.dp(c, 44f))
        mlp.gravity = Gravity.CENTER_HORIZONTAL
        mlp.topMargin = Ui.dp(c, 8f)
        column!!.addView(more, mlp)
        scroll!!.viewTreeObserver.addOnScrollChangedListener { requestMoreIfNear() }
        return root
    }

    private fun loadChannels() {
        if (channelsLoaded || !Session.loggedIn()) return
        channelsLoaded = true
        App.io().execute {
            val list = Browse.feedChannels()
            host!!.runOnUiThread {
                if (root != null && list.size > 1) buildChannels(list)
                else if (list.size <= 1) channelsLoaded = false
            }
        }
    }

    private fun buildChannels(list: List<Array<String>>) {
        val c = ctx!!
        channelRow!!.removeAllViews()
        channelChips.clear()
        for (ch in list) {
            val chip = Ui.text(c, ch[1], 15f, Ui.TEXT_2, false)
            chip.isSingleLine = true
            chip.isFocusable = true
            chip.id = View.generateViewId()
            chip.setIncludeFontPadding(false)
            chip.gravity = Gravity.CENTER
            Ui.padding(chip, 12f, 0f, 12f, 0f)
            chip.setTag(ch[0])
            if (android.os.Build.VERSION.SDK_INT >= 26) chip.setDefaultFocusHighlightEnabled(false)
            chip.onFocusChangeListener = View.OnFocusChangeListener { _, _ -> paintChannels() }
            chip.setOnClickListener {
                if (ch[0] != channel) {
                    channel = ch[0]
                    paintChannels()
                    reset()
                }
            }
            val lp = Ui.lp(-2, Ui.dp(c, 32f))
            lp.rightMargin = Ui.dp(c, 4f)
            channelRow!!.addView(chip, lp)
            channelChips.add(chip)
        }
        if (channelChips.isNotEmpty()) {
            channelChips[0].nextFocusLeftId = navId
            val last = channelChips[channelChips.size - 1]
            last.nextFocusRightId = last.id
        }
        paintChannels()
    }

    /** 与分类页筛选项同一套状态：聚焦实心高亮，选中品牌色淡底，其余只留文字。 */
    private fun paintChannels() {
        val c = ctx!!
        for (v in channelChips) {
            val on = channel == v.tag
            val focus = v.hasFocus()
            if (focus) {
                v.background = Ui.pill(c, Ui.FOCUS_FILL)
                v.setTextColor(Ui.ON_FOCUS)
            } else if (on) {
                v.background = Ui.pill(c, Ui.TINT_PRIMARY)
                v.setTextColor(Ui.ACCENT_TEXT)
            } else {
                v.background = null
                v.setTextColor(Ui.TEXT_2)
            }
            v.setTypeface(null, if (focus || on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    private fun sectionTitle(text: String, action: View?): LinearLayout {
        val c = ctx!!
        val row = Ui.row(c)
        row.addView(Ui.text(c, text, 19f, Ui.TEXT, true), Ui.lp(0, -2, 1f))
        if (action != null) row.addView(action, Ui.lp(-2, Ui.dp(c, 38f)))
        // Keep section title rows the same height.
        row.minimumHeight = Ui.dp(c, 44f)
        Ui.padding(row, 0f, 0f, 0f, 6f)
        return row
    }

    /** 一行横向海报（标题 + 卡片行），默认隐藏，有数据再显示。 */
    private fun shelf(shelfTitle: String): HScrollRow {
        val c = ctx!!
        val sec = Ui.column(c)
        sec.clipChildren = false
        sec.addView(sectionTitle(shelfTitle, null), Ui.lp(-1, -2))
        val row = HScrollRow(c, 18)
        sec.addView(row, Ui.lp(-1, -2))
        val lp = Ui.lp(-1, -2)
        lp.bottomMargin = Ui.dp(c, 18f)
        column!!.addView(sec, lp)
        sec.visibility = View.GONE
        return row
    }

    /** 横向行只放前 SHELF_MAX 部，超出时最后一张是「查看全部」，进入完整列表页。 */
    private fun fillShelf(row: HScrollRow, items: List<Series>, shelfTitle: String, all: ListPage.Source, moreKnown: Boolean) {
        val c = ctx!!
        val hadFocus = row.hasFocusInside()
        row.clear()
        var n = 0
        for (s in items) {
            if (n++ >= SHELF_MAX) break
            val card = PosterCard(c, s, Ui.CARD_W, Ui.CARD_H)
            card.onFocused = Runnable {
                billboardFromUser = true
                showInfo(s, rankLine(s))
                snapTo(card)
            }
            card.onHighlighted = { ink.pengfei.lvguo.media.PlaybackWarmup.schedule(s.seriesId) }
            card.setOnClickListener { host!!.openDetail(s) }
            if (n == 1) card.nextFocusLeftId = navId
            row.add(card)
        }
        if (row.size() > 0 && (items.size > SHELF_MAX || moreKnown)) {
            addMoreTile(row, shelfTitle, all, items, if (moreKnown) 0 else items.size - SHELF_MAX)
        }
        (row.parent as View).visibility = if (row.size() > 0) View.VISIBLE else View.GONE
        if (hadFocus && row.size() > 0 && !row.focusRemembered()) row.focusFirst()
    }

    private fun addMoreTile(row: HScrollRow, shelfTitle: String, all: ListPage.Source, items: List<Series>, remaining: Int) {
        val c = ctx!!
        val tile = MoreTile(c, Ui.CARD_W, Ui.CARD_H, coversAfter(items, SHELF_MAX), remaining) {
            host!!.openList(ListPage(shelfTitle, all, null))
        }
        tile.onFocusChangeListener = chain(tile.onFocusChangeListener, View.OnFocusChangeListener { v, has ->
            if (has) snapTo(v)
        })
        row.add(tile)
    }

    private fun renderShelves() {
        if (favShelf == null) return
        val favs = ArrayList<Series>()
        for (it in Store.favorites()) {
            val s = Series()
            s.seriesId = it.seriesId
            s.title = it.title
            s.cover = Store.bestCover(it.seriesId, it.cover)
            s.firstVid = it.vid
            s.episodeCount = it.episodeCount
            favs.add(s)
        }
        val favAll = copy(favs)
        fillShelf(favShelf!!, favs, "我的收藏", { ListPage.Chunk(favAll, favAll.size, false) }, false)
    }

    /**
     * 让聚焦的卡片所在的分区（或网格里的那一行）滚到可见区顶部。
     * 之前只认「继续观看」和网格两种卡片，收藏/热播/新剧几行的卡片会算错位置 → 页面不滚动、焦点跑到屏幕外。
     */
    private fun snapTo(card: View) {
        var section: View = card
        while (section.parent is View && section.parent !== column) section = section.parent as View
        if (section.parent !== column) return
        val y: Int
        if (section === grid) {
            var row: View = card
            while (row.parent is View && row.parent !== grid) row = row.parent as View
            y = if (row === grid!!.getChildAt(0)) gridTitle!!.top else grid!!.top + row.top - Ui.dp(ctx!!, 14f)
        } else y = section.top
        // 最上面一个分区：保持在顶部不动（之前会往上滚 12dp，导致简介和分区标题的间距忽大忽小）
        var firstVisible: View? = null
        for (i in 0 until column!!.childCount) {
            if (column!!.getChildAt(i).visibility == View.VISIBLE) {
                firstVisible = column!!.getChildAt(i)
                break
            }
        }
        val atTop = section === firstVisible || (section === grid && firstVisible === gridTitle && y == gridTitle!!.top)
        scroll!!.smoothScrollTo(0, if (atTop) 0 else max(0, y - Ui.dp(ctx!!, 6f)))
        // 兜底：动画被打断或布局刚变化时，确认卡片确实在可见区内，不在就直接跳过去
        card.postDelayed({
            if (!card.hasFocus() || !card.isAttachedToWindow) return@postDelayed
            var top = 0
            var v: View? = card
            while (v != null && v !== scroll) {
                top += v.top
                v = v.parent as? View
            }
            val sy = scroll!!.scrollY
            val h = scroll!!.height
            if (top < sy || top + card.height > sy + h) scroll!!.smoothScrollTo(0, max(0, top - Ui.dp(ctx!!, 50f)))
        }, 450)
    }

    /** 看板换成某部剧的资料；同一部剧不重复刷新，避免焦点来回时闪动。 */
    private fun showInfo(s: Series, kicker: String?) {
        val id = s.seriesId ?: ""
        eyebrow!!.text = kicker ?: ""
        if (id == shownId) return
        shownId = id
        title!!.text = s.title ?: ""
        val parts = ArrayList<String>()
        if (s.episodeCount > 0) parts.add("全 ${s.episodeCount} 集")
        val heat = s.playText()
        if (heat.isNotEmpty()) parts.add(heat)
        parts.addAll(tags(s.category, 3))
        meta!!.text = android.text.TextUtils.join("  ·  ", parts)
        intro!!.text = s.intro?.trim() ?: ""
        intro!!.visibility = if (s.intro.isNullOrEmpty() || s.intro!!.trim().isEmpty()) View.GONE else View.VISIBLE
        // 简介最多两行；标题固定一行
        intro!!.maxLines = 2
        title!!.maxLines = 1
        info!!.alpha = .35f
        info!!.animate().cancel()
        info!!.animate().alpha(1f).setDuration(220).start()
        host!!.setCoverBackground(s.cover)
        // 冷启动时片库还没缓存好，「继续观看」的剧没有简介/集数/题材：单独拉一次详情补上（每部剧只补一次）
        if ((s.intro.isNullOrEmpty() || s.intro!!.trim().isEmpty() || s.episodeCount <= 0 || s.playCount <= 0) &&
            id.isNotEmpty() && detailFilled.add(id)
        ) {
            val k = kicker
            App.io().execute {
                try {
                    val d = Repo.detail(id)
                    if (s.intro.isNullOrEmpty()) s.intro = d.intro
                    if (s.episodeCount <= 0) s.episodeCount = d.episodes.size
                    if (s.playCount <= 0) s.playCount = d.playCount
                    host!!.runOnUiThread {
                        if (id == shownId) {
                            shownId = ""
                            showInfo(s, k)
                        }
                    }
                    // 题材来自片库缓存：冷启动时片库几秒后才预热好，最多等 10 秒，拿到了再刷新一次
                    var i = 0
                    while (i < 20 && s.category.isNullOrEmpty()) {
                        val all = Catalog.cached()
                        if (all != null) for (x in all) {
                            if (id == x.seriesId && !x.category.isNullOrEmpty()) {
                                s.category = x.category
                                break
                            }
                        }
                        if (s.category.isNullOrEmpty()) Thread.sleep(500)
                        i++
                    }
                    if (!s.category.isNullOrEmpty()) {
                        host!!.runOnUiThread {
                            if (id == shownId) {
                                shownId = ""
                                showInfo(s, k)
                            }
                        }
                    }
                } catch (ignored: Exception) {
                }
            }
        }
    }

    private fun reset() {
        emptyPages = 0
        generation++
        cursor = 0
        feedFirstPage = true
        feedIndex = (feedIndex + 1) % FEEDS.size
        feedsVisited = 0
        session = UUID.randomUUID().toString()
        seen.clear()
        billboardFromUser = false
        shownId = ""
        grid!!.setData(null)
        grid!!.showLoading()
        loading = false
        hasMore = true
        loadMore()
        scroll!!.scrollTo(0, 0)
    }

    private fun requestMoreIfNear() {
        val s = scroll ?: return
        if (s.isShown && started && !loading && hasMore && emptyPages < 3 &&
            column!!.height - s.scrollY - s.height < max(s.height, Ui.dp(ctx!!, 650f))
        ) loadMore()
    }

    override fun onShow() {
        if (!listening) {
            listening = true
            Store.listen(libraryListener)
        }
        renderContinue()
        renderShelves()
        if (started) return
        started = true
        val visit = App.prefs().getInt("home_feed_visit", 0)
        feedIndex = max(0, visit) % FEEDS.size
        App.prefs().edit().putInt("home_feed_visit", (visit + 1) % FEEDS.size).apply()
        grid!!.showLoading()
        loadMore()
        loadChannels()
    }

    /** 继续观看：本地历史前 12 部，点卡片直接从上次位置续播。无变化时不重建，避免返回时闪烁割裂。 */
    private fun renderContinue() {
        val c = ctx!!
        val history = Store.history()
        val catalog = HashMap<String, Series>()
        val cached = Catalog.cached()
        if (cached != null) for (s in cached) if (s.seriesId != null) catalog[s.seriesId!!] = s
        val visibleItems = ArrayList<Store.Item>()
        val unfinished = ArrayList<Series>()
        val completedIds = Store.completedIds()
        val sig = StringBuilder()
        for (item in history) {
            // 已经整部看完的不再出现在「继续观看」（看到最后一集，或标记过已看完）
            if (completedIds.contains(item.seriesId)) continue
            if (item.episodeCount > 0 && item.lastEpisode >= item.episodeCount &&
                (item.durationMs <= 0 || item.positionMs >= item.durationMs - 15000)
            ) continue
            unfinished.add(seriesOf(item))
            if (visibleItems.size < SHELF_MAX) {
                visibleItems.add(item)
                val prog = MePage.progress(item)
                sig.append(item.seriesId).append(':').append(item.episodeIndex).append(':')
                    .append(prog ?: "").append('|')
            }
        }
        sig.append('#').append(unfinished.size)
        val nextSig = sig.toString()
        if (nextSig == lastContinueSig && (resumeRow!!.size() > 0) == visibleItems.isNotEmpty()) return
        val nextTopId = if (visibleItems.isEmpty()) "" else visibleItems[0].seriesId ?: ""
        val topChanged = lastContinueTopId.isNotEmpty() && nextTopId.isNotEmpty() && nextTopId != lastContinueTopId
        lastContinueSig = nextSig
        lastContinueTopId = nextTopId

        val hadFocus = resumeRow!!.hasFocusInside()
        resumeRow!!.clear()
        var n = 0
        for (item in visibleItems) {
            n++
            val s = Series()
            val known = catalog[item.seriesId]
            s.seriesId = item.seriesId
            s.title = item.title
            s.cover = Store.bestCover(item.seriesId, item.cover)
            if (known != null) {
                s.intro = known.intro
                s.episodeCount = known.episodeCount
                s.playCount = known.playCount
                s.category = known.category
            }
            val card = PosterCard(c, s, Ui.CARD_W, Ui.CARD_H)
            val prog = MePage.progress(item)
            if (prog != null) card.setBadge(prog)   // 进度压在封面右下角，标题下不再放文字
            card.onFocused = Runnable {
                billboardFromUser = true
                showInfo(s, if (item.lastEpisode > 0) "继续观看 · 第 ${item.lastEpisode} 集" else "继续观看")
                snapTo(card)
            }
            card.onHighlighted = { ink.pengfei.lvguo.media.PlaybackWarmup.schedule(s.seriesId) }
            card.setOnClickListener {
                val intent = Intent(host, PlayerActivity::class.java)
                intent.putExtra("series_id", item.seriesId)
                intent.putExtra("title", item.title)
                intent.putExtra("cover", s.cover)
                intent.putExtra("index", item.episodeIndex)
                if (!item.vid.isNullOrEmpty()) {
                    intent.putExtra(PlaybackHostActivity.EXTRA_VID, item.vid)
                    intent.putExtra(PlaybackHostActivity.EXTRA_EPISODE_NO, item.lastEpisode)
                }
                var pos = item.positionMs
                if (item.durationMs > 0 && pos >= item.durationMs - 1500) pos = 0
                intent.putExtra("position_ms", pos)
                if (host is PlaybackHostActivity) (host as PlaybackHostActivity).releaseForExternalPlayback()
                host!!.startActivity(intent)
            }
            if (n == 1) card.nextFocusLeftId = navId
            resumeRow!!.add(card)
        }
        if (unfinished.size > SHELF_MAX) {
            addMoreTile(
                resumeRow!!, "继续观看",
                { ListPage.Chunk(unfinished, unfinished.size, false) },
                unfinished, unfinished.size - SHELF_MAX
            )
        }
        val show = resumeRow!!.size() > 0
        resumeSection!!.visibility = if (show) View.VISIBLE else View.GONE
        if (show && topChanged) {
            resumeRow!!.smoothScrollTo(0, 0)
            resumeSection!!.alpha = 0.86f
            resumeSection!!.animate().cancel()
            resumeSection!!.animate().alpha(1f).setDuration(180).start()
        }
        if (hadFocus && show) {
            if (topChanged) resumeRow!!.focusFirst()
            else if (!resumeRow!!.focusRemembered()) resumeRow!!.focusFirst()
        }
        if (!billboardFromUser && history.isNotEmpty()) {
            val top = history[0]
            val s = Series()
            s.seriesId = top.seriesId
            s.title = top.title
            s.cover = Store.bestCover(top.seriesId, top.cover)
            val known = catalog[top.seriesId]
            if (known != null) {
                s.intro = known.intro
                s.episodeCount = known.episodeCount
                s.playCount = known.playCount
                s.category = known.category
            }
            shownId = ""
            showInfo(s, if (top.lastEpisode > 0) "继续观看 · 第 ${top.lastEpisode} 集" else "继续观看")
        }
    }

    private fun loadMore() {
        if (loading || !hasMore) return
        loading = true
        val token = generation
        val offset = cursor
        val firstPage = feedFirstPage
        val sid = session
        val filter = FEEDS[feedIndex]
        more!!.text = "•••"
        status!!.text = ""
        grid!!.showTailLoading()
        App.io().execute {
            try {
                // 登录后用账号的个性化推荐流（与红果手机首页同源）；失败才退回推荐榜
                var fetched: Browse.Result
                var usedForYou = false
                // 漫剧 / 真人剧频道失败时不拿榜单顶替（内容对不上），直接报错可重试
                val ch = channel
                try {
                    if (Session.loggedIn()) {
                        fetched = Browse.forYou(ch, offset, firstPage)
                        usedForYou = true
                    } else {
                        fetched = Browse.page(Repo.BOARD_RECOMMEND, filter, offset, sid)
                    }
                } catch (e: Exception) {
                    if (Browse.CH_RECOMMEND != ch) throw e
                    fetched = Browse.page(Repo.BOARD_RECOMMEND, filter, offset, sid)
                }
                val result = fetched
                val fromForYou = usedForYou
                host!!.runOnUiThread {
                    if (token != generation) return@runOnUiThread
                    loading = false
                    cursor = result.next
                    session = result.session
                    hasMore = result.more
                    feedFirstPage = false
                    if (!fromForYou && !hasMore && ++feedsVisited < FEEDS.size) {
                        feedIndex = (feedIndex + 1) % FEEDS.size
                        cursor = 0
                        session = UUID.randomUUID().toString()
                        hasMore = true
                    }
                    val add = ArrayList<Series>()
                    for (s in result.items) if (seen.add(s.seriesId)) add.add(s)
                    emptyPages = if (add.isEmpty()) emptyPages + 1 else 0
                    grid!!.append(add)
                    grid!!.setLeftNavId(navId)
                    if (!billboardFromUser && shownId.isEmpty() && add.isNotEmpty()) showInfo(add[0], rankLine(add[0]))
                    if (autoFocus && add.isNotEmpty()) {
                        autoFocus = false
                        val f = host!!.window.decorView.findFocus()
                        if (host!!.currentTab() == RootActivity.TAB_HOME && !host!!.isOverlayOpen() && f == null) focusFirst()
                    }
                    status!!.text = ""
                    status!!.visibility = View.GONE
                    more!!.text = "加载更多"
                    more!!.visibility = View.GONE
                    more!!.setOnClickListener { loadMore() }
                    scroll!!.post { requestMoreIfNear() }
                }
            } catch (e: Exception) {
                host!!.runOnUiThread {
                    if (token != generation) return@runOnUiThread
                    loading = false
                    grid!!.finishLoading()
                    status!!.visibility = View.VISIBLE
                    status!!.text = "推荐加载失败，请检查网络"
                    more!!.text = "重试"
                    more!!.visibility = View.VISIBLE
                    more!!.isFocusable = true
                }
            }
        }
    }

    /** 从上往下第一个有内容的分区（继续观看 → 收藏 → 热播 → 新剧 → 为你推荐）。 */
    override fun focusFirst() {
        for (r in arrayOf(resumeRow, favShelf, hotShelf, newShelf)) {
            if (r != null && r.size() > 0 && (r.parent as View).visibility == View.VISIBLE) {
                r.focusFirst()
                scroll!!.smoothScrollTo(0, 0)
                return
            }
        }
        if (grid!!.count() > 0) grid!!.focusFirst()
        else if (first != null) first!!.requestFocus()
    }

    override fun bindNav(id: Int) {
        navId = id
        grid!!.setLeftNavId(id)
        if (channelChips.isNotEmpty()) channelChips[0].nextFocusLeftId = id
        for (r in arrayOf(resumeRow, favShelf, hotShelf, newShelf)) {
            if (r != null && r.size() > 0) r.item(0)?.nextFocusLeftId = id
        }
    }

    /** 右上角按钮：常驻实底（压在封面大图上也清楚），聚焦时主题色。 */
    private fun topButton(text: String, icon: Int, click: View.OnClickListener): TextView {
        val c = ctx!!
        val b = Ui.action(c, text, icon, false)
        b.id = View.generateViewId()
        b.background = Ui.pill(c, Ui.SURFACE)
        b.onFocusChangeListener = View.OnFocusChangeListener { _, f ->
            Ui.buttonState(b, f, false)
            if (!f) b.background = Ui.pill(c, Ui.SURFACE)
        }
        b.setOnClickListener(click)
        return b
    }

    /** 从搜索页返回：焦点回到右上角的「搜索」。 */
    fun focusSearchButton() {
        if (searchButton != null) searchButton!!.post { searchButton!!.requestFocus() }
    }
}
