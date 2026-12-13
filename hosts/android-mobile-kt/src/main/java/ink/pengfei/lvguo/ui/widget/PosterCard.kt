package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.R
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.RootActivity
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.min

/**
 * 竖版短剧封面卡（约 2:3）。聚焦时保持原尺寸，用珊瑚描边和标题提亮提示焦点。
 *
 * 只负责展示与聚焦反馈；封面加载延后到"进入视窗"时才触发（见 onActiveChanged）。
 */
open class PosterCard : LinearLayout, HScrollRow.Visible {
    fun interface OnHighlighted {
        fun onHighlighted()
    }

    // 属性自动生成 get/set，Kotlin 侧（HScrollRow）与 Java 侧（setOnFocused/setOnHighlighted）都能用
    var onHighlighted: OnHighlighted? = null
    var onFocused: Runnable? = null
    private var subtitleView: TextView? = null

    fun setBadge(badge: String?) {
        if (badge.isNullOrEmpty()) {
            badgeView.visibility = GONE
        } else {
            badgeView.text = badge
            badgeView.visibility = VISIBLE
            badgeView.setTextColor(0xFFFFFFFF.toInt())
        }
    }

    fun setSubtitle(subtitle: String?) {
        var sv = subtitleView
        if (sv == null) {
            sv = Ui.ellipsis(context, "", 12f, Ui.TEXT_3, 1)
            val lp = LayoutParams(cardW, -2)
            lp.topMargin = Ui.dp(context, 5f)
            addView(sv, lp)
            subtitleView = sv
        }
        sv.text = subtitle ?: ""
        sv.visibility = if (subtitle.isNullOrEmpty()) GONE else VISIBLE
    }

    private val cover: ImageView
    private val title: TextView
    private val badgeView: TextView
    private val missingCover: TextView
    private val frame: FrameLayout
    private val cardW: Int
    private val cardH: Int
    private var url: String? = null
    private var seriesIdValue: String? = null
    private var loaded = false

    val seriesId: String?
        get() = seriesIdValue

