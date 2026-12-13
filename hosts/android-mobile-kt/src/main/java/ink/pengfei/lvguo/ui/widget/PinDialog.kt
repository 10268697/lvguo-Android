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
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.min

/**
 * 数字密码输入框（遥控器友好）：方向键在屏幕小键盘上选择，也可以直接按遥控器数字键。
 * 样式与 TvDialog 一致。输入满 maxLen 位或按「确定」时回调。
 */
object PinDialog {
    fun interface Done {
        fun done(pin: String)
    }

    @JvmStatic
    fun show(host: Activity, title: String, hint: String?, minLen: Int, maxLen: Int, returnFocus: View?, done: Done): Dialog {
        val d = Dialog(host)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = Ui.column(host)
        Ui.padding(panel, 28f, 24f, 28f, 22f)
        panel.background = Ui.roundStroke(host, Ui.SURFACE, 18f, Ui.SEPARATOR, 1f)
        panel.addView(Ui.text(host, title, 21f, Ui.TEXT, true), Ui.lp(-1, -2))
        val hintView = Ui.text(host, hint ?: "", 13f, Ui.TEXT_3, false)
        val hl = Ui.lp(-1, -2)
        hl.topMargin = Ui.dp(host, 6f)
        panel.addView(hintView, hl)

        // 输入位：已输入显示圆点
        val value = StringBuilder()
        val dots = Ui.row(host)
        dots.gravity = Gravity.CENTER
        val slots = arrayOfNulls<TextView>(maxLen)
        for (i in 0 until maxLen) {
            val s = Ui.text(host, "", 22f, Ui.TEXT, true)
            s.gravity = Gravity.CENTER
            val sl = Ui.lp(Ui.dp(host, 40f), Ui.dp(host, 48f))
            if (i > 0) sl.leftMargin = Ui.dp(host, 10f)
            dots.addView(s, sl)
            slots[i] = s
        }
        val dl = Ui.lp(-1, -2)
        dl.topMargin = Ui.dp(host, 18f)
        panel.addView(dots, dl)

        val paintSlots = Runnable {
            for (i in slots.indices) {
                val filled = i < value.length
                val optional = i >= minLen
                slots[i]?.setText(if (filled) "●" else "")
                slots[i]?.background = Ui.roundStroke(
                    host, Ui.FILL, 10f,
                    if (filled) Ui.PRIMARY else if (optional) 0x00000000 else Ui.SEPARATOR, 1f
                )
            }
        }
        paintSlots.run()

        val submit = Runnable {
            if (value.length < minLen) {
                hintView.text = "至少输入 $minLen 位数字"
                return@Runnable
            }
            d.dismiss()
            done.done(value.toString())
        }

        // 小键盘：1-9、删除、0、确定
        val pad = GridLayout(host)
        pad.columnCount = 3
        val keys = arrayOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "删除", "0", "确定")
        var first: View? = null
        for (k in keys) {
            val key = k
            val b = Ui.text(host, k, (if (k.length > 1) 16 else 22).toFloat(), Ui.TEXT, k.length == 1)
            b.gravity = Gravity.CENTER
            b.isFocusable = true
            val paint = Runnable {
                val f = b.hasFocus()
                b.background = Ui.round(host, if (f) Ui.FOCUS_FILL else Ui.FILL, 12f)
                b.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT)
            }
            paint.run()
            b.setOnFocusChangeListener { _, _ -> paint.run() }
            b.setOnClickListener {
                when {
                    key == "删除" -> {
                        if (value.isNotEmpty()) value.setLength(value.length - 1)
                        paintSlots.run()
                    }
                    key == "确定" -> submit.run()
                    value.length < maxLen -> {
                        value.append(key)
                        paintSlots.run()
                        if (value.length == maxLen) submit.run()
                    }
                }
            }
            val gl = GridLayout.LayoutParams()
            gl.width = Ui.dp(host, 96f)
            gl.height = Ui.dp(host, 52f)
            val m = Ui.dp(host, 5f)
            gl.setMargins(m, m, m, m)
            pad.addView(b, gl)
            if (first == null) first = b
        }
        val pl = Ui.lp(-2, -2)
        pl.topMargin = Ui.dp(host, 18f)
        pl.gravity = Gravity.CENTER_HORIZONTAL
        panel.addView(pad, pl)

        // 遥控器数字键 / 删除键直接输入；部分遥控器的返回键发的是 ESC / 手柄 B，一并当返回处理
        d.setOnKeyListener { _, code, e ->
            if (code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BUTTON_B) {
                if (e.action == KeyEvent.ACTION_UP) d.dismiss()
                return@setOnKeyListener true
            }
            if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
                if (value.length < maxLen) {
                    value.append(('0'.code + code - KeyEvent.KEYCODE_0).toChar())
                    paintSlots.run()
                    if (value.length == maxLen) submit.run()
                }
                return@setOnKeyListener true
            }
            if (code == KeyEvent.KEYCODE_DEL) {
                if (value.isNotEmpty()) value.setLength(value.length - 1)
                paintSlots.run()
                return@setOnKeyListener true
            }
            false
        }

        d.setContentView(panel)
        Ui.popIn(panel)
        d.setCanceledOnTouchOutside(false)
        d.setOnDismissListener { if (returnFocus != null) returnFocus.post { returnFocus.requestFocus() } }
        d.show()
        val w = d.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(min(Ui.dp(host, 440f), host.resources.displayMetrics.widthPixels - Ui.dp(host, 40f)), -2)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.55f)
        }
        first?.requestFocus()
        return d
    }
}
