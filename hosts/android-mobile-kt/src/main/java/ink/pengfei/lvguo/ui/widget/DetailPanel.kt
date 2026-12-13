package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.min

/**
 * 设置的二级面板：不是光秃秃的一个按钮，而是「是什么 → 有哪些信息 → 能做什么」。
 * 顶部头像（或图标）+ 标题 + 副标题，中间几行「名称 · 数值」，底部一个整宽操作按钮（可标为危险操作）。
 */
object DetailPanel {
    class Spec {
        var avatarUrl: String? = null
        var letter: String? = null
        var title: String? = null
        var subtitle: String? = null
        var action: String? = null
        var icon = -1
        var danger = false
        var onAction: Runnable? = null
        val facts = ArrayList<Array<String>>()

        fun avatar(url: String?, fallbackLetter: String?): Spec {
            avatarUrl = url
            letter = fallbackLetter
            return this
        }

        fun icon(iconType: Int): Spec {
            icon = iconType
            return this
        }

        fun title(t: String?): Spec {
            title = t
            return this
        }

        fun subtitle(s: String?): Spec {
            subtitle = s
            return this
        }

        fun fact(label: String, value: String): Spec {
            facts.add(arrayOf(label, value))
            return this
        }

        fun action(label: String, isDanger: Boolean, run: Runnable?): Spec {
            action = label
            danger = isDanger
            onAction = run
            return this
        }
    }

    @JvmStatic
    fun show(host: Activity, s: Spec, returnFocus: View?): Dialog {
        val d = Dialog(host)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = Ui.column(host)
        panel.gravity = Gravity.CENTER_HORIZONTAL
        Ui.padding(panel, 32f, 32f, 32f, 26f)
        panel.background = Ui.roundStroke(host, Ui.SURFACE, 22f, Ui.SEPARATOR, 1f)

        // 头部：头像（真实头像，加载失败显示首字）或图标
        val size = Ui.dp(host, 76f)
        val badge = RoundFrame(host, if (s.avatarUrl != null || s.letter != null) 38f else 22f)
        badge.background = Ui.round(host, if (s.avatarUrl != null || s.letter != null) Ui.PRIMARY_DIM else Ui.TINT_PRIMARY, 38f)
        if (s.icon >= 0) {
            val ic = IconView(host, s.icon, 34)
            ic.setColor(Ui.ACCENT_TEXT)
            badge.addView(ic, FrameLayout.LayoutParams(Ui.dp(host, 34f), Ui.dp(host, 34f), Gravity.CENTER))
        } else {
            val letter = Ui.text(host, s.letter ?: "", 30f, 0xFFFFFFFF.toInt(), true)
            letter.gravity = Gravity.CENTER
            badge.addView(letter, FrameLayout.LayoutParams(-1, -1))
            if (s.avatarUrl != null && s.avatarUrl!!.startsWith("http")) {
                val img = ImageView(host)
                img.scaleType = ImageView.ScaleType.CENTER_CROP
                badge.addView(img, FrameLayout.LayoutParams(-1, -1))
                ImageLoader.load(s.avatarUrl, img, size * 2, size * 2)
            }
        }
        panel.addView(badge, Ui.lp(size, size))

        val title = Ui.text(host, s.title ?: "", 24f, Ui.TEXT, true)
        title.gravity = Gravity.CENTER
        title.isSingleLine = true
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        val tl = Ui.lp(-1, -2)
        tl.topMargin = Ui.dp(host, 16f)
        panel.addView(title, tl)
        if (!s.subtitle.isNullOrEmpty()) {
            val sub = Ui.text(host, s.subtitle!!, 14f, Ui.TEXT_3, false)
            sub.gravity = Gravity.CENTER
            val sl = Ui.lp(-1, -2)
            sl.topMargin = Ui.dp(host, 6f)
            panel.addView(sub, sl)
        }

        // 信息行：浅底圆角块，左名右值，行间极淡分割线
        if (s.facts.isNotEmpty()) {
            val box = Ui.column(host)
            box.background = Ui.round(host, Ui.FILL_2, 14f)
            Ui.padding(box, 18f, 4f, 18f, 4f)
            for (i in s.facts.indices) {
                if (i > 0) {
                    val sep = View(host)
                    sep.setBackgroundColor(Ui.alpha(Ui.TEXT, 0x12))
                    box.addView(sep, Ui.lp(-1, 1))
                }
                val row = Ui.row(host)
                row.gravity = Gravity.CENTER_VERTICAL
                row.addView(Ui.text(host, s.facts[i][0], 15f, Ui.TEXT_2, false), Ui.lp(0, -2, 1f))
                row.addView(Ui.text(host, s.facts[i][1], 15f, Ui.TEXT, true), Ui.lp(-2, -2))
                box.addView(row, Ui.lp(-1, Ui.dp(host, 46f)))
            }
            val bl = Ui.lp(-1, -2)
            bl.topMargin = Ui.dp(host, 22f)
            panel.addView(box, bl)
        }

        // 操作：整宽按钮；危险操作聚焦时是红底白字
        val act = Ui.text(host, s.action ?: "关闭", 16f, if (s.danger) 0xFFFF453A.toInt() else Ui.TEXT, true)
        act.gravity = Gravity.CENTER
        act.isFocusable = true
        val paint = Runnable {
            val f = act.isFocused
            val fill = if (f) (if (s.danger) 0xFFFF453A.toInt() else Ui.FOCUS_FILL) else Ui.FILL_2
            act.background = Ui.round(host, fill, 14f)
            act.setTextColor(if (f) (if (s.danger) 0xFFFFFFFF.toInt() else Ui.ON_FOCUS) else (if (s.danger) 0xFFFF453A.toInt() else Ui.TEXT))
        }
        paint.run()
        act.setOnFocusChangeListener { _, _ -> paint.run() }
        act.setOnClickListener {
            d.dismiss()
            s.onAction?.run()
        }
        val al = Ui.lp(-1, Ui.dp(host, 50f))
        al.topMargin = Ui.dp(host, 22f)
        panel.addView(act, al)

        d.setContentView(panel)
        Ui.popIn(panel)
        Ui.closeOnBack(d)
        d.setOnDismissListener { returnFocus?.post { returnFocus.requestFocus() } }
        d.show()
        val w: Window? = d.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(
                min(Ui.dp(host, 440f), host.resources.displayMetrics.widthPixels - Ui.dp(host, 40f)),
                -2
            )
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(.55f)
        }
        act.requestFocus()
        return d
    }
}
