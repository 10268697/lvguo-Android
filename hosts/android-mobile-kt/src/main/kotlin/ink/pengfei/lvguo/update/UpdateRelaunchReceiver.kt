package ink.pengfei.lvguo.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ink.pengfei.lvguo.ui.StartupActivity

/** 自更新安装完成（MY_PACKAGE_REPLACED）后自动重新打开应用；只对应用内发起的更新生效。 */
class UpdateRelaunchReceiver : BroadcastReceiver() {
    companion object {
        private const val KEY = "relaunch_after_update"

        @JvmStatic
        fun arm(c: Context) {
            try {
                c.getSharedPreferences("update", 0).edit().putLong(KEY, System.currentTimeMillis()).commit()
            } catch (ignored: Throwable) {}
        }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED != intent.action) return
        val p = ctx.getSharedPreferences("update", 0)
        val at = p.getLong(KEY, 0)
        p.edit().remove(KEY).apply()
        if (at <= 0 || System.currentTimeMillis() - at > 30 * 60_000L) return   // 不是刚才应用内发起的更新
        try {
            val launch = Intent(ctx, StartupActivity::class.java)
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            ctx.startActivity(launch)
        } catch (ignored: Throwable) {}
    }
}
