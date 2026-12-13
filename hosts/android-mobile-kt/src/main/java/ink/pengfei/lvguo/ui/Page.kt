package ink.pengfei.lvguo.ui

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ScrollView

/**
 * 页面基类。所有页面共享同一个 Activity，切换只是显隐，
 * 目的是：① 返回时列表位置/焦点/已解码封面都还在（TV 上反复重建列表非常卡）；
 * ② 避免 Activity 转场动画和硬件层重建。
 */
abstract class Page {
    @JvmField protected var host: RootActivity? = null
    @JvmField protected var ctx: Context? = null
    @JvmField @Volatile var root: View? = null

    fun attach(h: RootActivity) {
        host = h
        ctx = h
        val built = build()
        root = built
        if (this !is ink.pengfei.lvguo.ui.page.DetailPage && this !is ink.pengfei.lvguo.ui.page.FeedPage) {
            built.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    protected abstract fun build(): View

    /** 首次显示 / 每次切回时调用 */
    open fun onShow() {}

    open fun onHide() {}

    /** 返回键：true 表示已消费 */
    open fun onBack(): Boolean = false

    /** 让页面把焦点放到"第一个该看的东西"上 */
    open fun focusFirst() {}

    /** 让最左侧元素按 LEFT 时回到导航栏的当前项 */
    open fun bindNav(navViewId: Int) {}

    open fun rememberScroll(): Runnable {
        val positions = java.util.IdentityHashMap<View, IntArray>()
        remember(root!!, positions)
        return Runnable {
            for (e in positions.entries) e.key.scrollTo(e.value[0], e.value[1])
        }
    }

    private fun remember(view: View, positions: MutableMap<View, IntArray>) {
        if (view is ScrollView || view is HorizontalScrollView) {
            positions[view] = intArrayOf(view.scrollX, view.scrollY)
        }
        if (view is ViewGroup) {
            for (n in 0 until view.childCount) remember(view.getChildAt(n), positions)
        }
    }

    open fun returnToTop(): Boolean {
        val scroll = findScrolled(root!!) ?: return false
        focusFirst()
        scroll.post { scroll.smoothScrollTo(0, 0) }
        return true
    }

    private fun findScrolled(view: View): ScrollView? {
        if (view is ScrollView && view.scrollY > 0) return view
        if (view is ViewGroup) {
            for (n in 0 until view.childCount) {
                val found = findScrolled(view.getChildAt(n))
                if (found != null) return found
            }
        }
        return null
    }
}
