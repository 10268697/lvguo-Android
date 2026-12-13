package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.widget.ScrollView

/** Scrolls vertically focused content into view with an animation. */
open class FocusScrollView(context: Context) : ScrollView(context) {
    init {
        isSmoothScrollingEnabled = true
    }

    /** Subclasses can keep their own focus alignment behavior for selected children. */
    protected open fun shouldScrollOnFocus(focused: View): Boolean = true

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect?): Int {
        // ScrollView normally jumps immediately when a descendant gains focus.
        // requestChildFocus below performs the same visibility check smoothly.
        return 0
    }

    override fun requestChildFocus(child: View?, focused: View?) {
        super.requestChildFocus(child, focused)
        if (focused != null && shouldScrollOnFocus(focused)) {
            post { scrollFocusedChildIntoView(focused) }
        }
    }

    override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean {
        val rect = Rect(rectangle)
        offsetDescendantRectToMyCoords(child, rect)
        val delta = super.computeScrollDeltaToGetChildRectOnScreen(rect)
        if (delta == 0) return false
        if (immediate) scrollBy(0, delta) else smoothScrollBy(0, delta)
        return true
    }

    fun scrollFocusedChildIntoView(focused: View) {
        if (!shouldScrollOnFocus(focused) || !isDescendant(focused)) return
        val rect = Rect(0, 0, focused.width, focused.height)
        offsetDescendantRectToMyCoords(focused, rect)
        val delta = super.computeScrollDeltaToGetChildRectOnScreen(rect)
        if (delta != 0) smoothScrollBy(0, delta)
    }

    private fun isDescendant(view: View): Boolean {
        var current: View? = view
        while (current != null && current !== this) {
            if (current.parent !is View) return false
            current = current.parent as View
        }
        return current === this
    }
}
