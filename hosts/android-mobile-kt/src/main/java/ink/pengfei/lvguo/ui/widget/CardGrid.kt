package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.ui.Ui
import java.util.ArrayDeque
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 自适应卡片网格：根据实际可用宽度调整卡片尺寸和列数，不限制列数上限。
 *
 * 分批渲染：一次最多铺 30 张，滚到底部给一个"加载更多"。
 * 原因是每张卡片都会解码封面，一次铺 200 张会直接把图片内存拉满 ——
 * 而 TV 上用户实际上一次只会看一屏。
 */
open class CardGrid : LinearLayout {
    fun interface OnPick {
        fun onPick(s: Series)
    }

    fun interface OnBindCard {
        fun bind(card: PosterCard, series: Series)
    }

    private var cols = 1
    private val targetW: Int
    private val targetH: Int
    private val gap: Int
    private var cardW: Int
    private var cardH: Int
    private var columnGap: Int
    private var layoutWidth = 0
    private val data = ArrayList<Series>()
    private var shown = 0
    private var centerIncompleteRows = false
    private var leftAligned = false

    fun setLeftAligned(left: Boolean) {
        leftAligned = left
        requestLayout()
    }

    /** Local shelves have a complete data set, so short rows can be centered safely. */
    fun setCenterIncompleteRows(center: Boolean) {
        centerIncompleteRows = center
    }

    private val recycled = ArrayDeque<PosterCard>()
    private var loadingSkeleton = false
    private var batch = 30
    private var pick: OnPick? = null
    private var binder: OnBindCard? = null
    private var leftNavId = 0