    companion object {
        private var masked: PosterCard? = null

        /** 返回键先关掉正在显示的蒙层（由 RootActivity 调用）。 */
        @JvmStatic
        fun dismissActive(): Boolean {
            if (masked == null) return false
            masked!!.hideAction(true)
            return true
        }

        private fun chainFocus(v: View, extra: View.OnFocusChangeListener) {
            val own = v.onFocusChangeListener
            v.setOnFocusChangeListener { x, has ->
                own?.onFocusChange(x, has)
                extra.onFocusChange(x, has)
            }
        }

        /** 蒙层上的按钮（图标 + 文字居中）：聚焦=实心色块 + 粗体；未聚焦=透明底 + 半透明白描边。 */
        private fun maskButton(c: Context, text: String, icon: Int, fill: Int, ink: Int): View {
            val b = LinearLayout(c)
            b.orientation = HORIZONTAL
            b.gravity = Gravity.CENTER
            b.isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 26) b.setDefaultFocusHighlightEnabled(false)
            val iv = IconView(c, icon, 15)
            b.addView(iv, LayoutParams(Ui.dp(c, 15f), Ui.dp(c, 15f)))
            val t = Ui.text(c, text, 14f, 0xFFFFFFFF.toInt(), true)
            t.isSingleLine = true
            val tl = LayoutParams(-2, -2)
            tl.leftMargin = Ui.dp(c, 5f)
            b.addView(t, tl)
            val paint = Runnable {
                val f = b.isFocused
                b.background = if (f) Ui.round(c, fill, 19f)
                else Ui.roundStroke(c, 0x33FFFFFF.toInt(), 19f, 0x66FFFFFF.toInt(), 1f)
                val color = if (f) ink else 0xFFFFFFFF.toInt()
                t.setTextColor(color)
                iv.setColor(color)
                t.typeface = Typeface.defaultFromStyle(if (f) Typeface.BOLD else Typeface.NORMAL)
            }
            paint.run()
            b.setOnFocusChangeListener { _, _ -> paint.run() }
            return b
        }
    }

    constructor(c: Context, s: Series?, wDp: Int, hDp: Int) : super(c) {
        cardW = Ui.dp(c, wDp.toFloat())
        cardH = Ui.dp(c, hDp.toFloat())

        orientation = VERTICAL
        isFocusable = true
        isFocusableInTouchMode = false
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(Color.TRANSPARENT)
        if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false)
        setPadding(Ui.dp(c, 2f), Ui.dp(c, 2f), Ui.dp(c, 2f), Ui.dp(c, 2f))

        // ---- 封面容器
        frame = RoundFrame(c, 12f)
        frame.background = Ui.round(c, Ui.SURFACE, 12f)

        cover = ImageView(c)
        cover.scaleType = ImageView.ScaleType.CENTER_CROP
        frame.addView(cover, FrameLayout.LayoutParams(-1, -1))
        missingCover = Ui.text(c, "暂无封面", 15f, Ui.TEXT_4, false)
        missingCover.gravity = Gravity.CENTER
        frame.addView(missingCover, FrameLayout.LayoutParams(-1, -1))
        missingCover.visibility = GONE

        // 底部渐变，保证角标可读
        val scrim = View(c)
        scrim.background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0x99000000.toInt(), 0x00000000)
        )
        frame.addView(scrim, FrameLayout.LayoutParams(-1, Ui.dp(c, 48f), Gravity.BOTTOM))

        // 右下角：集数 / 榜单名次
        badgeView = Ui.text(c, "", 11f, 0xFFFFFFFF.toInt(), false)
        badgeView.background = Ui.pill(c, 0x8C000000.toInt())
        badgeView.setPadding(Ui.dp(c, 7f), Ui.dp(c, 3f), Ui.dp(c, 7f), Ui.dp(c, 3f))
        val bp = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.RIGHT)
        bp.setMargins(0, 0, Ui.dp(c, 7f), Ui.dp(c, 7f))
        frame.addView(badgeView, bp)
        badgeView.visibility = GONE

        addView(frame, LayoutParams(cardW, cardH))

        // ---- 标题
        title = Ui.ellipsis(c, s?.title ?: "", 14f, Ui.TEXT_2, 1)
        val tp = LayoutParams(cardW, Ui.dp(c, 24f))
        title.gravity = Gravity.CENTER_VERTICAL
        tp.topMargin = Ui.dp(c, 7f)
        title.setPadding(Ui.dp(c, 2f), 0, Ui.dp(c, 2f), 0)
        addView(title, tp)
        if (Ui.cardTitleLines > 1) setTitleLines(Ui.cardTitleLines)   // 全局「剧名行数」设置

        onFocusChangeListener = View.OnFocusChangeListener { _, has ->
            Ui.focus(frame)               // 卡片获得焦点时保持原尺寸
            title.setTextColor(if (has) Ui.TEXT else Ui.TEXT_2)
            title.typeface = Typeface.defaultFromStyle(if (has) Typeface.BOLD else Typeface.NORMAL)
            (frame as RoundFrame).setRing(has, Ui.FOCUS_RING, 3f)
            if (has) {
                ensureLoaded()
                if (context is RootActivity) (context as RootActivity).setCoverBackground(url)
                onFocused?.run()
                onHighlighted?.onHighlighted()
            }
        }

        if (s != null) bind(s)
    }

    fun bind(s: Series) {
        seriesIdValue = s.seriesId
        url = s.cover
        if (context is RootActivity) (context as RootActivity).seedCoverBackground(url)
        missingCover.visibility = if (url == null || !(url!!.startsWith("http://") || url!!.startsWith("https://"))) VISIBLE else GONE
        loaded = false
        cover.setTag(R.id.img_tag, null)
        cover.setImageDrawable(null)
        frame.background = Ui.round(context, Ui.SURFACE, 12f)

        var badge: String? = null
        if (s.rank > 0 && s.rank <= 99 && s.showRank) {
            badge = "TOP ${s.rank}"
        } else if (s.episodeCount > 0) {
            badge = "${s.episodeCount}集"
        }
        if (badge != null) {
            badgeView.text = badge
            badgeView.visibility = VISIBLE
            badgeView.setTextColor(if (s.showRank && s.rank <= 3) 0xFFFFD27A.toInt() else 0xFFFFFFFF.toInt())
        } else {
            badgeView.visibility = GONE
        }
        title.text = s.title ?: ""
    }

    private fun ensureLoaded() {
        if (loaded || url.isNullOrEmpty()) return
        loaded = true
        ImageLoader.load(url, cover, cardW, cardH)
    }

    override fun onActiveChanged(active: Boolean) {
        if (active) ensureLoaded()
        else if (loaded) {
            loaded = false
            cover.setTag(R.id.img_tag, null)
            cover.setImageDrawable(null)
        }
    }

    override fun onDetachedFromWindow() {
        onActiveChanged(false)
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------ 封面上的操作蒙层（移除单条历史 / 取消收藏）

    private var mask: FrameLayout? = null

    /**
     * 在封面上盖一层蒙层，竖排两个按钮「移除」「返回」，焦点先落在「移除」。
     * 聚焦的按钮是实心（移除=红底白字，返回=白底黑字），没聚焦的只是半透明描边，一眼看出选中的是哪个。
     * 上下键在两个按钮间切换；左右键 / 菜单键 / 返回键 = 取消。
     */
    fun showAction(label: String, action: Runnable) {
        if (masked != null && masked !== this) masked!!.hideAction(false)
        val c = context
        if (mask == null) {
            mask = FrameLayout(c)
            mask!!.setBackgroundColor(0xD9000000.toInt())
            frame.addView(mask, FrameLayout.LayoutParams(-1, -1))
        }
        mask!!.removeAllViews()
        val col = LinearLayout(c)
        col.orientation = VERTICAL
        col.gravity = Gravity.CENTER
        val remove = maskButton(c, label, IconView.TRASH, 0xFFFF453A.toInt(), 0xFFFFFFFF.toInt())
        val back = maskButton(c, "返回", IconView.BACK, 0xFFFFFFFF.toInt(), 0xFF111111.toInt())
        val bw = min(cardW - Ui.dp(c, 20f), Ui.dp(c, 96f))
        col.addView(remove, LayoutParams(bw, Ui.dp(c, 38f)))
        val bl = LayoutParams(bw, Ui.dp(c, 38f))
        bl.topMargin = Ui.dp(c, 12f)
        col.addView(back, bl)
        mask!!.addView(col, FrameLayout.LayoutParams(-1, -1))
        mask!!.visibility = VISIBLE
        mask!!.alpha = 0f
        mask!!.animate().alpha(1f).setDuration(140).start()
        remove.setOnClickListener {
            hideAction(false)
            requestFocus()
            action.run()
        }
        back.setOnClickListener { hideAction(true) }
        remove.id = View.generateViewId()
        back.id = View.generateViewId()
        remove.nextFocusDownId = back.id
        remove.nextFocusUpId = remove.id
        back.nextFocusUpId = remove.id
        back.nextFocusDownId = back.id
        val keys = View.OnKeyListener { _, code, e ->
            if (e.action != KeyEvent.ACTION_DOWN) return@OnKeyListener false
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MENU -> {
                    hideAction(true)
                    return@OnKeyListener true
                }
            }
            false
        }
        remove.setOnKeyListener(keys)
        back.setOnKeyListener(keys)
        // 焦点离开两个按钮（比如被别的界面抢走）就收起蒙层
        val lost = View.OnFocusChangeListener { _, has ->
            if (has) return@OnFocusChangeListener
            post {
                if (mask != null && mask!!.visibility == VISIBLE && !remove.hasFocus() && !back.hasFocus()) hideAction(false)
            }
        }
        chainFocus(remove, lost)
        chainFocus(back, lost)
        masked = this
        remove.requestFocus()
    }

    fun hideAction(refocus: Boolean) {
        if (masked === this) masked = null
        if (mask == null || mask!!.visibility != VISIBLE) return
        mask!!.visibility = GONE
        if (refocus) requestFocus()
    }

    /** 历史 / 收藏卡片：长按确定或菜单键弹出「移除」蒙层。 */
    fun enableRemove(label: String, remove: Runnable) {
        setOnLongClickListener {
            showAction(label, remove)
            true
        }
        setOnKeyListener { _, code, e ->
            if (code == KeyEvent.KEYCODE_MENU && e.action == KeyEvent.ACTION_DOWN) {
                showAction(label, remove)
                return@setOnKeyListener true
            }
            false
        }
    }

    /** 让外部（如横向行）能精确控制何时解码 */
    fun forceLoad() {
        ensureLoaded()
    }

    private var titleHeightPx = -1

    /** 标题最多显示几行；多行时顶对齐，高度按实际行高计算，避免最后一行被裁。 */
    fun setTitleLines(lines: Int) {
        if (lines <= 1) return
        title.isSingleLine = false
        title.maxLines = lines
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        title.gravity = Gravity.TOP or Gravity.START
        val lp = title.layoutParams
        if (lp != null) {
            titleHeightPx = title.lineHeight * lines + Ui.dp(context, 6f)
            lp.height = titleHeightPx
            title.layoutParams = lp
        }
    }
}
