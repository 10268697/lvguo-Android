package ink.pengfei.lvguo.update

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.widget.Toast
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/** 交给系统安装器安装。优先直接调起系统「安装包安装器」Activity，失败再走 PackageInstaller 会话。 */
internal object UpdateInstaller {
    private const val MIME_APK = "application/vnd.android.package-archive"

    /** 已经把用户带去开权限、回来后要继续安装的 apk（未知来源授权路径用）。 */
    @Volatile
    @JvmField
    var pending: File? = null

    /** @return 是否已成功把安装交给系统（确认界面由系统安装器负责） */
    fun install(a: Activity, apk: File?): Boolean {
        if (systemInstall(a, apk)) return true
        return sessionInstall(a, apk)
    }

    private fun systemInstall(a: Activity, apk: File?): Boolean {
        try {
            if (apk == null || !apk.isFile || apk.length() <= 0) return false
            if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
                pending = apk
                Toast.makeText(a, "请允许安装未知应用，返回后自动继续", Toast.LENGTH_LONG).show()
                a.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
                return true
            }
            pending = null
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
            val content = UpdateFileProvider.uriFor(a, apk)
            if (startIfHandled(a, Intent(Intent.ACTION_VIEW).setDataAndType(content, MIME_APK).addFlags(flags))) return true
            if (Build.VERSION.SDK_INT < 24) {
                val shared = publishToExternal(a, apk)
                if (shared != null && startIfHandled(a, Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(shared), MIME_APK).addFlags(flags))) return true
            }
            if (startIfHandled(a, Intent(Intent.ACTION_INSTALL_PACKAGE).setData(content)
                        .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true).addFlags(flags))) return true
            return false
        } catch (e: Throwable) {
            return false
        }
    }

    private fun startIfHandled(a: Activity, intent: Intent): Boolean {
        try {
            if (intent.resolveActivity(a.packageManager) == null) return false
            a.startActivity(intent)
            return true
        } catch (e: Throwable) {
            return false
        }
    }

    /** Android 6 把安装包复制到外部私有目录，系统安装器才能直接按 file:// 读取。 */
    private fun publishToExternal(a: Activity, apk: File): File? {
        try {
            val dir = a.getExternalFilesDir("updates") ?: return null
            if (!dir.isDirectory && !dir.mkdirs()) return null
            val out = File(dir, apk.name)
            if (out.isFile && out.length() == apk.length()) return out
            FileInputStream(apk).use { input ->
                FileOutputStream(out).use { os ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        os.write(buf, 0, n)
                    }
                }
            }
            return out
        } catch (e: Throwable) {
            return null
        }
    }

    /** 兜底：PackageInstaller 会话安装（设备没有可用的安装器 Activity 时）。 */
    private fun sessionInstall(a: Activity, apk: File?): Boolean {
        try {
            if (apk == null || !apk.isFile || apk.length() <= 0) return false
            val pi = a.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            try { params.setAppPackageName(a.packageName) } catch (ignored: Throwable) {}
            val sessionId = pi.createSession(params)
            val session = pi.openSession(sessionId)
            try {
                FileInputStream(apk).use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                        session.fsync(out)
                    }
                }
                val cb = Intent(a.applicationContext, UpdateInstallReceiver::class.java)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val intent = PendingIntent.getBroadcast(a.applicationContext, sessionId, cb, flags)
                session.commit(intent.intentSender)
                return true
            } catch (inner: Throwable) {
                try { session.abandon() } catch (ignored: Throwable) {}
                throw inner
            } finally {
                try { session.close() } catch (ignored: Throwable) {}
            }
        } catch (e: Throwable) {
            return false
        }
    }
}
