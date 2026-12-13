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
 * 时间选择（任意时分，遥控器友好）：时 / 分两栏，上下键加减（按住时分钟每次跳 5），
 * 左右键切换栏；也可以直接按数字键，依次输入「2 3 3 0」即 23:30。样式与 TvDialog 一致。
 */
object TimeDialog {
    fun interface Pick {
        fun pick(minuteOfDay: Int)
    }

    @JvmStatic
    fun show(host: Activity, title: String, hint: String?, minuteOfDay: Int, returnFocus: View?, pick: Pick): Dialog {
        val d = Dialog(host)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = Ui.column(host)
        Ui.padding(panel, 28f, 24f, 28f, 22f)
        panel.background = Ui.roundStroke(host, Ui.SURFACE, 18f, Ui.SEPARATOR, 1f)
        panel.addView(Ui.text(host, title, 21f, Ui.TEXT, true), Ui.lp(-1, -2))
        val hintView = Ui.text(host, if (hint.isNullOrEmpty()) "点击时 / 分调整，或直接输入数字" else hint, 13f, Ui.TEXT_3, false)
        val hl = Ui.lp(-1, -2)
        hl.topMargin = Ui.dp(host, 6f)
        panel.addView(hintView, hl)

        val normalized = ((minuteOfDay % 1440) + 1440) % 1440
        val value = intArrayOf(normalized / 60, normalized % 60)
        val typed = intArrayOf(-1, -1)   // 正在用数字键输入的值（-1 = 没在输入）

        val row = Ui.row(host)
        row.gravity = Gravity.CENTER
        val boxes = arrayOfNulls<TextView>(2)
        val arrows = Array(2) { arrayOfNulls<IconView>(2) }
        for (col in 0..1) {
            if (col == 1) {
                val colon = Ui.text(host, ":", 44f, Ui.TEXT_2, true)
                colon.gravity = Gravity.CENTER
                val cl = Ui.lp(Ui.dp(host, 40f), -2)
                row.addView(colon, cl)
            }
            val column = Ui.column(host)
            column.gravity = Gravity.CENTER_HORIZONTAL
            val up = IconView(host, IconView.CHEVRON_RIGHT, 20)
            up.rotation = -90f
            column.addView(up, Ui.lp(Ui.dp(host, 20f), Ui.dp(host, 20f)))
            val box = Ui.text(host, "", 44f, Ui.TEXT, true)
            box.gravity = Gravity.CENTER
            box.isFocusable = true
            box.setFontFeatureSettings("tnum")
            val bl = Ui.lp(Ui.dp(host, 116f), Ui.dp(host, 84f))
            bl.topMargin = Ui.dp(host, 6f)
            bl.bottomMargin = Ui.dp(host, 6f)
            column.addView(box, bl)
            val down = IconView(host, IconView.CHEVRON_RIGHT, 20)
            down.rotation = 90f
            column.addView(down, Ui.lp(Ui.dp(host, 20f), Ui.dp(host, 20f)))
            row.addView(column, Ui.lp(-2, -2))
            boxes[col] = box
            arrows[col][0] = up
            arrows[col][1] = down
        }
        val rl = Ui.lp(-1, -2)
        rl.topMargin = Ui.dp(host, 20f)
        panel.addView(row, rl)

        val paint = Runnable {
            for (c in 0..1) {
                val f = boxes[c]?.hasFocus() ?: false
                val text = if (typed[c] >= 0) typed[c].toString() else String.format(Locale.US, "%02d", value[c])
                boxes[c]?.text = text
                boxes[c]?.background = Ui.round(host, if (f) Ui.FOCUS_FILL else Ui.FILL, 16f)
                boxes[c]?.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT)
                val arrow = if (f) Ui.TEXT_2 else 0x00000000
                arrows[c][0]?.setColor(arrow)
                arrows[c][1]?.setColor(arrow)
            }
        }

        // 底部按钮
        val actions = Ui.row(host)
        actions.gravity = Gravity.RIGHT
        val ap = Ui.lp(-1, -2)
        ap.topMargin = Ui.dp(host, 24f)
        panel.addView(actions, ap)
        val cancel = Ui.action(host, "取消", -1, false)
        cancel.setOnClickListener { d.dismiss() }
        actions.addView(cancel, Ui.lp(-2, Ui.dp(host, 46f)))
        val ok = Ui.action(host, "确定", -1, false)
        ok.setOnClickListener { d.dismiss(); pick.pick(value[0] * 60 + value[1]) }
        val op = Ui.lp(-2, Ui.dp(host, 46f))
        op.leftMargin = Ui.dp(host, 18f)
        actions.addView(ok, op)

        for (col in 0..1) {
            val c = col
            val maxValue = if (col == 0) 24 else 60
            boxes[c]?.setOnFocusChangeListener { _, _ -> typed[c] = -1; paint.run() }
            boxes[c]?.setOnKeyListener { _, code, e ->
                if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    val dir = if (code == KeyEvent.KEYCODE_DPAD_UP) 1 else -1
                    typed[c] = -1
                    if (c == 1 && e.repeatCount >= 3) {
                        val next = if (dir > 0) (value[1] / 5 + 1) * 5 else ((value[1] + 4) / 5 - 1) * 5
                        value[1] = ((next % 60) + 60) % 60
                    } else {
                        value[c] = ((value[c] + dir) % maxValue + maxValue) % maxValue
                    }
                    paint.run()
                    return@setOnKeyListener true
                }
                if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
                    val digit = code - KeyEvent.KEYCODE_0
                    val firstMax = if (c == 0) 2 else 5
                    if (typed[c] < 0) {
                        if (digit > firstMax) {
                            value[c] = digit
                            typed[c] = -1
                            advance(c, boxes, ok)
                        } else {
                            typed[c] = digit
                        }
                    } else {
                        value[c] = min(maxValue - 1, typed[c] * 10 + digit)
                        typed[c] = -1
                        advance(c, boxes, ok)
                    }
                    paint.run()
                    return@setOnKeyListener true
                }
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                    if (typed[c] >= 0) { value[c] = typed[c]; typed[c] = -1; paint.run() }
                    advance(c, boxes, ok)
                    return@setOnKeyListener true
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT && c == 0) { boxes[1]?.requestFocus(); return@setOnKeyListener true }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT && c == 1) { boxes[0]?.requestFocus(); return@setOnKeyListener true }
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
            w.setLayout(min(Ui.dp(host, 440f), host.resources.displayMetrics.widthPixels - Ui.dp(host, 40f)), -2)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.55f)
        }
        boxes[0]?.requestFocus()
        return d
    }

    /** 时栏输完跳到分栏，分栏输完落到「确定」。 */
    private fun advance(col: Int, boxes: Array<TextView?>, ok: View) {
        if (col == 0) boxes[1]?.requestFocus() else ok.requestFocus()
    }
}
