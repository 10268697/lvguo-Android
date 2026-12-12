package ink.pengfei.lvguo.update

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.ui.Ui

/** 更新相关弹窗：标题 + 说明 + 可选进度条 + 若干按钮。样式与 TvDialog 一致。 */
internal class UpdateDialog {
    class Btn(@JvmField val label: String, @JvmField val primary: Boolean, @JvmField val run: Runnable?)

    @JvmField val dialog: Dialog
    private var body: TextView? = null
    private var fill: View? = null
    private var rest: View? = null

    constructor(host: Activity, title: String, message: String?, progress: Boolean, onClose: Runnable?, vararg btns: Btn) {
        dialog = Dialog(host)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = Ui.column(host)
        Ui.padding(panel, 28f, 24f, 28f, 24f)
        panel.setBackground(Ui.roundStroke(host, Ui.SURFACE, 16f, Ui.SEPARATOR, 1f))
        panel.addView(Ui.text(host, title, 22f, Ui.TEXT, true), Ui.lp(-1, -2))

        body = Ui.text(host, message ?: "", 15f, Ui.TEXT_2, false)
        body!!.maxLines = if (progress) 2 else 9
        body!!.ellipsize = android.text.TextUtils.TruncateAt.END
        val bl = Ui.lp(-1, -2)
        bl.topMargin = Ui.dp(host, 14f)
        panel.addView(body, bl)

        if (progress) {
            // 用权重分配宽度：不依赖测量时机，任何时候刷新都对
            val track = LinearLayout(host)
            track.orientation = LinearLayout.HORIZONTAL
            track.setBackground(Ui.round(host, Ui.FILL, 4f))
            fill = View(host)
            fill!!.setBackground(Ui.round(host, Ui.PRIMARY, 4f))
            rest = View(host)
            track.addView(fill, LinearLayout.LayoutParams(0, -1, 0f))
            track.addView(rest, LinearLayout.LayoutParams(0, -1, 1f))
            val tl = Ui.lp(-1, Ui.dp(host, 8f))
            tl.topMargin = Ui.dp(host, 18f)
            panel.addView(track, tl)
        }

        val actions = Ui.row(host)
        actions.gravity = Gravity.RIGHT
        val ap = Ui.lp(-1, -2)
        ap.topMargin = Ui.dp(host, 24f)
        panel.addView(actions, ap)
        var focus: TextView? = null
        for (i in btns.indices) {
            val b = btns[i]
            val t = Ui.action(host, b.label, -1, false)
            t.minWidth = Ui.dp(host, 124f)   // 和「继续观看」弹窗的按钮一样，不要太窄
            t.setOnClickListener {
                dialog.dismiss()
                b.run?.run()
            }
            val lp = Ui.lp(-2, Ui.dp(host, 46f))
            if (i > 0) lp.leftMargin = Ui.dp(host, 18f)
            actions.addView(t, lp)
            if (b.primary || focus == null) focus = t
        }
        dialog.setContentView(panel)
        Ui.popIn(panel)
        dialog.setCanceledOnTouchOutside(false)
        Ui.closeOnBack(dialog)
        dialog.setOnDismissListener { onClose?.run() }
        dialog.show()
        val w = dialog.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(Math.min(Ui.dp(host, 520f), host.resources.displayMetrics.widthPixels - Ui.dp(host, 40f)), -2)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(.55f)
        }
        focus?.requestFocus()
    }

    fun setProgress(frac: Float, text: String?) {
        if (body != null) body!!.text = text
        if (fill != null && rest != null) {
            val f = Math.max(0f, Math.min(1f, frac))
            (fill!!.layoutParams as LinearLayout.LayoutParams).weight = f
            (rest!!.layoutParams as LinearLayout.LayoutParams).weight = 1f - f
            (fill!!.parent as View).requestLayout()
        }
    }

    fun showing(): Boolean = dialog.isShowing
    fun dismiss() { try { dialog.dismiss() } catch (ignored: Throwable) {} }
}
