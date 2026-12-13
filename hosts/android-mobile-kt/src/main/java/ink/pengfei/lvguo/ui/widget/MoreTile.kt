package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.ui.Ui

/**
 * 横向行末尾的「查看全部」：和海报同尺寸。
 * 封面位置是后面几部剧的 2×2 拼图（压暗），中间写「+N」——一眼就知道后面还有多少；
 * 「查看全部」写在拼图中间，下方没有标题，和其它封面顶部对齐。焦点样式与海报一致（主题色描边，不放大）。
 */
class MoreTile(
    c: Context, wDp: Int, hDp: Int, covers: List<String>?, remaining: Int, open: Runnable
) : LinearLayout(c) {
    init {
        orientation = VERTICAL
        isFocusable = true
        isFocusableInTouchMode = false
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(Color.TRANSPARENT)
        if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false)
        setPadding(Ui.dp(c, 2f), Ui.dp(c, 2f), Ui.dp(c, 2f), Ui.dp(c, 2f))
        val w = Ui.dp(c, wDp.toFloat())
        val h = Ui.dp(c, hDp.toFloat())
        val gap = Ui.dp(c, 2f)

        val frame = RoundFrame(c, 12f)
        frame.background = Ui.round(c, Ui.SURFACE, 12f)
        // 2×2 拼图
        val cw = (w - gap) / 2
        val ch = (h - gap) / 2
        var i = 0
        while (i < 4 && covers != null && i < covers.size) {
            val iv = ImageView(c)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.setBackgroundColor(Ui.SURFACE_2)
            val lp = FrameLayout.LayoutParams(cw, ch)
            lp.leftMargin = (i % 2) * (cw + gap)
            lp.topMargin = (i / 2) * (ch + gap)
            frame.addView(iv, lp)
            val url = covers[i]
            if (url != null && url.startsWith("http")) ImageLoader.load(url, iv, cw, ch)
            i++
        }
        val dim = View(c)
        dim.setBackgroundColor(0x99000000.toInt())
        frame.addView(dim, FrameLayout.LayoutParams(-1, -1))
        val center = LinearLayout(c)
        center.orientation = VERTICAL
        center.gravity = Gravity.CENTER
        val big = Ui.text(c, if (remaining > 0) "+$remaining" else "›", (if (remaining > 99) 24 else 28).toFloat(), 0xFFFFFFFF.toInt(), true)
        big.gravity = Gravity.CENTER
        center.addView(big, LayoutParams(-2, -2))
        val unit = Ui.text(c, "查看全部", 13f, 0xE6FFFFFF.toInt(), true)
        val ul = LayoutParams(-2, -2)
        ul.topMargin = Ui.dp(c, 4f)
        center.addView(unit, ul)
        frame.addView(center, FrameLayout.LayoutParams(-1, -1))
        addView(frame, LayoutParams(w, h))

        setOnFocusChangeListener { _, has ->
            frame.setRing(has, Ui.FOCUS_RING, 3f)
            dim.setBackgroundColor((if (has) 0x80000000 else 0x99000000).toInt())
        }
        setOnClickListener { open.run() }
    }
}
