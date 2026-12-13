package ink.pengfei.lvguo.ui.page

import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.ui.Page
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.widget.CardGrid
import ink.pengfei.lvguo.ui.widget.FocusScrollView
import ink.pengfei.lvguo.ui.widget.SkeletonView
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.HashSet
import java.util.LinkedHashMap
import java.util.UUID
import kotlin.math.max

/** Actual server selectors and cursors; changing a condition starts a new result generation. */
class FilterPage : Page {
    /** true=榜单页（只有内容类型 + 榜单页签）；false=分类页（内容类型 + 题材筛选，不出现榜单）。 */
    private val rankMode: Boolean

    constructor(rank: Boolean) {
        rankMode = rank
    }

    private var scroll: ScrollView? = null
    private var groups: LinearLayout? = null
    private var grid: CardGrid? = null
    private var status: TextView? = null
    private var more: TextView? = null
    private var filterSummary: TextView? = null
    private var first: View? = null
    private var board = Repo.BOARD_RECOMMEND
    private var filter = ""
    private var session = UUID.randomUUID().toString()
    private var cursor = 0
    private var generation = 0
    private var nav = 0
    private var loading = false
    private var started = false
    private var hasMore = true
    private var selectors = false
    private val seen = HashSet<String?>()
    private val chips = LinkedHashMap<TextView, Array<String>>()
    private var categoryOptions: JSONObject? = null
    private var contentType = "all"
    private val selected = JSONObject()
    private var selectorRows = JSONArray()
    private var activeGroup = 0
    private var groupTabs: LinearLayout? = null
    private var optionHost: LinearLayout? = null
    private var emptyPages = 0
    private var refocusType = false

    override fun onBack(): Boolean {
        if (scroll != null && scroll!!.scrollY > 0) {
            if (first != null) first!!.requestFocus()
            scroll!!.post { scroll!!.smoothScrollTo(0, 0) }
            return true
        }
        return false
    }

    override fun build(): View {
        val c = ctx!!
        scroll = FocusScrollView(c)
        scroll!!.isVerticalScrollBarEnabled = false
        scroll!!.overScrollMode = View.OVER_SCROLL_NEVER
        scroll!!.isFocusable = false
        val col = Ui.column(c)
        Ui.padding(col, 16f, 20f, 16f, 28f)
        scroll!!.addView(col)
        // 标题区压矮：去掉空的副标题占位，内容离顶部更近
        val heading = Ui.text(c, if (rankMode) "榜单" else "分类", 22f, Ui.TEXT, true)
        val hl = Ui.lp(-2, -2)
        hl.bottomMargin = Ui.dp(c, if (rankMode) 6f else 10f)
        col.addView(heading, hl)
        groups = Ui.column(c)
        groups!!.clipChildren = false
        groups!!.clipToPadding = false
        col.clipChildren = false
        col.clipToPadding = false
        col.addView(groups, Ui.lp(-1, -2))
        if (rankMode) addGroup("榜单", arrayOf("推荐", "热播", "新剧"), arrayOf(Repo.BOARD_RECOMMEND, Repo.BOARD_HOT, Repo.BOARD_NEW), true)
        groups!!.addView(SkeletonView(c, SkeletonView.FILTERS, 4, 0, 4), Ui.lp(-1, -2))
        status = Ui.text(c, "", 13f, Ui.TEXT_3, false)
        Ui.padding(status!!, 0f, 16f, 0f, 16f)
        col.addView(status)
        grid = CardGrid(c, Ui.GRID_CARD_W, Ui.GRID_CARD_H, 18)
        grid!!.setLeftAligned(true)
        grid!!.setOnPick { host!!.openDetail(it) }
        grid!!.setOnBindCard { card, s -> card.onHighlighted = { ink.pengfei.lvguo.media.PlaybackWarmup.schedule(s.seriesId) } }
        val gridLp = Ui.lp(-1, -2)
        gridLp.topMargin = Ui.dp(c, 18f)
        col.addView(grid, gridLp)
        more = Ui.action(c, "继续加载", -1, false)
        more!!.isFocusable = false
        more!!.visibility = View.GONE
        grid!!.setOnNearEnd { load() }
        more!!.setOnClickListener { if (categoryOptions == null) loadCategoryOptions() else load() }
        col.addView(more, Ui.lp(-1, Ui.dp(c, 46f)))
        scroll!!.viewTreeObserver.addOnScrollChangedListener { requestMoreIfNear() }
        return scroll!!
    }

