package ink.pengfei.lvguo.ui.page

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.OnlineSearch
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.Page
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.widget.CardGrid
import ink.pengfei.lvguo.ui.widget.FocusScrollView
import org.json.JSONArray
import java.util.LinkedHashSet
import kotlin.math.max
import kotlin.math.min

/** Native TV search with server pagination and preserved results while returning from details. */
class SearchPage : Page() {

    companion object {
        private val FALLBACK_HOT = arrayOf(
            "总裁", "都市", "甜宠", "逆袭", "战神", "古装", "悬疑", "重生",
            "穿越", "闪婚", "萌宝", "大女主", "职场", "家庭", "喜剧", "年代", "马甲", "神医", "亲情", "青梅竹马", "赘婿", "仙侠", "破镜重圆", "打脸虐渣"
        )
    }

    private var mScroll: ScrollView? = null
    private var mInput: EditText? = null
    private var mHotRotate: TextView? = null
    private var mGrid: CardGrid? = null
    private var mResultTitle: TextView? = null
    private var mHint: TextView? = null
    private var searchMore: TextView? = null
    private var searchPage = 1
    private var searchTotal = 0
    private var searchBusy = false
    private var searchHasMore = false
    private var searchFailed = false
    private val searchItems = ArrayList<Series>()
    private val searchIds = HashSet<String?>()
    private var mHotHost: LinearLayout? = null
    private var mHotHead: LinearLayout? = null
    private var mHotGrid: CardGrid? = null
    private var mResultBox: LinearLayout? = null

    private var mQuery = ""
    private var searchGeneration = 0
    private var mNavId = 0
    private var mAll: List<Series>? = null
    private var mHotLoaded = false
    private var mSuggest: LinearLayout? = null
    private var mHistoryHead: LinearLayout? = null
    private var mHistoryRow: HorizontalScrollView? = null
    private var suggestSeq = 0
    private var imeRequest = 0
    private val suggestTask = Runnable { runSuggest() }
    private var pendingSuggest = ""
    private var hotOffset = 0
    private var hotWords: MutableList<String> = ArrayList()
    private val hotSeries = LinkedHashMap<String, Series>()

