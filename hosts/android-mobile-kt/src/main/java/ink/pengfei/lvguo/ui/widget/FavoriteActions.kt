package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.store.Store
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.min

/** Shared TV prompts; storage enforces the same capacity for remote clients. */
object FavoriteActions {
    private fun prompt(activity: Activity, title: String, message: String, yes: String, no: String, accept: Runnable, decline: Runnable?) {
        prompt(activity, title, message, yes, no, accept, decline, decline)
    }

    private fun prompt(activity: Activity, title: String, message: String, yes: String, no: String, accept: Runnable, decline: Runnable?, dismissed: Runnable?) {
        if (activity.isFinishing || activity.isDestroyed) return
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val content = Ui.column(activity)
        Ui.padding(content, 28f, 24f, 28f, 24f)
        content.background = Ui.roundStroke(activity, Ui.SURFACE, 16f, Ui.SEPARATOR, 1f)
        content.addView(Ui.text(activity, title, 22f, Ui.TEXT, true), Ui.lp(-1, -2))
        val body = Ui.text(activity, message, 15f, Ui.TEXT_2, false)
        body.setLineSpacing(Ui.dp(activity, 5f).toFloat(), 1f)
        val bodyLp = Ui.lp(-1, -2)
        bodyLp.topMargin = Ui.dp(activity, 16f)
        content.addView(body, bodyLp)
        val actions = Ui.row(activity)
        actions.gravity = Gravity.RIGHT
        val actionsLp = Ui.lp(-1, -2)
        actionsLp.topMargin = Ui.dp(activity, 24f)
        content.addView(actions, actionsLp)
        val handled = booleanArrayOf(false)
        val cancel = Ui.action(activity, no, -1, false)
        cancel.setOnClickListener { handled[0] = true; dialog.dismiss(); decline?.run() }
        actions.addView(cancel, Ui.lp(-2, Ui.dp(activity, 46f)))
        val ok = Ui.action(activity, yes, -1, true)
        ok.isFocusableInTouchMode = true
        ok.setOnClickListener { handled[0] = true; dialog.dismiss(); accept.run() }
        val okLp = Ui.lp(-2, Ui.dp(activity, 46f))
        okLp.leftMargin = Ui.dp(activity, 12f)
        actions.addView(ok, okLp)
        dialog.setContentView(content)
        Ui.popIn(content)
        dialog.setOnDismissListener { if (!handled[0]) dismissed?.run() }
        Ui.closeOnBack(dialog)
        dialog.show()
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(min(Ui.dp(activity, 520f), activity.resources.displayMetrics.widthPixels - Ui.dp(activity, 40f)), -2)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.55f)
        }
        ok.requestFocus()
    }

    @JvmStatic
    fun toggle(activity: Activity, id: String, title: String?, cover: String?, vid: String?, changed: Runnable) {
        if (Store.isFavorite(id)) {
            Store.remove("fav", id)
            changed.run()
            return
        }
        // 收藏与云端同步，没有条数上限
        Store.setFavorite(id, title, cover, vid, true)
        changed.run()
    }

    @JvmStatic
    fun onCompleted(activity: Activity, id: String?, total: Int, next: Runnable) {
        val followed = Store.isFavorite(id)
        Store.markCompleted(id, total)
        if (!followed) {
            next.run()
            return
        }
        // 看完不再自动取消追剧（收藏没有上限，也不再弹提示）
        next.run()
    }
}