    private fun addGroup(label: String, namesIn: Array<String>, idsIn: Array<String>, boards: Boolean) {
        if ("画风" == label || "剧集画风" == label) return
        var names = namesIn
        var ids = idsIn
        if (!boards && "体裁" != label && "" !in ids) {
            val allNames = Array(names.size + 1) { "" }
            val allIds = Array(ids.size + 1) { "" }
            allNames[0] = "全部"
            allIds[0] = ""
            System.arraycopy(names, 0, allNames, 1, names.size)
            System.arraycopy(ids, 0, allIds, 1, ids.size)
            names = allNames
            ids = allIds
        }
        val c = ctx!!
        val line = Ui.row(c)
        val heading = shortLabel(label)
        val bare = boards || "体裁" == label
        val title = Ui.text(c, if (bare) "" else heading, 15f, Ui.TEXT_3, false)
        title.isSingleLine = true
        title.gravity = Gravity.CENTER_VERTICAL
        line.addView(title, Ui.lp(Ui.dp(c, if (bare) 0f else 52f), Ui.dp(c, if (boards) 44f else 36f)))
        val strip = HorizontalScrollView(c)
        strip.isHorizontalScrollBarEnabled = false
        strip.isHorizontalFadingEdgeEnabled = false
        strip.overScrollMode = View.OVER_SCROLL_NEVER
        strip.isFocusable = false
        val row = Ui.row(c)
        Ui.padding(row, if (boards) 0f else 4f, if (boards) 6f else 1f, 8f, if (boards) 6f else 1f)
        row.clipChildren = false
        row.clipToPadding = false
        strip.clipChildren = false
        strip.clipToPadding = false
        strip.addView(row)
        line.addView(strip, Ui.lp(0, -2, 1f))
        val lineLp = Ui.lp(-1, -2)
        lineLp.bottomMargin = Ui.dp(c, if (boards) 10f else 0f)
        // 榜单页签：第一项文字与左侧标题对齐（把页签自身的内边距让到页面留白里）
        if (boards) lineLp.leftMargin = -Ui.dp(c, 14f)
        else if ("体裁" == label) {
            lineLp.leftMargin = -Ui.dp(c, 14f)
            lineLp.bottomMargin = Ui.dp(c, 4f)
        }
        groups!!.addView(line, lineLp)
        for (n in names.indices) {
            val id = ids[n]
            val chip = Ui.text(c, if (!boards && id.isEmpty()) "全部" else names[n], if (boards) 16f else 15f, Ui.TEXT_2, false)
            chip.isSingleLine = true
            chip.isFocusable = true
            chip.id = View.generateViewId()
            Ui.padding(chip, if (boards) 14f else 10f, 0f, if (boards) 14f else 10f, 0f)
            chip.setIncludeFontPadding(false)
            chip.minHeight = 0
            chip.gravity = Gravity.CENTER
            chip.setLineSpacing(0f, 1f)
            chips[chip] = arrayOf(if (boards) "board" else "filter", id, label)
            chip.onFocusChangeListener = View.OnFocusChangeListener { _, has ->
                paint()
                if (has) {
                    strip.post {
                        strip.smoothScrollTo(max(0, chip.left - (strip.width - chip.width) / 2), 0)
                        // 回到最上面一行筛选时把页面滚回顶部，标题不被遮住
                        if (groups!!.indexOfChild(line) == 0) scroll!!.postDelayed({
                            if (chip.hasFocus()) scroll!!.smoothScrollTo(0, 0)
                        }, 120)
                    }
                }
            }
            chip.setOnClickListener {
                if (id == (if ("体裁" == label) contentType else if (boards) board else selected.optString(label))) return@setOnClickListener
                if ("体裁" == label) {
                    contentType = id
                    board = ""
                    selectedReset()
                    refocusType = true
                    paint()
                    loadCategoryOptions()
                    return@setOnClickListener
                }
                if (boards) {
                    groups!!.isFocusableInTouchMode = true
                    groups!!.requestFocus()
                    board = id
                    configure(null)
                    groups!!.post {
                        for (entry in chips) {
                            val tag = entry.value
                            if ("board" == tag[0] && id == tag[1]) {
                                entry.key.requestFocus()
                                groups!!.isFocusableInTouchMode = false
                                groups!!.isFocusable = false
                                break
                            }
                        }
                    }
                } else {
                    try {
                        if (id.isEmpty()) selected.remove(label) else selected.put(label, id)
                    } catch (ignored: Exception) {
                    }
                }
                paint()
                reset()
                row.post {
                    val next = row.getChildAt(row.indexOfChild(chip) + 1)
                    val right = next?.right ?: chip.right
                    val left = strip.scrollX
                    val margin = Ui.dp(c, 8f)
                    if (chip.left < left + margin) strip.smoothScrollTo(max(0, chip.left - margin), 0)
                    else if (right > left + strip.width - margin) strip.smoothScrollTo(max(0, right - strip.width + margin), 0)
                }
            }
            val lp = Ui.lp(-2, Ui.dp(c, if (boards) 44f else 32f))
            lp.rightMargin = Ui.dp(c, if (boards) 14f else 4f)
            row.addView(chip, lp)
            if (first == null) first = chip
            if (id == (if (boards) board else selected.optString(label))) {
                strip.post { strip.smoothScrollTo(max(0, chip.left - (strip.width - chip.width) / 2), 0) }
            }
        }
        paint()
    }

