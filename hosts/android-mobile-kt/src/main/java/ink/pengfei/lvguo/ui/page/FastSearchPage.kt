package ink.pengfei.lvguo.ui.page

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.OnlineSearch
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.Page
import ink.pengfei.lvguo.ui.RootActivity
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.widget.CardGrid
import ink.pengfei.lvguo.ui.widget.FocusScrollView
import ink.pengfei.lvguo.ui.widget.LetterKeyboard
import org.json.JSONArray
import kotlin.math.max

/**
 * 快搜键盘搜索页：左侧方向键键盘，右侧结果栏。
 *
 * 与「系统键盘搜索页」完全独立：本页不接系统输入法、不做页内切换，由设置项
 * search_page 决定从首页进哪个页面。这样系统搜索页保持上游原样，本页也可以
 * 从布局开始就按「键盘 + 结果」两栏固定排布（宽度一次算死，不随模式变化）。
 *
 * 数据全部来自 Core：OnlineSearch.suggestRich 会把签名联想接口的缓存、失败
 * 熔断与拼音匹配都处理掉，TV 端只负责渲染；返回空时回到热搜榜，不留空白面板。
 */
open class FastSearchPage : Page() {
    companion object {
        private const val SUGGEST_DELAY_MS = 160
        private const val MAX_QUERY = 32
        private const val GAP_DP = 20
        private const val HISTORY_MAX = 12

        /** 去首尾空白、把「·」还原成空格、合并连续空格、限制长度。 */
        private fun normalize(raw: String?): String {
            if (raw == null) return ""
            val out = StringBuilder(raw.length)
            var space = false
            for (c in raw) {
                val sep = c == ' ' || c == '\t' || c == '\u00b7'
                if (sep) {
                    if (!space && out.isNotEmpty()) out.append(' ')
                    space = true
                } else {
                    out.append(c)
                    space = false
                }
            }
            var q = out.toString().trim()
            if (q.length > MAX_QUERY) q = q.substring(0, MAX_QUERY)
            return q
        }
    }

    private var scroll: FocusScrollView? = null
    private var queryView: TextView? = null
    private var resultsColumn: LinearLayout? = null
    private var historyHead: LinearLayout? = null
    private var historyRow: HorizontalScrollView? = null
    private var keyboardRow: LinearLayout? = null
    private var resultTitle: TextView? = null
    private var hint: TextView? = null
    private var grid: CardGrid? = null
    private var keyboard: LetterKeyboard? = null
    private val hotPicks = ArrayList<Series>()
    private var hotLoaded = false
    private var hotFailed = false
    private var historyPending = false
    private val historyList = ArrayList<String>()
    private var query = ""
    private var gen = 0
    private var busy = false                 // 有一次联想在跑
    private var queued = false               // 跑的同时又输入了，跑完再补一次
    private var suggestTask: Runnable? = null
    private var pendingResults: List<Series>? = null  // 网格还没布局好时先挂起的结果
    private var pendingApply: ViewTreeObserver.OnPreDrawListener? = null
    private var navId = 0

