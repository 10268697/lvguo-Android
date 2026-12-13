package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.graphics.Rect
import android.view.KeyEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.max
import kotlin.math.min

/**
 * 横向内容行。
 *
 * TV 端的滚动是"焦点驱动"而不是触摸拖动，所以这里做两件事：
 *  1) 任一子项获得焦点时，把它滚到距左边缘约 1/5 的位置，露出的后续卡片给人"还有内容"的暗示；
 *  2) 视窗化管理：只有当前视窗 ±1 屏范围内的卡片才真正解码封面图，
 *     其余保持占位。这样一行 30 张卡片的内存占用与一屏 7 张几乎一致。
 *
 * 没有引 RecyclerView：TV 上一行最多几十项，View 复用的收益远小于
 * 焦点跳转时 viewType 重建带来的抖动；改用"限制解码范围"来控制内存更直接。
 */
open class HScrollRow(c: Context, gapDp: Int) : HorizontalScrollView(c) {
    interface Visible {
        fun onActiveChanged(active: Boolean)
    }

    private val mRow = LinearLayout(c)
    private val mItems = ArrayList<View>()
    private var mGap = 0
    private var mLastFocusedIndex = -1
    private var mRestoreIndex = -1
    private var mLastFocusedSeriesId: String? = null
    private var mRestoreSeriesId: String? = null
    private val visibleRect = Rect()