    /** 筛选项标题统一两个字（和手机端一致）。 */
    private fun shortLabel(label: String?): String {
        if (label == null) return ""
        return when (label) {
            "综合" -> "受众"
            "主题情节", "主题" -> "题材"
            "角色设定", "设定" -> "人设"
            "时代背景" -> "背景"
            "体裁" -> "类型"
            else -> if (label.length > 2) label.substring(label.length - 2) else label
        }
    }

    private fun paint() {
        val c = ctx!!
        if (filterSummary != null) {
            var label = ""
            for (n in 0 until selectorRows.length()) {
                val group = selectorRows.optJSONObject(n)
                val items = group?.optJSONArray("items")
                for (k in 0 until (items?.length() ?: 0)) {
                    val item = items!!.optJSONObject(k)
                    if (item != null && filter.isNotEmpty() && filter == item.optString("id")) label = item.optString("label")
                }
            }
            filterSummary!!.visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
            filterSummary!!.text = "当前题材：$label"
        }
        for (e in chips) {
            val v = e.key
            val tag = e.value
            var sel = tag[1] == (if ("体裁" == tag[2]) contentType else if ("board" == tag[0]) board else selected.optString(tag[2]))
            val focus = v.hasFocus()
            if ("filter" == tag[0] && tag[1].isEmpty()) sel = selected.optString(tag[2]).isEmpty()
            // 榜单是一级页签：选中=白色粗体+品牌色短下划线；筛选项选中=品牌色淡底胶囊。
            // 未选中只留文字（避免满屏灰块），聚焦一律实心高亮。
            val isBoard = "board" == tag[0]
            if (focus) {
                v.background = Ui.pill(c, Ui.FOCUS_FILL)
                v.setTextColor(Ui.ON_FOCUS)
            } else if (sel && isBoard) {
                v.background = underline()
                v.setTextColor(Ui.TEXT)
            } else if (sel) {
                v.background = Ui.pill(c, Ui.TINT_PRIMARY)
                v.setTextColor(Ui.ACCENT_TEXT)
            } else {
                v.background = null
                v.setTextColor(Ui.TEXT_2)
            }
            v.setTypeface(null, if (focus || sel) Typeface.BOLD else Typeface.NORMAL)
            v.setPaintFlags(v.paintFlags and android.graphics.Paint.UNDERLINE_TEXT_FLAG.inv())
        }
    }

