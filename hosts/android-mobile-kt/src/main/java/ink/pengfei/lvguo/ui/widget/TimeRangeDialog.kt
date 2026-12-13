package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.Ui
import java.util.Locale
import kotlin.math.min

/**
 * 时间段选择：开始 / 结束两组「时:分」同屏调整。左右键在四栏间切换，上下键加减，
 * 数字键直接输入（输满自动跳到下一栏）。样式与 TimeDialog 一致。
 */
object TimeRangeDialog {
    fun interface Pick {
        fun pick(startMinute: Int, endMinute: Int)
    }

    @JvmStatic
    fun show(host: Activity, title: String, hint: String?, startInput: Int, endInput: Int, returnFocus: View?, pick: Pick): Dialog {
        val d = Dialog(host)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = Ui.column(host)
        Ui.padding(panel, 28f, 24f, 28f, 22f)
        panel.background = Ui.roundStroke(host, Ui.SURFACE, 18f, Ui.SEPARATOR, 1f)
        panel.addView(Ui.text(host, title, 21f, Ui.TEXT, true), Ui.lp(-1, -2))
        val hintView = Ui.text(host, hint, 13f, Ui.TEXT_3, false)
        val hl = Ui.lp(-1, -2)
        hl.topMargin = Ui.dp(host, 6f)
        panel.addView(hintView, hl)

        val start = ((startInput % 1440) + 1440) % 1440
        val end = ((endInput % 1440) + 1440) % 1440
        val v = intArrayOf(start / 60, start % 60, end / 60, end % 60)
        val typed = intArrayOf(-1, -1, -1, -1)
        val boxes = arrayOfNulls<TextView>(4)
        val arrows = Array(4) { arrayOfNulls<IconView>(2) }

        val row = Ui.row(host)
        row.gravity = Gravity.CENTER
        for (g in 0..1) {
            val group = Ui.column(host)
            group.gravity = Gravity.CENTER_HORIZONTAL
            val cap = Ui.text(host, if (g == 0) "开始" else "结束", 14f, Ui.TEXT_2, true)
            cap.gravity = Gravity.CENTER
            group.addView(cap, Ui.lp(-1, -2))
            val pair = Ui.row(host)
            pair.gravity = Gravity.CENTER
            for (k in 0..1) {
                val c = g * 2 + k
                if (k == 1) {
                    val colon = Ui.text(host, ":", 30f, Ui.TEXT_2, true)
                    colon.gravity = Gravity.CENTER
                    pair.addView(colon, Ui.lp(Ui.dp(host, 14f), -2))
                }
                val col = Ui.column(host)
                col.gravity = Gravity.CENTER_HORIZONTAL
                val up = IconView(host, IconView.CHEVRON_RIGHT, 18)
                up.rotation = -90f
                col.addView(up, Ui.lp(Ui.dp(host, 18f), Ui.dp(host, 18f)))
                val box = Ui.text(host, "", 32f, Ui.TEXT, true)
                box.gravity = Gravity.CENTER
                box.isFocusable = true
                box.setFontFeatureSettings("tnum")
                val bl = Ui.lp(Ui.dp(host, 64f), Ui.dp(host, 64f))
                bl.topMargin = Ui.dp(host, 4f)
                bl.bottomMargin = Ui.dp(host, 4f)
                col.addView(box, bl)
                val down = IconView(host, IconView.CHEVRON_RIGHT, 18)
                down.rotation = 90f
                col.addView(down, Ui.lp(Ui.dp(host, 18f), Ui.dp(host, 18f)))
                pair.addView(col, Ui.lp(-2, -2))
                boxes[c] = box
                arrows[c][0] = up
                arrows[c][1] = down
            }
            group.addView(pair, Ui.lp(-2, -2))
            row.addView(group, Ui.lp(-2, -2))
            if (g == 0) {
                val dash = Ui.text(host, "~", 30f, Ui.TEXT_2, true)
                dash.gravity = Gravity.CENTER
                val dl = Ui.lp(Ui.dp(host, 36f), -2)
                dl.topMargin = Ui.dp(host, 4f)
                row.addView(dash, dl)
            }
        }
        val rl = Ui.lp(-1, -2)
        rl.topMargin = Ui.dp(host, 18f)
        panel.addView(row, rl)

        val summary = Ui.text(host, "", 14f, Ui.TEXT_2, false)
        summary.gravity = Gravity.CENTER
        val sl = Ui.lp(-1, -2)
        sl.topMargin = Ui.dp(host, 10f)
        panel.addView(summary, sl)

        val paint = Runnable {
            for (c in 0..3) {
                val f = boxes[c]?.hasFocus() ?: false
                boxes[c]?.text = if (typed[c] >= 0) typed[c].toString() else String.format(Locale.US, "%02d", v[c])
                boxes[c]?.background = Ui.round(host, if (f) Ui.FOCUS_FILL else Ui.FILL, 14f)
                boxes[c]?.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT)
                val arrow = if (f) Ui.TEXT_2 else 0x00000000
                arrows[c][0]?.setColor(arrow)
                arrows[c][1]?.setColor(arrow)
            }
            val s = v[0] * 60 + v[1]
            val e = v[2] * 60 + v[3]
            if (s == e) {
                summary.text = "开始与结束时间不能相同"
            } else {
                val len = ((e - s) % 1440 + 1440) % 1440
                summary.text = (if (e < s) "次日结束 · " else "当日结束 · ") + "共 " +
                    (if (len / 60 > 0) "${len / 60} 小时" else "") +
                    (if (len % 60 > 0) (if (len / 60 > 0) " " else "") + "${len % 60} 分钟" else "")
            }
        }