    init {
        mGap = Ui.dp(c, gapDp.toFloat())
        isHorizontalScrollBarEnabled = false
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        clipChildren = false
        overScrollMode = OVER_SCROLL_NEVER
        isFocusable = false
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        isHorizontalFadingEdgeEnabled = false

        mRow.orientation = LinearLayout.HORIZONTAL
        mRow.clipChildren = false
        mRow.clipToPadding = false
        addView(mRow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        viewTreeObserver.addOnScrollChangedListener { refreshVisible() }
        viewTreeObserver.addOnGlobalLayoutListener { refreshVisible() }
    }

    fun inner(): LinearLayout = mRow

    fun clear() {
        val focused = findFocus()
        val focusedIndex = indexContaining(focused)
        if (focusedIndex >= 0) rememberItem(focusedIndex)
        if (mLastFocusedIndex >= 0) {
            mRestoreIndex = mLastFocusedIndex
            mRestoreSeriesId = mLastFocusedSeriesId
        }
        mRow.removeAllViews()
        mItems.clear()
    }

    fun add(v: View) {
        val lp = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        lp.rightMargin = mGap
        v.layoutParams = lp
        mRow.addView(v, lp)
        if (v.id == View.NO_ID) v.id = View.generateViewId()
        if (mItems.isNotEmpty()) {
            val prev = mItems[mItems.size - 1]
            if (prev.nextFocusRightId == prev.id) prev.nextFocusRightId = View.NO_ID
        }
        v.nextFocusRightId = v.id
        mItems.add(v)
        attachFocusScroll(v)
    }

    fun size(): Int = mItems.size

    fun item(i: Int): View? = if (i in 0 until mItems.size) mItems[i] else null

    fun addAll(list: List<View>) {
        for (v in list) add(v)
        refreshVisible()
    }

    // ------------------------------------------------------------ 焦点滚动

    private fun attachFocusScroll(v: View) {
        val onFocused = Runnable {
            val idx = mItems.indexOf(v)
            if (idx >= 0) rememberItem(idx)
            scrollIntoView(v)
            refreshVisible()
            for (i in idx + 1..idx + 3) {
                if (i < mItems.size) setActive(mItems[i], true)
            }
        }
        if (v is PosterCard) {
            val own = v.onFocused
            v.onFocused = Runnable { onFocused.run(); own?.run() }
        } else {
            val own = v.onFocusChangeListener
            v.setOnFocusChangeListener { view, has ->
                own?.onFocusChange(view, has)
                if (has) onFocused.run()
            }
        }
    }

    /** Keep the current horizontal position unless the focused card is outside the viewport. */
    private fun scrollIntoView(v: View) {
        val vx = v.left
        val vw = v.width
        if (vw <= 0) {
            post { scrollIntoView(v) }
            return
        }
        val current = scrollX
        var target = current
        if (vx < current) target = vx else if (vx + vw > current + width) target = vx + vw - width
        val maxScroll = max(0, mRow.width - width)
        if (target < 0) target = 0
        if (target > maxScroll) target = maxScroll
        if (target != current) smoothScrollTo(target, 0)
    }

    private fun rememberItem(index: Int) {
        if (index < 0 || index >= mItems.size) return
        mLastFocusedIndex = index
        val item = mItems[index]
        mLastFocusedSeriesId = if (item is PosterCard) item.seriesId else null
    }

    private fun indexContaining(focused: View?): Int {
        if (focused == null) return -1
        for (i in mItems.indices) {
            val item = mItems[i]
            var current: View? = focused
            while (current != null && current !== item) {
                if (current.parent !is View) break
                current = current.parent as View
            }
            if (current === item) return i
        }
        return -1
    }

    private fun resolveRememberedFocus(): View? {
        if (mItems.isEmpty()) return null
        if (mRestoreSeriesId != null) {
            for (item in mItems) {
                if (item is PosterCard && mRestoreSeriesId == item.seriesId &&
                    item.visibility == VISIBLE && item.isFocusable) return item
            }
        }
        val remembered = if (mRestoreIndex >= 0) mRestoreIndex else mLastFocusedIndex
        if (remembered < 0) return null
        val at = max(0, min(remembered, mItems.size - 1))
        for (d in mItems.indices) {
            val right = at + d
            if (right < mItems.size && mItems[right].visibility == VISIBLE && mItems[right].isFocusable) return mItems[right]
            val left = at - d
            if (left >= 0 && mItems[left].visibility == VISIBLE && mItems[left].isFocusable) return mItems[left]
        }
        return null
    }

    /** Last focused child in this horizontal row, if one has been focused before. */
    fun rememberedFocus(): View? {
        if (mItems.isEmpty()) return null
        mRestoreIndex = mLastFocusedIndex
        mRestoreSeriesId = mLastFocusedSeriesId
        return resolveRememberedFocus()
    }

    /** Restore focus after the row's children have been replaced. */
    fun focusRemembered(): Boolean {
        val target = resolveRememberedFocus() ?: return false
        mRestoreIndex = -1
        mRestoreSeriesId = null
        target.requestFocus()
        return true
    }

    fun focusFirst() {
        for (v in mItems) {
            if (v.visibility == VISIBLE && v.isFocusable) {
                v.requestFocus()
                return
            }
        }
    }

    fun focusLast() {
        for (i in mItems.indices.reversed()) {
            val v = mItems[i]
            if (v.visibility == VISIBLE && v.isFocusable) {
                v.requestFocus()
                return
            }
        }
    }

    /** 焦点是否已在该行内 */
    fun hasFocusInside(): Boolean {
        val f = findFocus()
        return f != null && f !== this
    }

    // ------------------------------------------------------------ 视窗化

    private fun refreshVisible() {
        val shown = isShown && getGlobalVisibleRect(visibleRect)
        val x0 = scrollX - width
        val x1 = scrollX + width * 2
        for (v in mItems) {
            val visible = shown && v.right > x0 && v.left < x1
            setActive(v, visible)
        }
    }

    private fun setActive(v: View, active: Boolean) {
        if (v !is Visible) return
        @Suppress("DEPRECATION")
        val cur = v.getTag(TAG_ACTIVE) as Boolean?
        if (cur != null && cur == active) return
        @Suppress("DEPRECATION")
        v.setTag(TAG_ACTIVE, active)
        v.onActiveChanged(active)
    }

    companion object {
        private const val TAG_ACTIVE = 0x7f0e0001
    }

    override fun dispatchKeyEvent(e: KeyEvent?): Boolean = super.dispatchKeyEvent(e)
}