    private fun underline(): Drawable {
        val c = ctx!!
        val bar = GradientDrawable()
        bar.setColor(Ui.PRIMARY)
        bar.cornerRadius = Ui.dp(c, 2f).toFloat()
        val d = LayerDrawable(arrayOf<Drawable>(bar))
        d.setLayerGravity(0, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        d.setLayerWidth(0, Ui.dp(c, 22f))
        d.setLayerHeight(0, Ui.dp(c, 3f))
        d.setLayerInsetBottom(0, Ui.dp(c, 2f))
        return d
    }

    private fun selectedReset() {
        val keys = ArrayList<String>()
        val it = selected.keys()
        while (it.hasNext()) keys.add(it.next())
        for (key in keys) selected.remove(key)
    }

    private fun loadCategoryOptions() {
        val wanted = contentType
        val token = ++generation
        loading = false
        App.io().execute {
            try {
                val data = Browse.categoryOptions(wanted)
                host!!.runOnUiThread {
                    if (token != generation || wanted != contentType) return@runOnUiThread
                    categoryOptions = data
                    configure(null)
                    reset()
                }
            } catch (e: Exception) {
                host!!.runOnUiThread {
                    if (token != generation) return@runOnUiThread
                    status!!.text = "分类加载失败"
                    status!!.visibility = View.VISIBLE
                    more!!.text = "重试"
                    more!!.visibility = View.VISIBLE
                    more!!.isFocusable = true
                }
            }
        }
    }

    private fun configure(selector: JSONObject?) {
        val data = categoryOptions ?: return
        try {
            groups!!.removeAllViews()
            chips.clear()
            first = null
            var types = data.getJSONArray("types")
            var boards = data.getJSONArray("boards")
            // 榜单页选了类型后：该类型下的「推荐榜」上游不按类型过滤（返回的仍是全站榜），不展示
            if (rankMode && "all" != contentType) {
                val kept = JSONArray()
                for (n in 0 until boards.length()) {
                    val id = boards.getJSONObject(n).optString("id")
                    if (!id.endsWith("_hot_sc") && !id.endsWith("_hot_rank")) kept.put(boards.getJSONObject(n))
                }
                if (kept.length() > 0) boards = kept
            }
            var current: JSONObject? = null
            for (n in 0 until boards.length()) if (board == boards.getJSONObject(n).optString("id")) current = boards.getJSONObject(n)
            if (current == null && boards.length() > 0) {
                current = boards.getJSONObject(0)
                board = current.getString("id")
            }
            // 类型（全部 / 漫剧 / 真人剧 / AI剧）只在榜单页，且不带行标题；分类页不放
            if (rankMode && types.length() > 1) addJsonGroup("体裁", types, false)
            // 内容类型（全部/真人剧/漫剧/AI剧）两页都有；榜单页签只在榜单页，题材筛选只在分类页
            if (rankMode) addJsonGroup("榜单", boards, true)
            val rows = if (current == null || rankMode) JSONArray() else current.getJSONArray("groups")
            selectorRows = rows
            val valid = HashSet<String>()
            for (r in 0 until rows.length()) {
                val row = rows.getJSONObject(r)
                val opts = row.getJSONArray("items")
                val name = row.getString("name")
                for (k in 0 until opts.length()) if (selected.optString(name) == opts.getJSONObject(k).getString("id")) valid.add(name)
            }
            val stale = ArrayList<String>()
            val keys = selected.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                if (!valid.contains(name)) stale.add(name)
            }
            for (name in stale) selected.remove(name)
            for (n in 0 until rows.length()) {
                val group = rows.getJSONObject(n)
                addJsonGroup(group.getString("name"), group.getJSONArray("items"), false)
            }
            selectors = true
            paint()
            if (nav != 0) bindNav(nav)
            if (refocusType) {
                refocusType = false
                for (entry in chips) {
                    val tag = entry.value
                    if ("体裁" == tag[2] && contentType == tag[1]) {
                        val chip = entry.key
                        chip.post { chip.requestFocus() }
                        break
                    }
                }
            }
        } catch (ignored: Exception) {
        }
    }