    override fun build(): View {
        val c = ctx!!
        val root = FrameLayout(c)
        val pageShade = View(c)
        pageShade.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Ui.alpha(Ui.BG, 0xF4), Ui.alpha(Ui.BG, 0xFA), Ui.BG)
        )   // 搜索页用干净纯色底，不透出背后的模糊剧照
        root.addView(pageShade, FrameLayout.LayoutParams(-1, -1))

        mScroll = FocusScrollView(c)
        mScroll!!.isVerticalScrollBarEnabled = false
        mScroll!!.setFillViewport(true)
        mScroll!!.clipChildren = false

        val col = Ui.column(c)
        // 右侧留给手机扫码卡片
        col.setPadding(Ui.dp(c, 16f), Ui.dp(c, 28f), Ui.dp(c, 16f), Ui.dp(c, 40f))
        col.clipChildren = false
        col.clipToPadding = false
        mScroll!!.addView(col, FrameLayout.LayoutParams(-1, -2))
        root.addView(mScroll, FrameLayout.LayoutParams(-1, -1))

        val header = Ui.row(c)
        val titles = Ui.column(c)
        titles.addView(Ui.text(c, "搜索", 26f, Ui.TEXT, true), Ui.lp(-1, -2))
        val sub = Ui.text(c, "", 13f, Ui.TEXT_4, false)
        val subLp = Ui.lp(-1, -2)
        subLp.topMargin = Ui.dp(c, 8f)
        sub.visibility = View.GONE
        titles.addView(sub, subLp)
        header.addView(titles, Ui.lp(0, -2, 1f))
        header.gravity = Gravity.CENTER_VERTICAL
        col.addView(header, Ui.lp(-1, -2))

        // ---- 搜索框
        val box = Ui.row(c)
        box.gravity = Gravity.CENTER_VERTICAL
        box.background = Ui.roundStroke(c, Ui.SURFACE, 14f, Ui.SEPARATOR, 1f)
        box.setPadding(Ui.dp(c, 20f), Ui.dp(c, 9f), Ui.dp(c, 10f), Ui.dp(c, 9f))
        val mag = IconView(c, IconView.SEARCH, 20)
        mag.setColor(Ui.TEXT_3)
        box.addView(mag)
        mInput = EditText(c)
        mInput!!.id = View.generateViewId()
        mInput!!.isFocusable = true
        mInput!!.isFocusableInTouchMode = true
        // 手机版：聚焦输入框直接弹出手机自带输入法，不再像 TV 那样锁住软键盘
        mInput!!.isSingleLine = true
        mInput!!.setTextSize(17f)
        mInput!!.setTextColor(Ui.TEXT)
        mInput!!.setHintTextColor(Ui.TEXT_4)
        mInput!!.hint = "输入剧名…"
        // 普通文本输入，并提示输入法优先用简体中文（拼音）键盘；不能强制，但主流电视输入法都会遵循
        mInput!!.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL
        if (Build.VERSION.SDK_INT >= 24) {
            mInput!!.imeHintLocales = android.os.LocaleList(java.util.Locale.SIMPLIFIED_CHINESE)
        }
        mInput!!.imeOptions = EditorInfo.IME_ACTION_SEARCH
        mInput!!.setBackgroundColor(Color.TRANSPARENT)
        mInput!!.setPadding(0, 0, 0, 0)
        mInput!!.setText(mQuery)
        mInput!!.setSelectAllOnFocus(false)
        val inLp = Ui.lp(0, -2, 1f)
        inLp.leftMargin = Ui.dp(c, 14f)
        box.addView(mInput, inLp)
        // 搜索键与输入框融为一体：静止是淡色胶囊，聚焦才实心高亮（不再用整块亮绿）
        val go = Ui.text(c, "搜索", 15f, Ui.TEXT, false)
        go.id = View.generateViewId()
        go.gravity = Gravity.CENTER
        go.setPadding(Ui.dp(c, 20f), Ui.dp(c, 8f), Ui.dp(c, 20f), Ui.dp(c, 8f))
        go.isFocusable = true
        Ui.tile(go, false, false, 100f)
        go.setOnFocusChangeListener { _, focused -> Ui.tile(go, focused, false, 100f) }
        go.setOnClickListener { doSearch(mInput!!.text.toString()) }
        box.addView(go)
        // 手机版：搜索框独占一行，不再有「快搜键盘」「用手机输入」TV 遥控入口
        val searchRow = Ui.row(c)
        searchRow.gravity = Gravity.CENTER_VERTICAL
        searchRow.addView(box, Ui.lp(0, -2, 1f))
        val boxLp = Ui.lp(-1, -2)
        boxLp.topMargin = Ui.dp(c, 18f)
        col.addView(searchRow, boxLp)

        // 输入框与搜索键互相连焦点
        mInput!!.nextFocusRightId = go.id
        go.nextFocusLeftId = mInput!!.id

        mInput!!.setOnFocusChangeListener { v, has ->
            Ui.focus(v)
            box.background = Ui.roundStroke(
                c,
                if (has) Ui.SURFACE_2 else Ui.SURFACE,
                14f,
                if (has) Ui.FOCUS_RING else Ui.SEPARATOR,
                if (has) 2.5f else 1f
            )
            if (!has) {
                imeRequest++
                hideIme()
            }
        }
        // 手机版：不再拦截方向键，输入法由系统接管，光标移动/选字完全交给手机输入法
        box.setOnClickListener { focusSearchInput() }
        mInput!!.setOnClickListener { focusSearchInput() }
        mInput!!.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_SEARCH || event != null && event.keyCode == KeyEvent.KEYCODE_ENTER) {
                doSearch(mInput!!.text.toString())
                true
            } else false
        }

        // ---- 输入联想（输入时出现在搜索框下方，盖住历史与热搜）
        mSuggest = Ui.column(c)
        mSuggest!!.visibility = View.GONE
        val sgLp = Ui.lp(-1, -2)
        sgLp.topMargin = Ui.dp(c, 14f)
        col.addView(mSuggest, sgLp)
        mInput!!.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(e: Editable?) {
                val text = e ?: return
                // 拼音还在组字（没上屏）时不去联想，等选完汉字再查
                if (BaseInputConnection.getComposingSpanStart(text) >= 0) return
                scheduleSuggest(text.toString().trim())
            }
        })

        // ---- 搜索历史
        mHistoryHead = Ui.row(c)
        mHistoryHead!!.gravity = Gravity.CENTER_VERTICAL
        val hh = Ui.text(c, "搜索历史", 18f, Ui.TEXT, true)
        val hhl = Ui.lp(-2, -2)
        mHistoryHead!!.addView(hh, hhl)
        mHistoryHead!!.addView(View(c), Ui.lp(0, 1, 1f))
        val clearHist = Ui.action(c, "清除", IconView.TRASH, false)
        clearHist.setOnClickListener {
            App.prefs().edit().remove("search_history").apply()
            renderHistory()
            focusSearchInput()
        }
        mHistoryHead!!.addView(clearHist, Ui.lp(-2, Ui.dp(c, 40f)))
        val hisLp = Ui.lp(-1, -2)
        hisLp.topMargin = Ui.dp(c, 30f)
        col.addView(mHistoryHead, hisLp)
        mHistoryRow = HorizontalScrollView(c)
        mHistoryRow!!.isHorizontalScrollBarEnabled = false
        mHistoryRow!!.clipChildren = false
        mHistoryRow!!.clipToPadding = false
        val hrLp = Ui.lp(-1, -2)
        hrLp.topMargin = Ui.dp(c, 12f)
        col.addView(mHistoryRow, hrLp)
        renderHistory()

        // ---- 热搜
        val hotHead = Ui.row(c)
        hotHead.gravity = Gravity.CENTER_VERTICAL
        mHotHead = hotHead
        val hhLp = Ui.lp(-1, -2)
        hhLp.topMargin = Ui.dp(c, 34f)
        val ac = View(c)
        ac.visibility = View.GONE  // 分区标题统一不加色条
        hotHead.addView(ac, Ui.lp(0, 0))
        val ht = Ui.text(c, "热搜榜", 18f, Ui.TEXT, true)
        val htLp = Ui.lp(-2, -2)   // 与下方词条左边对齐
        hotHead.addView(ht, htLp)
        hotHead.addView(View(c), Ui.lp(0, 1, 1f))
        val rotate = Ui.action(c, "换一批", IconView.REFRESH, false)
        mHotRotate = rotate
        rotate.isEnabled = false
        rotate.setOnClickListener {
            hotOffset = if (hotWords.isEmpty()) 0 else (hotOffset + 12) % hotWords.size
            renderHot()
        }
        rotate.visibility = View.GONE   // 改成排名海报后不再需要「换一批」
        hotHead.addView(rotate, Ui.lp(-2, Ui.dp(c, 40f)))
        col.addView(hotHead, hhLp)

        mHotHost = Ui.column(c)
        mHotHost!!.setBackgroundColor(Color.TRANSPARENT)
        Ui.padding(mHotHost!!, 0f, 0f, 0f, 0f)
        val hotLp = Ui.lp(-1, -2)
        hotLp.topMargin = Ui.dp(c, 14f)
        col.addView(mHotHost, hotLp)
        // 热搜榜：排名海报（TOP1-3 金色角标），点卡直接进详情；接口失败时才回退到文字热词
        mHotGrid = CardGrid(c, Ui.GRID_CARD_W, Ui.GRID_CARD_H, 12)
        mHotGrid!!.setLeftAligned(true)
        mHotGrid!!.setOnPick { s -> host!!.openDetail(s) }
        val hgLp = Ui.lp(-1, -2)
        hgLp.topMargin = Ui.dp(c, 14f)
        col.addView(mHotGrid, hgLp)
        mHotGrid!!.visibility = View.GONE
        showHotLoading()

        // ---- 结果
        mResultBox = Ui.column(c)
        val rbLp = Ui.lp(-1, -2)
        rbLp.topMargin = Ui.dp(c, 34f)
        col.addView(mResultBox, rbLp)
        mResultBox!!.visibility = View.GONE

        mResultTitle = Ui.text(c, "热门短剧", 18f, Ui.TEXT, true)
        mResultBox!!.addView(mResultTitle, Ui.lp(-1, -2))

        mHint = Ui.text(c, "", 13f, Ui.TEXT_4, false)
        val hintLp = Ui.lp(-1, -2)
        hintLp.topMargin = Ui.dp(c, 8f)
        hintLp.bottomMargin = Ui.dp(c, 16f)
        mResultBox!!.addView(mHint, hintLp)

        mGrid = CardGrid(c, Ui.GRID_CARD_W, Ui.GRID_CARD_H, 12)
        mGrid!!.setLeftAligned(true)
        mGrid!!.setOnPick { s -> host!!.openDetail(s) }
        mResultBox!!.addView(mGrid, Ui.lp(-1, -2))
        searchMore = Ui.action(c, "加载更多搜索结果", -1, false)
        searchMore!!.isFocusable = false
        mGrid!!.setOnNearEnd { loadSearchPage() }
        searchMore!!.setOnClickListener { loadSearchPage() }
        val moreLp = Ui.lp(-1, Ui.dp(c, 46f))
        moreLp.topMargin = Ui.dp(c, 18f)
        mResultBox!!.addView(searchMore, moreLp)
        mScroll!!.viewTreeObserver.addOnScrollChangedListener {
            val scroll = mScroll ?: return@addOnScrollChangedListener
            val child = scroll.getChildAt(0) as? View ?: return@addOnScrollChangedListener
            if (scroll.isShown && searchHasMore && !searchBusy && !searchFailed &&
                child.height - scroll.scrollY - scroll.height < Ui.dp(c, 400f)
            ) loadSearchPage()
        }

        return root
    }

    // ------------------------------------------------------------ 输入

    private fun focusSearchInput() {
        val input = mInput ?: return
        val request = ++imeRequest
        input.requestFocus()
        input.post { showSearchImeWhenReady(request, 0) }
    }

    /** Wait for the cached tab/window to become the active IME target before asking for the keyboard. */
    private fun hideIme() {
        val input = mInput ?: return
        val im = ctx!!.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        im?.hideSoftInputFromWindow(input.windowToken, 0)
    }

    /** 按下方向键离开输入框时，按当前可见区域优先将焦点移到联想列表 / 搜索历史 / 热搜 / 搜索结果。 */
    private fun moveFocusBelowInput(): Boolean {
        val suggest = mSuggest
        if (suggest != null && suggest.visibility == View.VISIBLE && suggest.childCount > 0) {
            return suggest.getChildAt(0).requestFocus()
        }
        val historyRow = mHistoryRow
        if (historyRow != null && historyRow.visibility == View.VISIBLE && historyRow.childCount > 0) {
            val row = historyRow.getChildAt(0)
            if (row is ViewGroup && row.childCount > 0) return row.getChildAt(0).requestFocus()
        }
        val resultBox = mResultBox
        if (resultBox != null && resultBox.visibility == View.VISIBLE && mGrid != null) {
            if (mGrid!!.requestFocus()) return true
        }
        val hotGrid = mHotGrid
        if (hotGrid != null && hotGrid.visibility == View.VISIBLE) {
            if (hotGrid.requestFocus()) return true
        }
        val hotHost = mHotHost
        if (hotHost != null && hotHost.visibility == View.VISIBLE) {
            if (hotHost.requestFocus()) return true
        }
        val down = mInput?.focusSearch(View.FOCUS_DOWN)
        return down != null && down !== mInput && down.requestFocus()
    }

    private fun showSearchImeWhenReady(request: Int, attempt: Int) {
        val input = mInput ?: return
        if (request != imeRequest || !input.isShown || !input.hasFocus()) return
        if (!input.isAttachedToWindow || !input.hasWindowFocus()) {
            if (attempt < 12) input.postDelayed({ showSearchImeWhenReady(request, attempt + 1) }, 50L)
            return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = input.windowInsetsController
            if (controller != null) {
                controller.show(WindowInsets.Type.ime())
                return
            }
        }
        val im = ctx!!.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        im?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }

    // ------------------------------------------------------------ 搜索

    // ------------------------------------------------------------ 搜索历史 / 联想

    private fun history(): MutableList<String> {
        val out = ArrayList<String>()
        try {
            val a = JSONArray(App.prefs().getString("search_history", "[]"))
            for (i in 0 until a.length()) out.add(a.getString(i))
        } catch (ignored: Exception) {
        }
        return out
    }

    private fun remember(q: String) {
        val h = history()
        h.remove(q)
        h.add(0, q)
        while (h.size > 12) h.removeAt(h.size - 1)
        App.prefs().edit().putString("search_history", JSONArray(h).toString()).apply()
    }

    private fun chip(text: String, click: View.OnClickListener): TextView {
        val c = ctx!!
        val v = Ui.text(c, text, 15f, Ui.TEXT, false)
        v.gravity = Gravity.CENTER
        v.isSingleLine = true
        v.setPadding(Ui.dp(c, 16f), 0, Ui.dp(c, 16f), 0)
        v.isFocusable = true
        Ui.tile(v, false, false, 100f)
        v.setOnFocusChangeListener { _, f -> Ui.tile(v, f, false, 100f) }
        v.setOnClickListener(click)
        return v
    }

    private fun renderHistory() {
        val rowHost = mHistoryRow ?: return
        val c = ctx!!
        val h = history()
        val row = Ui.row(c)
        row.clipChildren = false
        row.clipToPadding = false
        for (w in h) {
            val v = chip(w, View.OnClickListener {
                mInput!!.setText(w)
                doSearch(w)
            })
            v.id = View.generateViewId()
            if (w == h[h.size - 1]) v.nextFocusRightId = v.id   // 最后一个历史词右键停住
            val lp = Ui.lp(-2, Ui.dp(c, 38f))
            lp.rightMargin = Ui.dp(c, 10f)
            row.addView(v, lp)
        }
        rowHost.removeAllViews()
        rowHost.addView(row)
        val show = h.isNotEmpty() && mSuggest!!.visibility != View.VISIBLE &&
                (mResultBox == null || mResultBox!!.visibility != View.VISIBLE)
        mHistoryHead!!.visibility = if (show) View.VISIBLE else View.GONE
        rowHost.visibility = if (show) View.VISIBLE else View.GONE
    }

    /** 输入停顿 160ms 后取联想：支持中文与首字母/拼音，优先展示直达剧集，再列匹配历史与官方联想词。 */
    private fun scheduleSuggest(q: String) {
        pendingSuggest = q
        mSuggest!!.removeCallbacks(suggestTask)
        if (q.isEmpty() || q == mQuery) {
            showSuggest(null, q)
            return
        }
        mSuggest!!.postDelayed(suggestTask, 160L)
    }

    private fun runSuggest() {
        val q = pendingSuggest
        val seq = ++suggestSeq
        App.io().execute {
            var res = OnlineSearch.SuggestResult()
            try {
                res = OnlineSearch.suggestRich(q)
            } catch (ignored: Exception) {
            }
            val got = res
            host!!.runOnUiThread {
                if (seq == suggestSeq && q == pendingSuggest) showSuggest(got, q)
            }
        }
    }

    private fun showSuggest(res: OnlineSearch.SuggestResult?, q: String) {
        val suggest = mSuggest ?: return
        val c = ctx!!
        suggest.removeAllViews()
        if (res == null || q.isEmpty()) {
            if (mInput != null) mInput!!.nextFocusDownId = View.NO_ID
            suggest.visibility = View.GONE
            if (mResultBox!!.visibility != View.VISIBLE) setHotVisible(true)
            renderHistory()
            return
        }
        val directSeries = ArrayList<Series>()
        for (s in res.series) {
            if (s.seriesId != null && s.seriesId!!.isNotEmpty() && directSeries.size < 4) directSeries.add(s)
        }
        val rows = ArrayList<Array<String>>()
        for (h in history()) if (h.contains(q) && h != q && rows.size < 2) rows.add(arrayOf(h, "1"))
        for (w in res.words) {
            var dup = false
            for (r in rows) if (r[0] == w) dup = true
            if (!dup && rows.size < 6) rows.add(arrayOf(w, "0"))
        }
        if (directSeries.isEmpty() && rows.isEmpty()) {
            showSuggest(null, "")
            return
        }
        // 1. 直达剧集行（点按直接进入详情页，支持首字母/拼音联想直达）
        for (s in directSeries) {
            val line = Ui.row(c)
            line.gravity = Gravity.CENTER_VERTICAL
            line.isFocusable = true
            Ui.padding(line, 16f, 0f, 16f, 0f)
            val ic = IconView(c, IconView.PLAY, 18)
            line.addView(ic, Ui.lp(Ui.dp(c, 18f), Ui.dp(c, 18f)))
            val title = s.title ?: ""
            val sp = SpannableString(title)
            val at = title.lowercase().indexOf(q.lowercase())
            if (at >= 0) sp.setSpan(ForegroundColorSpan(Ui.ACCENT_TEXT), at, at + q.length, 0)
            val t = Ui.text(c, "", 16f, Ui.TEXT, true)
            t.setText(sp)
            t.isSingleLine = true
            t.ellipsize = TextUtils.TruncateAt.END
            val tl = Ui.lp(0, -2, 1f)
            tl.leftMargin = Ui.dp(c, 14f)
            line.addView(t, tl)
            val badgeTxt = if (s.episodeCount > 0) "全${s.episodeCount}集 · 直达" else "待上线 · 直达"
            val badge = Ui.text(c, badgeTxt, 13f, Ui.ACCENT_TEXT, false)
            val bl = Ui.lp(-2, -2)
            bl.leftMargin = Ui.dp(c, 12f)
            line.addView(badge, bl)
            line.setOnFocusChangeListener { _, f ->
                line.background = if (f) Ui.round(c, Ui.FOCUS_FILL, 12f) else null
                t.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT)
                ic.setColor(if (f) Ui.ON_FOCUS else Ui.ACCENT_TEXT)
                badge.setTextColor(if (f) Ui.ON_FOCUS else Ui.ACCENT_TEXT)
                if (f && at >= 0) t.setText(title) else if (!f) t.setText(sp)
            }
            ic.setColor(Ui.ACCENT_TEXT)
            line.setOnClickListener {
                remember(title)
                host!!.openDetail(s)
            }
            val ll = Ui.lp(-1, Ui.dp(c, 50f))
            ll.bottomMargin = Ui.dp(c, 2f)
            suggest.addView(line, ll)
        }
        // 2. 关键词联想行
        for (r in rows) {
            val line = Ui.row(c)
            line.gravity = Gravity.CENTER_VERTICAL
            line.isFocusable = true
            Ui.padding(line, 16f, 0f, 16f, 0f)
            val ic = IconView(c, if ("1" == r[1]) IconView.HISTORY else IconView.SEARCH, 18)
            line.addView(ic, Ui.lp(Ui.dp(c, 18f), Ui.dp(c, 18f)))
            val sp = SpannableString(r[0])
            val at = r[0].indexOf(q)
            if (at >= 0) sp.setSpan(ForegroundColorSpan(Ui.ACCENT_TEXT), at, at + q.length, 0)
            val t = Ui.text(c, "", 16f, if ("1" == r[1]) Ui.TEXT_2 else Ui.TEXT, false)
            t.setText(sp)
            t.isSingleLine = true
            t.ellipsize = TextUtils.TruncateAt.END
            val tl = Ui.lp(0, -2, 1f)
            tl.leftMargin = Ui.dp(c, 14f)
            line.addView(t, tl)
            line.setOnFocusChangeListener { _, f ->
                line.background = if (f) Ui.round(c, Ui.FOCUS_FILL, 12f) else null
                val color = if (f) Ui.ON_FOCUS else if ("1" == r[1]) Ui.TEXT_2 else Ui.TEXT
                t.setTextColor(color)
                ic.setColor(if (f) Ui.ON_FOCUS else Ui.TEXT_3)
                if (f && at >= 0) {
                    t.setText(SpannableString(r[0]))
                } else if (!f) t.setText(sp)
            }
            ic.setColor(Ui.TEXT_3)
            line.setOnClickListener {
                mInput!!.setText(r[0])
                doSearch(r[0])
            }
            val ll = Ui.lp(-1, Ui.dp(c, 48f))
            ll.bottomMargin = Ui.dp(c, 2f)
            suggest.addView(line, ll)
        }
        // 显式串联联想行的上下焦点：首行按「上」回输入框，行间按上下键顺滑切换，右键不乱跳
        val count = suggest.childCount
        var prev: View? = null
        for (i in 0 until count) {
            val child = suggest.getChildAt(i)
            if (child.id == View.NO_ID) child.id = View.generateViewId()
            child.nextFocusRightId = child.id
            if (i == 0) {
                child.nextFocusUpId = mInput!!.id
                mInput!!.nextFocusDownId = child.id
            } else if (prev != null) {
                prev.nextFocusDownId = child.id
                child.nextFocusUpId = prev.id
            }
            prev = child
        }
        suggest.visibility = View.VISIBLE
        mHistoryHead!!.visibility = View.GONE
        mHistoryRow!!.visibility = View.GONE
        setHotVisible(false)
    }

    private fun doSearch(q: String?) {
        val c = ctx!!
        val im = c.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (im != null && mInput != null) im.hideSoftInputFromWindow(mInput!!.windowToken, 0)
        mQuery = q?.trim() ?: ""
        if (mSuggest != null) {
            mSuggest!!.removeCallbacks(suggestTask)
            suggestSeq++
            mSuggest!!.removeAllViews()
            mSuggest!!.visibility = View.GONE
        }
        if (mQuery.isNotEmpty()) remember(mQuery)
        if (mQuery.isEmpty()) {
            searchGeneration++
            searchHasMore = false
            searchBusy = false
            searchFailed = false
            searchPage = 1
            searchTotal = 0
            searchItems.clear()
            searchIds.clear()
            mInput!!.setText("")
            mInput!!.hint = "输入剧名…"
            mResultBox!!.visibility = View.GONE
            mGrid!!.setData(null)
            setHotVisible(true)
            renderHistory()
            searchMore!!.visibility = View.GONE
            mHint!!.setText("")
            mScroll!!.smoothScrollTo(0, 0)
            return
        }
        mInput!!.setText(mQuery)
        mInput!!.setSelection(mInput!!.length())
        mInput!!.hint = "输入剧名…"
        mInput!!.clearFocus()
        searchGeneration++
        searchPage = 1
        searchTotal = 0
        searchBusy = false
        searchHasMore = true
        searchItems.clear()
        searchIds.clear()
        setHotVisible(false)
        if (mHistoryHead != null) {
            mHistoryHead!!.visibility = View.GONE
            mHistoryRow!!.visibility = View.GONE
        }
        mScroll!!.smoothScrollTo(0, 0)
        mResultBox!!.visibility = View.VISIBLE
        mResultTitle!!.setText("搜索结果")
        mGrid!!.setData(null)
        mGrid!!.showLoading()
        loadSearchPage()
    }

    private fun loadSearchPage() {
        if (searchBusy || !searchHasMore || mQuery.isEmpty()) return
        searchBusy = true
        searchFailed = false
        val generation = searchGeneration
        val page = searchPage
        val query = mQuery
        searchMore!!.visibility = View.GONE
        if (searchItems.isEmpty()) mHint!!.text = "正在搜索「$query」…"
        App.io().execute {
            try {
                val found = OnlineSearch.page(query, page)
                host!!.runOnUiThread {
                    if (generation != searchGeneration) return@runOnUiThread
                    searchBusy = false
                    searchPage = found.number + 1
                    searchTotal = found.total
                    searchHasMore = found.more
                    val added = ArrayList<Series>()
                    for (item in found.items) {
                        if (searchIds.add(item.seriesId)) {
                            searchItems.add(item)
                            added.add(item)
                        }
                    }
                    if (page == 1) mGrid!!.setData(searchItems) else mGrid!!.append(added)
                    mHint!!.text = if (searchItems.isEmpty()) "没有找到相关短剧" else "共 ${max(searchTotal, searchItems.size)} 部"
                    searchMore!!.visibility = View.GONE
                }
            } catch (error: Exception) {
                host!!.runOnUiThread {
                    if (generation != searchGeneration) return@runOnUiThread
                    searchBusy = false
                    searchFailed = true
                    mGrid!!.finishLoading()
                    mHint!!.text = error.message
                    searchMore!!.visibility = View.VISIBLE
                    searchMore!!.isFocusable = true
                    searchMore!!.isEnabled = true
                    searchMore!!.text = "重试加载搜索结果"
                }
            }
        }
    }

    private fun topN(src: List<Series>?, n: Int): List<Series> {
        if (src == null) return ArrayList()
        return if (src.size <= n) src else ArrayList(src.subList(0, n))
    }

    // ------------------------------------------------------------ 热搜

    private var hotShown = true
    private fun hotVisible(): Boolean = hotShown

    /** 热搜区整体显隐：有排名海报就显示海报网格，否则显示文字热词（或加载骨架）。 */
    private fun setHotVisible(show: Boolean) {
        hotShown = show
        mHotHead!!.visibility = if (show) View.VISIBLE else View.GONE
        val grid = mHotGrid != null && mHotGrid!!.count() > 0
        if (mHotGrid != null) mHotGrid!!.visibility = if (show && grid) View.VISIBLE else View.GONE
        mHotHost!!.visibility = if (show && !grid) View.VISIBLE else View.GONE
    }

    private fun defaultHot(): MutableList<String> {
        val l = ArrayList<String>()
        for (s in FALLBACK_HOT) l.add(s)
        return l
    }

    private fun loadHot() {
        if (mHotLoaded) return
        mHotLoaded = true
        App.io().execute {
            var picks: MutableList<Series> = ArrayList()
            try {
                picks = Repo.rank("ranklist_hot_search_sc", null, 24)
            } catch (ignored: Exception) {
            }
            val result = picks
            host!!.runOnUiThread {
                hotSeries.clear()
                val words = LinkedHashSet<String>()
                for (item in result) {
                    if (item.title != null && item.title!!.isNotEmpty()) {
                        hotSeries[item.title!!] = item
                        words.add(item.title!!)
                    }
                }
                hotOffset = 0
                val ranked = ArrayList<Series>()
                for (item in result) {
                    if (item.title == null || item.title!!.isEmpty()) continue
                    item.rank = ranked.size + 1
                    item.showRank = true
                    ranked.add(item)
                    if (ranked.size >= 12) break
                }
                if (ranked.isNotEmpty()) {
                    hotWords = ArrayList(words)
                    mHotHost!!.removeAllViews()
                    mHotHost!!.visibility = View.GONE
                    mHotGrid!!.setData(ranked)
                    mHotGrid!!.visibility = if (hotVisible()) View.VISIBLE else View.GONE
                    if (mNavId != 0) mHotGrid!!.setLeftNavId(mNavId)
                    return@runOnUiThread
                }
                mHotGrid!!.finishLoading()
                mHotGrid!!.visibility = View.GONE
                mHotHost!!.visibility = if (hotShown) View.VISIBLE else View.GONE   // 接口失败：回退文字热词
                if (words.isEmpty()) {
                    mHotHost!!.removeAllViews()
                    val retry = Ui.action(ctx!!, "热搜暂未加载，点击重试", IconView.REFRESH, false)
                    retry.setOnClickListener {
                        mHotLoaded = false
                        showHotLoading()
                        loadHot()
                    }
                    mHotHost!!.addView(retry, Ui.lp(-2, Ui.dp(ctx!!, 44f)))
                } else fillHot(ArrayList(words))
            }
        }
    }

    private fun fillHot(words: List<String>) {
        hotWords = ArrayList(words)
        mHotRotate!!.isEnabled = hotWords.isNotEmpty()
        renderHot()
    }

    private fun showHotLoading() {
        // 热搜榜是海报网格，加载中也用海报骨架
        mHotHost!!.removeAllViews()
        mHotHost!!.visibility = View.GONE
        mHotGrid!!.visibility = if (hotShown) View.VISIBLE else View.GONE
        mHotGrid!!.showLoading()
    }

    private fun renderHot() {
        val c = ctx!!
        mHotHost!!.removeAllViews()
        val columns = if (c.resources.configuration.screenWidthDp >= 1100) 4 else 3
        val count = min(12, hotWords.size)
        var row: LinearLayout? = null
        for (i in 0 until count) {
            if (i % columns == 0) {
                row = Ui.row(c)
                val rlp = Ui.lp(-1, -2)
                rlp.bottomMargin = Ui.dp(c, 10f)
                mHotHost!!.addView(row, rlp)
            }
            val word = hotWords[(hotOffset + i) % hotWords.size]
            val pick = hotSeries[word]
            val chip = Ui.text(c, word, 14f, Ui.TEXT_2, false)
            chip.isSingleLine = true
            chip.ellipsize = TextUtils.TruncateAt.END
            chip.gravity = Gravity.CENTER_VERTICAL
            chip.isFocusable = true
            chip.contentDescription = word
            Ui.tile(chip, false, false, 14f)
            Ui.padding(chip, 16f, 10f, 16f, 10f)
            chip.setOnFocusChangeListener { v, has -> Ui.tile(v as TextView, has, false, 14f) }
            chip.setOnClickListener {
                if (pick != null) host!!.openDetail(pick) else doSearch(word)
            }
            val lp = Ui.lp(0, Ui.dp(c, 44f), 1f)
            chip.id = View.generateViewId()
            if (i % columns == columns - 1 || i == count - 1) chip.nextFocusRightId = chip.id   // 行尾右键停住
            if (i % columns != 0) lp.leftMargin = Ui.dp(c, 10f)
            row!!.addView(chip, lp)
        }
        if (row != null) for (i in max(1, count % columns) until columns) {
            val lp = Ui.lp(0, 1, 1f)
            lp.leftMargin = Ui.dp(c, 10f)
            row!!.addView(View(c), lp)
        }
    }

    // ------------------------------------------------------------ 生命周期

    override fun onShow() {
        loadHot()
    }

    private fun renderList(list: List<Series>) {
        mGrid!!.setData(list)
    }

    override fun onBack(): Boolean {
        if (mQuery.isEmpty()) return false
        doSearch("")
        focusFirst()
        mScroll!!.smoothScrollTo(0, 0)
        return true
    }

    override fun focusFirst() {
        focusSearchInput()
    }

    override fun bindNav(navViewId: Int) {
        mNavId = navViewId
        if (mGrid != null) mGrid!!.setLeftNavId(navViewId)
        if (mHotGrid != null) mHotGrid!!.setLeftNavId(navViewId)
        if (mInput != null && mInput!!.parent is View) {
            (mInput!!.parent as View).nextFocusLeftId = navViewId
        }
    }
}