    override fun build(): View {
        val c = ctx!!
        val root = FrameLayout(c)
        val shade = View(c)
        shade.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Ui.alpha(Ui.BG, 0xF4), Ui.alpha(Ui.BG, 0xFA), Ui.BG)
        )
        root.addView(shade, FrameLayout.LayoutParams(-1, -1))

        scroll = FocusScrollView(c)
        scroll!!.isVerticalScrollBarEnabled = false
        scroll!!.setFillViewport(true)
        scroll!!.clipChildren = false

        val col = Ui.column(c)
        col.setPadding(Ui.dp(c, 16f), Ui.dp(c, 28f), Ui.dp(c, 16f), Ui.dp(c, 40f))
        col.clipChildren = false
        col.clipToPadding = false
        scroll!!.addView(col, FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        col.addView(Ui.text(c, "搜索", 26f, Ui.TEXT, true), Ui.lp(-1, -2))

        // ---- 只读的查询显示（本页不接系统输入法）
        val box = Ui.row(c)
        box.gravity = Gravity.CENTER_VERTICAL
        box.background = Ui.roundStroke(c, Ui.SURFACE, 14f, Ui.SEPARATOR, 1f)
        // 内边距与系统搜索页保持一致；右侧用同尺寸的隐形占位块顶出同样高度，
        // 让两个页面的搜索框形状、按钮位置完全对齐（快搜页不需要「搜索」按钮）
        box.setPadding(Ui.dp(c, 20f), Ui.dp(c, 9f), Ui.dp(c, 10f), Ui.dp(c, 9f))
        val mag = IconView(c, IconView.SEARCH, 20)
        mag.setColor(Ui.TEXT_3)
        box.addView(mag)
        queryView = Ui.text(c, "", 17f, Ui.TEXT_4, false)
        queryView!!.isSingleLine = true
        val queryLp = Ui.lp(0, -2, 1f)
        queryLp.leftMargin = Ui.dp(c, 14f)
        box.addView(queryView, queryLp)
        val boxFiller = Ui.text(c, "搜索", 15f, Ui.TEXT, false)
        boxFiller.setPadding(Ui.dp(c, 20f), Ui.dp(c, 8f), Ui.dp(c, 20f), Ui.dp(c, 8f))
        boxFiller.visibility = View.INVISIBLE
        box.addView(boxFiller)

        val searchRow = Ui.row(c)
        searchRow.gravity = Gravity.CENTER_VERTICAL
        searchRow.addView(box, Ui.lp(0, -2, 1f))
        val sysKb = Ui.action(c, "系统键盘", IconView.KEYBOARD, false)
        sysKb.setOnClickListener { switchToSystemKeyboard() }
        val sysLp = Ui.lp(-2, Ui.dp(c, 50f))
        sysLp.leftMargin = Ui.dp(c, 14f)
        searchRow.addView(sysKb, sysLp)
        val searchRowLp = Ui.lp(-1, -2)
        searchRowLp.topMargin = Ui.dp(c, 18f)
        col.addView(searchRow, searchRowLp)

        // ---- 键盘 + 右侧结果栏（同一行；结果栏宽度在布局后一次性算死）
        keyboardRow = Ui.row(c)
        keyboardRow!!.gravity = Gravity.TOP
        keyboardRow!!.clipChildren = false
        keyboard = LetterKeyboard(c)
        keyboardRow!!.addView(
            keyboard,
            Ui.lp(Ui.dp(c, LetterKeyboard.WIDTH_DP.toFloat()), Ui.dp(c, LetterKeyboard.HEIGHT_DP.toFloat()))
        )

        resultsColumn = Ui.column(c)
        resultsColumn!!.clipChildren = false
        val resultsLp = Ui.lp(0, -2)
        resultsLp.leftMargin = Ui.dp(c, GAP_DP.toFloat())
        keyboardRow!!.addView(resultsColumn, resultsLp)

        // 搜索历史放在右栏顶部：它的显隐只会让右栏内容下移，键盘位置始终不变
        historyHead = Ui.row(c)
        historyHead!!.gravity = Gravity.CENTER_VERTICAL
        historyHead!!.addView(Ui.text(c, "搜索历史", 16f, Ui.TEXT, true), Ui.lp(-2, -2))
        historyHead!!.addView(View(c), Ui.lp(0, 1, 1f))
        val clearHistory = Ui.action(c, "清除", IconView.TRASH, false)
        clearHistory.setOnClickListener {
            App.prefs().edit().remove("fast_search_history").apply()
            reloadHistory()
            renderHistory()
        }
        historyHead!!.addView(clearHistory, Ui.lp(-2, Ui.dp(c, 36f)))
        resultsColumn!!.addView(historyHead, Ui.lp(-1, -2))

        historyRow = HorizontalScrollView(c)
        historyRow!!.isHorizontalScrollBarEnabled = false
        historyRow!!.clipChildren = false
        historyRow!!.clipToPadding = false
        val historyRowLp = Ui.lp(-1, -2)
        historyRowLp.topMargin = Ui.dp(c, 10f)
        historyRowLp.bottomMargin = Ui.dp(c, 20f)
        resultsColumn!!.addView(historyRow, historyRowLp)

        resultTitle = Ui.text(c, "热搜榜", 16f, Ui.TEXT, true)
        resultsColumn!!.addView(resultTitle, Ui.lp(-1, -2))

        hint = Ui.text(c, "", 13f, Ui.TEXT_3, false)
        val hintLp = Ui.lp(-1, -2)
        hintLp.topMargin = Ui.dp(c, 4f)
        hintLp.bottomMargin = Ui.dp(c, 8f)
        resultsColumn!!.addView(hint, hintLp)

        grid = CardGrid(c, Ui.GRID_CARD_W, Ui.GRID_CARD_H, 12)
        grid!!.setLeftAligned(true)
        grid!!.setOnPick { s ->
            val q = normalize(query)
            if (q.isNotEmpty()) remember(q)   // 只在点开结果时记历史
            host!!.openDetail(s)
        }
        resultsColumn!!.addView(grid, Ui.lp(-1, -2))

        val rowLp = Ui.lp(-1, -2)
        rowLp.topMargin = Ui.dp(c, 22f)
        col.addView(keyboardRow, rowLp)
        keyboardRow!!.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol) applyResultsWidth()
        }

        keyboard!!.setListener(object : LetterKeyboard.Listener {
            override fun onChar(char: Char) {
                append(char)
            }

            override fun onBackspace() {
                delete()
            }

            override fun onClear() {
                query = ""
                syncQueryView()
                schedule(0)
                keyboard!!.focusLetterM()
            }
        })

        reloadHistory()
        syncQueryView()
        applyResultsWidth()
        renderHot(null)
        return root
    }

    // ------------------------------------------------------------ 输入

    private fun append(ch: Char) {
        if (query.length >= MAX_QUERY) return
        query += ch.toString()
        syncQueryView()
        schedule(SUGGEST_DELAY_MS)
    }

    private fun delete() {
        if (query.isEmpty()) return
        query = query.substring(0, query.length - 1)
        syncQueryView()
        schedule(SUGGEST_DELAY_MS)
        if (normalize(query).isEmpty()) keyboard!!.focusLetterM()
    }

    private fun syncQueryView() {
        val isEmpty = normalize(query).isEmpty()
        queryView!!.text = if (isEmpty) "输入剧名首字母或拼音，如csba" else query
        queryView!!.setTextColor(if (isEmpty) Ui.TEXT_4 else Ui.TEXT)
        if (!isEmpty) {
            resultTitle!!.text = "搜索结果"
            hint!!.text = ""
        }
        val showHistory = isEmpty && historyList.isNotEmpty()
        historyHead!!.visibility = if (showHistory) View.VISIBLE else View.GONE
        historyRow!!.visibility = if (showHistory) View.VISIBLE else View.GONE
    }

    private fun schedule(delayMs: Int) {
        if (suggestTask != null) scroll!!.removeCallbacks(suggestTask)
        val q = normalize(query)
        if (q.isEmpty()) {
            gen++
            queued = false
            renderHot(null)
            return
        }
        val g = ++gen
        suggestTask = Runnable { run(g, q) }
        scroll!!.postDelayed(suggestTask, delayMs.toLong())
    }

    private fun run(gen: Int, q: String) {
        if (busy) {
            queued = true
            return
        }
        busy = true
        App.io().execute {
            // Core 的 suggest：签名联想 + 120s 缓存 + 失败熔断，直接返回可播放剧集
            var hit: OnlineSearch.SuggestResult? = null
            try {
                hit = OnlineSearch.suggestRich(q)
            } catch (ignored: Exception) {
            }
            val found = hit?.series ?: ArrayList()
            host!!.runOnUiThread {
                busy = false
                if (gen == this@FastSearchPage.gen) {
                    if (found.isEmpty()) {
                        // 没命中：回到热搜，同时说明一句，避免用户以为输入没生效
                        renderHot("没有找到相关短剧，已显示热搜")
                    } else {
                        resultTitle!!.text = "搜索结果"
                        hint!!.text = "共 ${found.size} 部"
                        applyResults(found)
                    }
                }
                if (queued) {
                    queued = false
                    schedule(SUGGEST_DELAY_MS)
                }
            }
        }
    }

    // ------------------------------------------------------------ 搜索结果

    /** 结果栏宽度 = 行宽 − 键盘宽 − 间距，只在行宽变化时算一次。 */
    private fun applyResultsWidth() {
        if (keyboardRow == null || keyboardRow!!.childCount < 2) return
        keyboardRow!!.post {
            val rowWidth = keyboardRow!!.width
            if (rowWidth <= 0) return@post
            val results = keyboardRow!!.getChildAt(1)
            val width = max(0, rowWidth - Ui.dp(ctx!!, LetterKeyboard.WIDTH_DP.toFloat()) - Ui.dp(ctx!!, GAP_DP.toFloat()))
            val lp = results.layoutParams as LinearLayout.LayoutParams
            if (lp.width != width) {
                lp.width = width
                results.layoutParams = lp
            }
        }
    }

    /**
     * 把结果交给网格。网格还没完成布局时先挂起：否则 CardGrid 的可见性刷新会跑在行测量
     * 之前，把卡片全判成不可见（封面不加载，且之后没有事件再触发）。
     */
    private fun applyResults(list: List<Series>) {
        pendingResults = list
        if (grid!!.width <= 0) {
            if (pendingApply != null) {
                val observer = grid!!.viewTreeObserver
                if (observer.isAlive()) observer.removeOnPreDrawListener(pendingApply)
            }
            pendingApply = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    val observer = grid!!.viewTreeObserver
                    if (observer.isAlive()) observer.removeOnPreDrawListener(this)
                    pendingApply = null
                    flushResults()
                    return true
                }
            }
            grid!!.viewTreeObserver.addOnPreDrawListener(pendingApply)
            return
        }
        flushResults()
    }

    private fun flushResults() {
        val data = pendingResults
        pendingResults = null
        if (data != null) grid!!.setData(data)
    }

    // ------------------------------------------------------------ 热搜

    /** 空输入时的默认内容；hint 非空时用来解释「为什么没有搜索结果」。 */
    private fun renderHot(hintText: String?) {
        if (resultTitle == null) return
        if (normalize(query).isNotEmpty()) return   // 有输入时交给联想
        renderHistory()
        resultTitle!!.text = "热搜榜"
        if (hotPicks.isEmpty()) {
            hint!!.text = hintText ?: if (hotFailed) "热搜暂不可用" else "热搜加载中…"
            applyResults(ArrayList())        // 清掉旧结果，避免标题与内容不一致
        } else {
            hint!!.text = hintText ?: ""
            applyResults(hotPicks)
        }
    }

    private fun loadHot() {
        if (hotLoaded) return
        hotLoaded = true
        App.io().execute {
            var picks: MutableList<Series> = ArrayList()
            try {
                picks = Repo.rank("ranklist_hot_search_sc", null, 12)
            } catch (ignored: Exception) {
            }
            val got = picks
            host!!.runOnUiThread {
                hotPicks.clear()
                hotPicks.addAll(got)
                hotFailed = got.isEmpty()
                if (hotFailed) hotLoaded = false   // 失败的话下次进页面再试
                if (normalize(query).isEmpty()) renderHot(null)
            }
        }
    }

    // ------------------------------------------------------------ 搜索历史

    private fun reloadHistory() {
        historyList.clear()
        try {
            val a = JSONArray(App.prefs().getString("fast_search_history", "[]"))
            for (i in 0 until a.length()) historyList.add(a.getString(i))
        } catch (ignored: Exception) {
        }
    }

    private fun remember(q: String) {
        historyList.remove(q)
        historyList.add(0, q)
        while (historyList.size > HISTORY_MAX) historyList.removeAt(historyList.size - 1)
        App.prefs().edit().putString("fast_search_history", JSONArray(historyList).toString()).apply()
    }

    /** 渲染搜索历史 chips；点一条把字母填回输入框并重新出结果。 */
    private fun renderHistory() {
        if (historyRow == null) return
        val c = ctx!!
        historyRow!!.removeAllViews()
        val isEmpty = normalize(query).isEmpty()
        val available = if (resultsColumn == null) 0 else resultsColumn!!.width
        if (!isEmpty || historyList.isEmpty() || available <= 0) {
            if (isEmpty && historyList.isNotEmpty() && available <= 0 && !historyPending) {
                // 还没完成布局：稍后再算一次，保证按真实宽度裁剪
                historyPending = true
                scroll!!.post { historyPending = false; renderHistory() }
            }
            historyHead!!.visibility = View.GONE
            historyRow!!.visibility = View.GONE
            return
        }
        val row = Ui.row(c)
        row.clipChildren = false
        row.clipToPadding = false
        var used = 0
        for (text in historyList) {
            val chip = Ui.text(c, text, 15f, Ui.TEXT, false)
            chip.gravity = Gravity.CENTER
            chip.isSingleLine = true
            chip.setPadding(Ui.dp(c, 16f), 0, Ui.dp(c, 16f), 0)
            chip.isFocusable = true
            Ui.tile(chip, false, false, 100f)
            chip.onFocusChangeListener = View.OnFocusChangeListener { _, f -> Ui.tile(chip, f, false, 100f) }
            chip.setOnClickListener {
                query = text
                syncQueryView()
                schedule(0)
            }
            val mKey = if (keyboard == null) null else keyboard!!.letterM()
            if (mKey != null) chip.nextFocusLeftId = mKey.id   // 历史 chip 按左回键盘 M
            val lp = Ui.lp(-2, Ui.dp(c, 38f))
            lp.rightMargin = Ui.dp(c, 10f)
            // 只显示能放进右栏宽度的条数：超出的不显示，避免横向滚动把候选挤到键盘上
            val maxChip = max(Ui.dp(c, 120f), available / 2)
            chip.maxWidth = maxChip
            chip.ellipsize = android.text.TextUtils.TruncateAt.END
            chip.measure(
                View.MeasureSpec.makeMeasureSpec(maxChip, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(Ui.dp(c, 38f), View.MeasureSpec.EXACTLY)
            )
            val chipWidth = chip.measuredWidth + Ui.dp(c, 10f)
            if (used + chipWidth > available && used > 0) break
            used += chipWidth
            row.addView(chip, lp)
        }
        if (row.childCount == 0) {
            historyHead!!.visibility = View.GONE
            historyRow!!.visibility = View.GONE
            return
        }
        historyRow!!.addView(row)
        historyHead!!.visibility = View.VISIBLE
        historyRow!!.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------ 焦点与生命周期

    private fun syncLeftExit() {
        val left = if (keyboard!!.letterM() == null) navId else keyboard!!.letterM()!!.id
        if (grid != null) grid!!.setLeftNavId(left)
    }

    /** 页内切回系统键盘：写偏好 → 标记搜索页待重建 → 强制重进搜索 tab（复用现有 API）。 */
    private fun switchToSystemKeyboard() {
        App.prefs().edit().putInt("search_page", 0).apply()
        host!!.invalidateSearchPage()
        host!!.switchTab(RootActivity.TAB_SEARCH, true)
    }

    override fun onShow() {
        loadHot()
        renderHistory()
        syncLeftExit()
        if (normalize(query).isEmpty()) renderHot(null)
    }

    override fun onBack(): Boolean {
        if (insideResults(host!!.currentFocus)) {
            keyboard!!.focusDelete()
            return true
        }
        if (query.isNotEmpty()) {
            query = ""
            syncQueryView()
            schedule(0)
            keyboard!!.focusLetterM()
            return true
        }
        return false
    }

    private fun insideResults(view: View?): Boolean {
        var current = view
        while (current != null) {
            if (current === grid) return true
            if (current.parent !is View) return false
            current = current.parent as View
        }
        return false
    }

    override fun focusFirst() {
        if (keyboard != null) keyboard!!.focusLetterM()
    }

    override fun bindNav(navViewId: Int) {
        navId = navViewId
        if (keyboard != null) keyboard!!.bindExits(0, navViewId)
        syncLeftExit()
    }
}