    @Throws(JSONException::class)
    private fun addJsonGroup(name: String, items: JSONArray, boards: Boolean) {
        val names = Array(items.length()) { "" }
        val ids = Array(items.length()) { "" }
        for (n in 0 until items.length()) {
            val item = items.getJSONObject(n)
            names[n] = item.getString("label")
            ids[n] = item.getString("id")
        }
        addGroup(name, names, ids, boards)
    }

    private fun reset() {
        emptyPages = 0
        generation++
        cursor = 0
        session = UUID.randomUUID().toString()
        loading = false
        hasMore = true
        seen.clear()
        grid!!.setData(null)
        grid!!.showLoading()
        load()
    }

    private fun requestMoreIfNear() {
        val s = scroll ?: return
        if (s.isShown && started && !loading && hasMore && emptyPages < 3 &&
            (s.getChildAt(0)?.height ?: 0) - s.scrollY - s.height < max(s.height, Ui.dp(ctx!!, 650f))
        ) load()
    }

    private fun load() {
        if (loading || !hasMore) return
        loading = true
        val token = generation
        val offset = cursor
        val b = board
        val f = filter
        val s = session
        val t = contentType
        val selection = selected.toString()
        status!!.text = ""
        status!!.visibility = View.GONE
        more!!.text = "•••"
        grid!!.showTailLoading()
        App.io().execute {
            try {
                val result = Browse.categoryPage(t, b, JSONObject(selection), offset, s)
                host!!.runOnUiThread {
                    if (token != generation) return@runOnUiThread
                    loading = false
                    cursor = result.next
                    session = result.session
                    hasMore = result.more
                    val add = ArrayList<Series>()
                    for (item in result.items) if (seen.add(item.seriesId)) add.add(item)
                    grid!!.append(add)
                    grid!!.setLeftNavId(nav)
                    emptyPages = if (add.isEmpty()) emptyPages + 1 else 0
                    val emptyDone = seen.isEmpty() && !hasMore
                    status!!.text = if (emptyDone) "暂无相关短剧" else ""
                    status!!.visibility = if (emptyDone) View.VISIBLE else View.GONE
                    more!!.text = if (hasMore) "加载更多" else "没有更多了"
                    more!!.visibility = View.GONE
                    // 首轮先出：Core 现在只返回一页就立即交付，这里首屏内容不足一屏时
                    // 后台静默续拉补齐（延迟触发，让首轮先完成渲染，用户先看到内容）。
                    if (hasMore && add.isNotEmpty() && offset == 0 && seen.size < 12) {
                        scroll!!.postDelayed({ requestMoreIfNear() }, 250)
                    } else {
                        scroll!!.post { requestMoreIfNear() }
                    }
                }
            } catch (error: Exception) {
                host!!.runOnUiThread {
                    if (token != generation) return@runOnUiThread
                    loading = false
                    grid!!.finishLoading()
                    status!!.visibility = View.VISIBLE
                    status!!.text = "加载失败"
                    more!!.text = "重试"
                    more!!.visibility = View.VISIBLE
                    more!!.isFocusable = true
                }
            }
        }
    }

    override fun onShow() {
        if (!started) {
            started = true
            grid!!.showLoading()
            loadCategoryOptions()
        }
    }

    override fun focusFirst() {
        first?.requestFocus()
    }

    override fun bindNav(id: Int) {
        nav = id
        if (first != null) first!!.nextFocusLeftId = id
        grid!!.setLeftNavId(id)
        if (groupTabs != null && groupTabs!!.childCount > 0) groupTabs!!.getChildAt(0).nextFocusLeftId = id
        if (optionHost != null) for (n in 0 until optionHost!!.childCount) {
            val row = optionHost!!.getChildAt(n) as LinearLayout
            if (row.childCount > 0) row.getChildAt(0).nextFocusLeftId = id
        }
    }
}