        val actions = Ui.row(host)
        actions.gravity = Gravity.RIGHT
        val ap = Ui.lp(-1, -2)
        ap.topMargin = Ui.dp(host, 20f)
        panel.addView(actions, ap)
        val cancel = Ui.action(host, "取消", -1, false)
        cancel.setOnClickListener { d.dismiss() }
        actions.addView(cancel, Ui.lp(-2, Ui.dp(host, 46f)))
        val ok = Ui.action(host, "确定", -1, false)
        ok.setOnClickListener {
            val s = v[0] * 60 + v[1]
            val e = v[2] * 60 + v[3]
            if (s == e) { paint.run(); return@setOnClickListener }
            d.dismiss()
            pick.pick(s, e)
        }
        val op = Ui.lp(-2, Ui.dp(host, 46f))
        op.leftMargin = Ui.dp(host, 18f)
        actions.addView(ok, op)

        for (col in 0..3) {
            val c = col
            val maxValue = if (col % 2 == 0) 24 else 60
            boxes[c]?.setOnFocusChangeListener { _, _ -> typed[c] = -1; paint.run() }
            boxes[c]?.setOnKeyListener { _, code, e ->
                if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    val dir = if (code == KeyEvent.KEYCODE_DPAD_UP) 1 else -1
                    typed[c] = -1
                    if (c % 2 == 1 && e.repeatCount >= 3) {
                        val next = if (dir > 0) (v[c] / 5 + 1) * 5 else ((v[c] + 4) / 5 - 1) * 5
                        v[c] = ((next % 60) + 60) % 60
                    } else {
                        v[c] = ((v[c] + dir) % maxValue + maxValue) % maxValue
                    }
                    paint.run()
                    return@setOnKeyListener true
                }
                if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
                    val digit = code - KeyEvent.KEYCODE_0
                    val firstMax = if (c % 2 == 0) 2 else 5
                    if (typed[c] < 0) {
                        if (digit > firstMax) { v[c] = digit; typed[c] = -1; next(c, boxes, ok) }
                        else typed[c] = digit
                    } else {
                        v[c] = min(maxValue - 1, typed[c] * 10 + digit)
                        typed[c] = -1
                        next(c, boxes, ok)
                    }
                    paint.run()
                    return@setOnKeyListener true
                }
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                    if (typed[c] >= 0) { v[c] = typed[c]; typed[c] = -1; paint.run() }
                    next(c, boxes, ok)
                    return@setOnKeyListener true
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT && c < 3) { boxes[c + 1]?.requestFocus(); return@setOnKeyListener true }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT && c > 0) { boxes[c - 1]?.requestFocus(); return@setOnKeyListener true }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT && c == 0) return@setOnKeyListener true
                false
            }
        }
        paint.run()

        d.setContentView(panel)
        Ui.popIn(panel)
        d.setCanceledOnTouchOutside(false)
        Ui.closeOnBack(d)
        d.setOnDismissListener { if (returnFocus != null) returnFocus.post { returnFocus.requestFocus() } }
        d.show()
        val w = d.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(min(Ui.dp(host, 520f), host.resources.displayMetrics.widthPixels - Ui.dp(host, 40f)), -2)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.55f)
        }
        boxes[0]?.requestFocus()
        return d
    }

    private fun next(c: Int, boxes: Array<TextView?>, ok: View) {
        if (c < 3) boxes[c + 1]?.requestFocus() else ok.requestFocus()
    }
}
