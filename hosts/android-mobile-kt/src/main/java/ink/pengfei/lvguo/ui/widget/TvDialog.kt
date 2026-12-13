package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.min

/** Shared application-styled confirmations and item actions. */
object TvDialog {
    @JvmStatic
    fun confirm(host: Activity, title: String, message: String?, action: String, accept: Runnable): Dialog {
        val d = Dialog(host)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = Ui.column(host)
        Ui.padding(panel, 28f, 24f, 28f, 24f)
        panel.background = Ui.roundStroke(host, Ui.SURFACE, 16f, Ui.SEPARATOR, 1f)
        panel.addView(Ui.text(host, title, 22f, Ui.TEXT, true), Ui.lp(-1, -2))
        if (!message.isNullOrEmpty()) {
            val body = Ui.text(host, message, 15f, Ui.TEXT_2, false)
            val lp = Ui.lp(-1, -2)
            lp.topMargin = Ui.dp(host, 14f)
            panel.addView(body, lp)
        }
        val actions = Ui.row(host)
        actions.gravity = Gravity.RIGHT
        val ap = Ui.lp(-1, -2)
        ap.topMargin = Ui.dp(host, 24f)
        panel.addView(actions, ap)
        val cancel = Ui.action(host, "取消", -1, false)
        cancel.setOnClickListener { d.dismiss() }
        actions.addView(cancel, Ui.lp(-2, Ui.dp(host, 46f)))
        val ok = Ui.action(host, action, -1, false)
        ok.setOnClickListener { d.dismiss(); accept.run() }
        val op = Ui.lp(-2, Ui.dp(host, 46f))
        op.leftMargin = Ui.dp(host, 18f)
        actions.addView(ok, op)
        d.setContentView(panel)
        Ui.popIn(panel)
        d.setCanceledOnTouchOutside(false)
        Ui.closeOnBack(d)
        d.show()
        val w = d.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(min(Ui.dp(host, 520f), host.resources.displayMetrics.widthPixels - Ui.dp(host, 40f)), -2)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.55f)
        }
        cancel.requestFocus()
        return d
    }

    /**
     * 二级选择弹窗：列出所有选项，当前值打勾、焦点落在当前值上；选完回调 pick(index)。
     * 无论选择还是返回关闭，都会把焦点还给 returnFocus（打开它的那一行），不会乱跳。
     */
    fun interface Pick {
        fun pick(index: Int)
    }

    @JvmStatic
    fun choose(host: Activity, title: String, hint: String?, options: Array<String>, selected: Int, returnFocus: View?, pick: Pick): Dialog {
        val d = Dialog(host)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = Ui.column(host)
        Ui.padding(panel, 24f, 22f, 24f, 18f)
        panel.background = Ui.roundStroke(host, Ui.SURFACE, 18f, Ui.SEPARATOR, 1f)
        panel.addView(Ui.text(host, title, 21f, Ui.TEXT, true), Ui.lp(-1, -2))
        if (!hint.isNullOrEmpty()) {
            val h = Ui.text(host, hint, 13f, Ui.TEXT_3, false)
            val hl = Ui.lp(-1, -2)
            hl.topMargin = Ui.dp(host, 6f)
            panel.addView(h, hl)
        }
        val scroll = FocusScrollView(host)
        scroll.isVerticalScrollBarEnabled = false
        val list = Ui.column(host)
        Ui.padding(list, 0f, 14f, 0f, 4f)
        scroll.addView(list)
        val selectedOption = booleanArrayOf(false)
        var focus: View? = null
        for (n in options.indices) {
            val idx = n
            val on = n == selected
            val row = Ui.row(host)
            row.gravity = Gravity.CENTER_VERTICAL
            row.isFocusable = true
            Ui.padding(row, 18f, 0f, 14f, 0f)
            val label = Ui.text(host, options[n], 17f, Ui.TEXT, on)
            row.addView(label, Ui.lp(0, -2, 1f))
            val check = IconView(host, IconView.CHECK, 18)
            check.visibility = if (on) View.VISIBLE else View.INVISIBLE
            row.addView(check, Ui.lp(Ui.dp(host, 18f), Ui.dp(host, 18f)))
            val paint = Runnable {
                val f = row.hasFocus()
                row.background = if (f) Ui.round(host, Ui.FOCUS_FILL, 12f) else null
                val fg = if (f) Ui.ON_FOCUS else if (on) Ui.ACCENT_TEXT else Ui.TEXT
                label.setTextColor(fg)
                check.setColor(fg)
            }
            paint.run()
            row.setOnFocusChangeListener { _, _ -> paint.run() }
            row.setOnClickListener { selectedOption[0] = true; d.dismiss(); pick.pick(idx) }
            val lp = Ui.lp(-1, Ui.dp(host, 50f))
            lp.bottomMargin = Ui.dp(host, 4f)
            list.addView(row, lp)
            if (on || (focus == null && n == 0)) focus = row
        }
        val maxH = host.resources.displayMetrics.heightPixels - Ui.dp(host, 160f)
        panel.addView(scroll, Ui.lp(-1, min(maxH, Ui.dp(host, (14 + options.size * 54).toFloat()))))
        d.setContentView(panel)
        Ui.popIn(panel)
        d.setCanceledOnTouchOutside(true)
        Ui.closeOnBack(d)
        d.setOnDismissListener { if (!selectedOption[0] && returnFocus != null) returnFocus.post { returnFocus.requestFocus() } }
        d.show()
        val w = d.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(min(Ui.dp(host, 460f), host.resources.displayMetrics.widthPixels - Ui.dp(host, 40f)), -2)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.55f)
        }
        focus?.requestFocus()
        return d
    }
}
