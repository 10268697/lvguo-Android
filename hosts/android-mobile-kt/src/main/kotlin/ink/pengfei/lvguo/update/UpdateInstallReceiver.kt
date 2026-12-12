package ink.pengfei.lvguo.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast

/**
 * 接收 PackageInstaller 会话状态：需要用户确认时拉起系统安装确认界面。
 * 比老式 ACTION_VIEW 更可靠——不依赖设备上有「安装包查看器」Activity。
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { ctx.startActivity(confirm) } catch (ignored: Throwable) {}
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {} // 用户取消，静默
            PackageInstaller.STATUS_SUCCESS -> {}         // 安装成功，系统会自行处理
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                try {
                    Toast.makeText(ctx, "安装失败" + (if (msg == null) "" else "：$msg"), Toast.LENGTH_LONG).show()
                } catch (ignored: Throwable) {}
            }
        }
    }
}