    fun setLeftNavId(navId: Int) {
        leftNavId = navId
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child is LinearLayout && child.childCount > 0) {
                child.getChildAt(0).nextFocusLeftId = navId
            }
        }
    }

    fun setOnBindCard(b: OnBindCard?) {
        binder = b
    }

    constructor(c: Context, cardW: Int, cardH: Int, gapDp: Int) : super(c) {
        cols = 1
        this.targetW = cardW
        this.targetH = cardH
        this.cardW = cardW
        this.cardH = cardH
        gap = Ui.dp(c, gapDp.toFloat())
        columnGap = gap
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        viewTreeObserver.addOnScrollChangedListener { refreshVisible() }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        layoutWidth = w
        val available = w - paddingLeft - paddingRight
        if (available <= 0) {
            super.onMeasure(widthSpec, heightSpec)
            return
        }
        val columns = max(1, (available + gap) / (Ui.dp(context, targetW + 4f) + gap))
        val density = resources.displayMetrics.density
        // 上限放宽到 190dp：窄屏（2 列）时卡片仍按原尺寸，宽屏（2 列）时卡片能放大填满，
        // 避免「可用宽度大但卡片被锁在 154dp、剩余空间全挤成列间距」的稀疏观感。
        val widthDp = max(
            60,
            min(
                targetW + 60,
                (((available - gap * (columns - 1)) / columns - Ui.dp(context, 4f)) / density).toInt()
            )
        )
        val cardOuter = Ui.dp(context, widthDp + 4f)
        val colGap = if (columns > 1) max(Ui.dp(context, 8f), (available - columns * cardOuter) / (columns - 1)) else gap
        if (columns != cols || widthDp != cardW || colGap != columnGap) {
            recycled.clear()
            cols = columns
            cardW = widthDp
            cardH = (widthDp.toFloat() * targetH / targetW).roundToInt()
            columnGap = colGap
            if (loadingSkeleton) showLoading() else rebuild()
        } else {
            for (i in 0 until childCount) if (getChildAt(i) is LinearLayout) centerRow(getChildAt(i) as LinearLayout)
        }
        super.onMeasure(widthSpec, heightSpec)
    }

    fun setOnPick(p: OnPick?) {
        pick = p
    }

    fun setData(list: List<Series>?) {
        loadingSkeleton = false
        data.clear()
        if (list != null) data.addAll(list)
        shown = 0
        rebuild()
    }

    fun setBatch(n: Int) {
        batch = n
    }

    fun append(more: List<Series>?) {
        clearTailLoading()
        if (loadingSkeleton) {
            loadingSkeleton = false
            removeAllViews()
        }
        if (more.isNullOrEmpty()) return
        data.addAll(more)
        addBatch()
    }

    fun count(): Int = data.size

    fun showLoading() {
        if (data.isNotEmpty()) return
        loadingSkeleton = true
        removeAllViews()
        addView(
            SkeletonView(context, SkeletonView.GRID, cols, cardH, 2)
                .gridGeometry(cardW, columnGap, leftAligned),
            Ui.lp(-1, -2)
        )
    }

    fun finishLoading() {
        clearTailLoading()
        if (loadingSkeleton) {
            loadingSkeleton = false
            removeAllViews()
        }
    }

    @Suppress("DEPRECATION")
    fun showTailLoading() {
        if (data.isEmpty()) {
            showLoading()
            return
        }
        clearTailLoading()
        if (shown < data.size) return
        val missing = (cols - shown % cols) % cols
        var last: LinearLayout? = null
        for (n in childCount - 1 downTo 0) if (getChildAt(n) is LinearLayout) {
            last = getChildAt(n) as LinearLayout
            break
        }
        if (last != null && missing > 0 && last.childCount > 0) for (n in 0 until missing) {
            val cell = SkeletonView(context, SkeletonView.GRID, 1, cardH, 1).gridGeometry(cardW, 0, true)
            cell.setTag("tail_skeleton")
            val lp = Ui.lp(Ui.dp(context, (cardW + 4).toFloat()), -2)
            lp.leftMargin = columnGap
            last.addView(cell, lp)
        }
        val row = SkeletonView(context, SkeletonView.GRID, cols, cardH, 1).gridGeometry(cardW, columnGap, leftAligned)
        row.setTag("tail_skeleton")
        addView(row, Ui.lp(-1, -2))
    }

    @Suppress("DEPRECATION")
    private fun clearTailLoading() {
        for (n in childCount - 1 downTo 0) {
            val child = getChildAt(n)
            if ("tail_skeleton" == child.tag) {
                removeViewAt(n)
                continue
            }
            if (child is LinearLayout) {
                for (k in child.childCount - 1 downTo 0) {
                    if ("tail_skeleton" == child.getChildAt(k).tag) child.removeViewAt(k)
                }
            }
        }
    }

    private fun rebuild() {
        removeAllViews()
        recycled.clear()
        shown = 0
        addBatch()
    }

    @Suppress("DEPRECATION")
    private fun addBatch() {
        // 移除旧的"更多"按钮
        val n = childCount
        if (n > 0) {
            val last = getChildAt(n - 1)
            if (last is TextView && "更多" == java.lang.String.valueOf(last.tag)) {
                removeViewAt(n - 1)
            }
        }

        val end = min(data.size, shown + batch)
        var row: LinearLayout? = null
        var col = 0

        // 若最后一行没填满，先补齐到该行
        if (shown % cols != 0) {
            row = getChildAt(childCount - 1) as LinearLayout
            col = shown % cols
            restoreRow(row)
        }

        for (i in shown until end) {
            if (col == 0) {
                row = Ui.row(context)
                row.clipChildren = false
                row.clipToPadding = false
                row.setTag(i)
                centerRow(row)
                val rlp = Ui.lp(-1, -2)
                rlp.bottomMargin = gap
                addView(row, rlp)
            }
            row!!.addView(makeCard(i, col))
            col = (col + 1) % cols
        }
        shown = end
        post { refreshVisible() }

        // 不再放「加载更多」按钮：滚到附近或焦点进入最后两行时自动追加下一批
    }

    @Suppress("DEPRECATION")
    private fun centerRow(row: LinearLayout) {
        if (leftAligned || row.childCount >= cols) {
            row.setPadding(0, 0, 0, 0)
            return
        }
        val start = if (row.tag is Int) row.tag as Int else 0
        val slots = if (centerIncompleteRows) max(1, min(cols, data.size - start)) else cols
        val content = slots * Ui.dp(context, (cardW + 4).toFloat()) + (slots - 1) * columnGap
        val inset = max(0, (layoutWidth - paddingLeft - paddingRight - content) / 2)
        row.setPadding(inset, 0, inset, 0)
    }

    private fun makeCard(index: Int, col: Int): PosterCard {
        val s = data[index]
        var card = recycled.pollFirst()
        if (card == null) card = PosterCard(context, s, cardW, cardH) else card.bind(s)
        binder?.bind(card, s)
        card.setOnClickListener { pick?.onPick(s) }
        val lp = Ui.lp(Ui.dp(context, (cardW + 4).toFloat()), -2)
        if (col != 0) lp.leftMargin = columnGap
        card.layoutParams = lp
        card.nextFocusLeftId = if (col == 0 && leftNavId != 0) leftNavId else View.NO_ID
        return card
    }

    @Suppress("DEPRECATION")
    private fun restoreRow(row: LinearLayout) {
        if (row.childCount != 0 || row.tag !is Int) return
        val start = row.tag as Int
        for (k in start until min(start + cols, shown)) row.addView(makeCard(k, k - start))
        row.layoutParams.height = LayoutParams.WRAP_CONTENT
        row.requestLayout()
    }

    /** 最后一次获得焦点的卡片所在行：打开详情再返回时要把焦点放回这张卡，所以这一行永不回收。 */
    private var lastFocusRow: View? = null
    private var nearEnd: Runnable? = null

    /** 焦点接近最后一行且数据已全部铺出时回调（页面据此自动加载下一页，不需要「加载更多」按钮）。 */
    fun setOnNearEnd(r: Runnable?) {
        nearEnd = r
    }

    private val focusWatcher = ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
        if (newFocus == null) return@OnGlobalFocusChangeListener
        var row: View = newFocus
        while (row.parent is View && row.parent !== this) row = row.parent as View
        if (row.parent !== this) return@OnGlobalFocusChangeListener
        lastFocusRow = row
        val index = indexOfChild(row)
        if (index >= childCount - 2) {
            if (shown < data.size) post { addBatch() }
            else nearEnd?.let { post(it) }   // 本地数据铺完了：让页面去取下一页
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalFocusChangeListener(focusWatcher)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalFocusChangeListener(focusWatcher)
        super.onDetachedFromWindow()
    }

    private fun recycleRow(row: LinearLayout) {
        if (row.childCount == 0 || row.hasFocus() || row === lastFocusRow || row.height == 0) return
        row.layoutParams.height = row.height
        for (j in row.childCount - 1 downTo 0) {
            val child = row.getChildAt(j)
            row.removeViewAt(j)
            if (child is PosterCard && recycled.size < cols * 3) recycled.addLast(child)
        }
        row.requestLayout()
    }

    private val visibleRect = Rect()

    override fun onVisibilityChanged(changed: View, visibility: Int) {
        super.onVisibilityChanged(changed, visibility)
        post { refreshVisible() }
    }

    private fun refreshVisible() {
        val shownVisible = isShown && getGlobalVisibleRect(visibleRect)
        val top = visibleRect.top
        val bottom = visibleRect.bottom
        val location = IntArray(2)
        getLocationOnScreen(location)
        val margin = Ui.dp(context, (cardH * 2 + 48).toFloat())
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child !is LinearLayout) continue
            val row = child
            val active = shownVisible && location[1] + row.bottom > top - margin && location[1] + row.top < bottom + margin
            if (active) restoreRow(row) else recycleRow(row)
            for (j in 0 until row.childCount) if (row.getChildAt(j) is PosterCard) {
                (row.getChildAt(j) as PosterCard).onActiveChanged(active)
            }
        }
        if (shownVisible && shown < data.size && location[1] + height - bottom < margin) addBatch()
    }

    /** 删掉一部剧（就地重排），焦点落在原位置的下一张，没有就前一张。 */
    fun remove(seriesId: String) {
        var at = -1
        for (i in data.indices) if (seriesId == data[i].seriesId) {
            at = i
            break
        }
        if (at < 0) return
        val keepShown = max(shown - 1, 0)
        data.removeAt(at)
        removeAllViews()
        recycled.clear()
        lastFocusRow = null
        shown = 0
        val keep = batch
        batch = max(keepShown, 1)
        addBatch()
        batch = keep
        focusIndex(min(at, data.size - 1))
    }

    fun focusIndex(index: Int) {
        if (index < 0) return
        val r = index / cols
        val c = index % cols
        var seen = 0
        for (i in 0 until childCount) {
            val row = getChildAt(i)
            if (row !is LinearLayout || row.tag !is Int) continue
            if (seen++ == r) {
                restoreRow(row)
                val card = row.getChildAt(c)
                if (card != null) card.requestFocus()
                return
            }
        }
    }

    fun focusFirst() {
        for (i in 0 until childCount) {
            val row = getChildAt(i)
            if (row is LinearLayout && row.isShown) {
                for (j in 0 until row.childCount) {
                    val c = row.getChildAt(j)
                    if (c.isFocusable) {
                        c.requestFocus()
                        return
                    }
                }
            }
        }
    }
}
