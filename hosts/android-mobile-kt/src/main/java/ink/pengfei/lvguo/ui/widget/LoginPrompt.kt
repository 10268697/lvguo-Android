package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.ui.LoginActivity
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.min

/** Optional sign-in prompt allowing immediate guest browsing and playback. */
object LoginPrompt {
    private const val PREF_DISMISSED = "login_prompt_dismissed"

    @JvmStatic
    fun showIfFirstVisit(host: Activity?, onDismiss: Runnable?) {
        if (host == null || host.isFinishing || host.isDestroyed || Session.loggedIn()) return
        if (App.prefs().getBoolean(PREF_DISMISSED, false)) return
        show(
            host, "登录红果账号",
            "无需登录即可直接免费看剧；登录后可同步手机红果的收藏、追剧进度与预约提醒。",
            "暂不登录，直接看", true, onDismiss
        )
    }

    @JvmStatic
    fun showForFeature(host: Activity?, reason: String) {
        if (host == null || host.isFinishing || host.isDestroyed) return
        show(host, "登录红果账号", reason, "暂不登录", false, null)
    }

    private fun show(host: Activity, title: String, message: String, skipLabel: String, persistDismiss: Boolean, onDismiss: Runnable?) {
        val dialog = Dialog(host)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = Ui.column(host)
        Ui.padding(panel, 26f, 22f, 26f, 22f)
        panel.background = Ui.roundStroke(host, Ui.SURFACE, 18f, Ui.SEPARATOR, 1f)

        panel.addView(Ui.text(host, title, 21f, Ui.TEXT, true), Ui.lp(-1, -2))

        val body = Ui.text(host, message, 15f, Ui.TEXT_2, false)
        body.setLineSpacing(Ui.dp(host, 5f).toFloat(), 1f)
        val blp = Ui.lp(-1, -2)
        blp.topMargin = Ui.dp(host, 12f)
        panel.addView(body, blp)

        val actions = Ui.row(host)
        actions.gravity = Gravity.END
        val alp = Ui.lp(-1, -2)
        alp.topMargin = Ui.dp(host, 22f)
        panel.addView(actions, alp)

        val skip = Ui.action(host, skipLabel, -1, false)
        skip.setOnClickListener {
            if (persistDismiss) App.prefs().edit().putBoolean(PREF_DISMISSED, true).apply()
            dialog.dismiss()
            onDismiss?.run()
        }
        actions.addView(skip, Ui.lp(-2, Ui.dp(host, 44f)))

        val login = Ui.action(host, "立即登录", -1, true)
        login.isFocusableInTouchMode = true
        login.setOnClickListener {
            if (persistDismiss) App.prefs().edit().putBoolean(PREF_DISMISSED, true).apply()
            dialog.dismiss()
            host.startActivity(Intent(host, LoginActivity::class.java))
        }
        val llp = Ui.lp(-2, Ui.dp(host, 44f))
        llp.leftMargin = Ui.dp(host, 14f)
        actions.addView(login, llp)

        dialog.setContentView(panel)
        Ui.popIn(panel)
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnCancelListener {
            if (persistDismiss) App.prefs().edit().putBoolean(PREF_DISMISSED, true).apply()
            onDismiss?.run()
        }
        dialog.setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_ESCAPE && key != KeyEvent.KEYCODE_BUTTON_B) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_UP) {
                if (persistDismiss) App.prefs().edit().putBoolean(PREF_DISMISSED, true).apply()
                dialog.dismiss()
                onDismiss?.run()
            }
            true
        }
        dialog.show()

        val w = dialog.window
        if (w != null) {
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val width = min(Ui.dp(host, 500f), host.resources.displayMetrics.widthPixels - Ui.dp(host, 40f))
            w.setLayout(width, -2)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.65f)
        }
        login.requestFocus()
    }
}
