package ink.pengfei.lvguo.core

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Core 自更新管理器；手机版默认 disabled，仅保留状态查询与重启提示。 */
object CoreUpdateManager {
    private val MAIN = Handler(Looper.getMainLooper())
    private val POOL: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "core-update").apply { isDaemon = true }
    }

    @Volatile
    private var checking = false

    @Volatile
    private var latestVersion = ""

    @Volatile
    private var restartRequired = false

    @Volatile
    private var mode = "disabled"

    @Volatile
    private var customUrl = ""

    @Volatile
    private var lastError = ""

    @Volatile
    private var prompted = false

    @JvmStatic
    fun cleanup(context: Context) {
        POOL.execute { refreshStatusSync() }
    }

    @JvmStatic
    fun onHomeResume(host: Activity?) {
        POOL.execute {
            refreshStatusSync()
            if (mode == "disabled") return@execute
            if (host != null) maybePrompt(host)
            CoreBridge.callQuiet("core.update.check", quietBool("autoDownload", true))
            refreshStatusSync()
            if (restartRequired && host != null) maybePrompt(host)
        }
    }

    private fun maybePrompt(host: Activity) {
        if (!restartRequired || prompted || host.isFinishing) return
        prompted = true
        val ver = latestVersion
        MAIN.post {
            if (host.isFinishing) return@post
            AlertDialog.Builder(host)
                .setTitle("Core 已更新")
                .setMessage("核心已更新到 ${ver.ifEmpty { "新版本" }}，重启应用后生效。")
                .setPositiveButton("立即重启") { _, _ -> restart(host) }
                .setNegativeButton("稍后", null)
                .show()
        }
    }

    private fun restart(host: Activity) {
        try {
            host.packageManager.getLaunchIntentForPackage(host.packageName)?.let { intent ->
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                host.startActivity(intent)
            }
            host.finishAffinity()
            android.os.Process.killProcess(android.os.Process.myPid())
        } catch (_: Throwable) {
        }
    }

    @JvmStatic
    fun onItemClick(host: Activity?) {
        if (checking) {
            toast(host, "正在检查 Core 更新…")
            return
        }
        checking = true
        toast(host, "正在检查 Core 更新…")
        POOL.execute {
            val msg = try {
                applyStatus(CoreBridge.call("core.update.check", quietBool("autoDownload", true)))
                when {
                    restartRequired -> "已就绪新版 Core ${latestVersion.ifEmpty { "" }}，重启应用后生效"
                    lastError.isNotEmpty() -> lastError
                    else -> "当前 Core 已是最新"
                }
            } catch (e: Throwable) {
                "检查失败: ${e.message ?: "网络异常"}"
            } finally {
                checking = false
            }
            MAIN.post { toast(host, msg) }
        }
    }

    @JvmStatic
    fun statusLabel(): String {
        refreshAsyncIfNeeded()
        if (checking) return "检查中…"
        if (restartRequired) return "重启生效"
        val v = CoreBridge.version()
        if (v.isEmpty()) return "已是最新"
        return if (v.startsWith("v") || v.startsWith("V")) v.substring(1) else v
    }

    @JvmStatic
    fun availableVersion(): String? = if (restartRequired && latestVersion.isNotEmpty()) latestVersion else null

    @JvmStatic
    fun currentMode(): String = mode

    @JvmStatic
    fun currentCustomUrl(): String = customUrl

    @JvmStatic
    fun modeLabel(): String = when (mode) {
        "custom" -> "自建渠道"
        "disabled" -> "已关闭"
        else -> "官方默认"
    }

    @JvmStatic
    fun setChannel(ctx: Context, nextMode: String?, nextCustomUrl: String?, onDone: Runnable?) {
        POOL.execute {
            try {
                CoreBridge.saveUpdateChannelPref(ctx, nextMode, nextCustomUrl)
                val params = JSONObject().put("mode", nextMode)
                if (nextCustomUrl != null) params.put("customUrl", nextCustomUrl)
                applyStatus(CoreBridge.call("core.update.channel", params))
            } catch (_: Throwable) {
            }
            if (onDone != null) MAIN.post(onDone)
        }
    }

    @JvmStatic
    fun rollback(onDone: Runnable?) {
        POOL.execute {
            CoreBridge.callQuiet("core.update.rollback", null)?.let { applyStatus(it) }
            if (onDone != null) MAIN.post(onDone)
        }
    }

    private fun refreshAsyncIfNeeded() {
        if (latestVersion.isEmpty() && !checking) POOL.execute { refreshStatusSync() }
    }

    @JvmStatic
    fun refreshStatusSync() {
        CoreBridge.callQuiet("core.update.status", null)?.let { applyStatus(it) }
    }

    private fun applyStatus(st: JSONObject) {
        mode = st.optString("mode", "default")
        customUrl = st.optString("customUrl", "")
        latestVersion = st.optString("latestVersion", "")
        restartRequired = st.optBoolean("restartRequired", false)
        lastError = st.optString("lastError", "")
        val staged = st.optString("stagedVersion", "")
        if (staged.isNotEmpty()) CoreLoader.recordHotVersion(staged)
    }

    private fun quietBool(key: String, value: Boolean): JSONObject = try {
        JSONObject().put(key, value)
    } catch (_: Exception) {
        JSONObject()
    }

    private fun toast(host: Activity?, msg: String) {
        if (host == null || host.isFinishing || host.isDestroyed) return
        MAIN.post { Toast.makeText(host, msg, Toast.LENGTH_SHORT).show() }
    }
}
