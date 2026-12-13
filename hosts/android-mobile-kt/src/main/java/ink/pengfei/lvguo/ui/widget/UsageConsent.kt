package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.max
import kotlin.math.min

/** Explicit first-use consent, before browsing or starting the companion service. */
object UsageConsent {
    @JvmStatic
    fun show(activity: Activity, accepted: Runnable) {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val content = Ui.column(activity)
        Ui.padding(content, 28f, 24f, 28f, 24f)
        content.background = Ui.roundStroke(activity, Ui.SURFACE, 18f, Ui.SEPARATOR, 1f)
        content.addView(Ui.text(activity, "使用须知", 24f, Ui.TEXT, true), Ui.lp(-1, -2))
        val scroll = FocusScrollView(activity)
        scroll.setFillViewport(false)
        val body = Ui.text(activity, "本软件仅供个人学习、技术研究与交流使用。请遵守适用的法律法规，尊重著作权及其他合法权益；未经授权，不得复制、传播或以其他方式使用受保护的内容，不得利用本软件从事任何违法、侵权活动。\n\n继续使用前，请阅读并同意上述说明。", 16f, Ui.TEXT_2, false)
        body.setLineSpacing(Ui.dp(activity, 6f).toFloat(), 1f)
        scroll.addView(body)
        val textLp = Ui.lp(-1, -2)
        textLp.topMargin = Ui.dp(activity, 18f)
        textLp.height = min(
            Ui.dp(activity, 180f),
            max(Ui.dp(activity, 96f), activity.resources.displayMetrics.heightPixels - Ui.dp(activity, 220f))
        )
        content.addView(scroll, textLp)
        val actions = Ui.row(activity)
        actions.gravity = Gravity.RIGHT
        val actionLp = Ui.lp(-1, -2)
        actionLp.topMargin = Ui.dp(activity, 24f)
        content.addView(actions, actionLp)
        val decline = Ui.action(activity, "不同意并退出", -1, false)
        decline.setOnClickListener { dialog.dismiss(); activity.finish() }
        actions.addView(decline, Ui.lp(-2, Ui.dp(activity, 46f)))
        val agree = Ui.action(activity, "同意并继续", -1, true)
        agree.isFocusableInTouchMode = true
        agree.setOnClickListener {
            App.prefs().edit().putBoolean("usage_consent", true).apply()
            dialog.dismiss()
            accepted.run()
        }
        val agreeLp = Ui.lp(-2, Ui.dp(activity, 46f))
        agreeLp.leftMargin = Ui.dp(activity, 16f)
        actions.addView(agree, agreeLp)
        dialog.setContentView(content)
        Ui.popIn(content)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_UP) { dialog.dismiss(); activity.finish() }
            true
        }
        dialog.show()
        val window = dialog.window
        if (window != null) {
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setLayout(min(Ui.dp(activity, 560f), activity.resources.displayMetrics.widthPixels - Ui.dp(activity, 40f)), -2)
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.8f)
        }
        agree.requestFocus()
    }
}
