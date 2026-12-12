package ink.pengfei.lvguo.update

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 检查更新的统一入口。设计原则：
 *  - 更新是「锦上添花」：任何一步失败都静默吞掉，绝不抛异常、不弹错误、不阻塞主界面。
 *  - 所有网络与下载都在独立的低优先级后台线程里。
 *  - 自动检查有节流，且不会在播放 / 休息等场景打断用户。
 */
object UpdateManager {
    private enum class State { IDLE, AVAILABLE, DOWNLOADING, READY }

    private const val P_LAST = "update_last_check"
    private const val P_IGNORED = "update_ignored_code"
    private val MAIN = Handler(Looper.getMainLooper())
    private val POOL: ExecutorService = Executors.newSingleThreadExecutor { r ->
        val t = Thread(r, "update")
        t.isDaemon = true
        t.priority = Thread.NORM_PRIORITY
        t
    }

    @Volatile private var state = State.IDLE
    @Volatile private var info: UpdateInfo? = null
    @Volatile private var ready: File? = null
    @Volatile private var done = 0L
    @Volatile private var total = 0L
    @Volatile private var checking = false
    @Volatile private var readyPrompted = false
    @Volatile private var lastSessionCheckAt = 0L
    @Volatile private var downloader: UpdateDownloader? = null
    @Volatile private var progressDialog: UpdateDialog? = null

    private fun prefs() = ink.pengfei.lvguo.App.prefs()

    // ------------------------------------------------------------ 对外

    /** 设置页「检查更新」一行右侧的状态文字。 */
    @JvmStatic
    fun statusLabel(): String = try {
        when (state) {
            State.AVAILABLE -> "发现 ${info!!.versionName}"
            State.DOWNLOADING -> "下载中 ${percent()}%"
            State.READY -> "可安装 ${info!!.versionName}"
            else -> "已是最新"
        }
    } catch (e: Throwable) { "检查更新" }

    /** 首页恢复时调用：每次冷启动立即检查；同一次进程内按间隔节流；有后台下好的新版本则提示安装。绝不抛异常。 */
    @JvmStatic
    fun onHomeResume(host: Activity) {
        try {
            if ("disabled" == ink.pengfei.lvguo.core.CoreUpdateManager.currentMode()) return
            resumePendingInstall(host)
            if (state == State.READY) { promptReadyOnce(host); return }
            if (state == State.DOWNLOADING || checking) return
            if (state == State.AVAILABLE && info != null && shouldPrompt(info!!)) { showFound(host); return }
            val now = System.currentTimeMillis()
            if (lastSessionCheckAt > 0 && now - lastSessionCheckAt < UpdateConfig.checkInterval(host)) return
            runCheck(host, false)
        } catch (ignored: Throwable) {}
    }

    /** 点击设置里的「检查更新」。 */
    @JvmStatic
    fun onItemClick(host: Activity) {
        try {
            when (state) {
                State.READY -> { install(host); return }
                State.DOWNLOADING -> { showProgress(host); return }
                State.AVAILABLE -> if (info != null) { showFound(host); return }
                else -> {}
            }
            if (checking) { toast(host, "正在检查…"); return }
            toast(host, "正在检查更新…")
            runCheck(host, true)
        } catch (e: Throwable) { safeToast(host, "检查失败，请稍后重试") }
    }

    /** 启动时清理旧安装包（已安装的版本 / 残留的半成品）。 */
    @JvmStatic
    fun cleanup(c: Context) {
        POOL.execute {
            try {
                val cur = UpdateChecker.versionCode(c)
                val fs = UpdateDownloader.dir(c).listFiles() ?: return@execute
                for (f in fs) {
                    val n = f.name
                    var code = -1
                    try { code = n.replace("^update-(\\d+)\\.apk(\\.part)?$".toRegex(), "$1").toInt() } catch (ignored: Exception) {}
                    if (code <= cur || code < 0) f.delete()
                }
            } catch (ignored: Throwable) {}
        }
    }

    /** 删掉除 keepCode 以外的所有已下载安装包（keepCode = -1 表示全删；正在下载的不动）。 */
    private fun purgeExcept(c: Context, keepCode: Int) {
        try {
            if (state == State.DOWNLOADING) return
            val fs = UpdateDownloader.dir(c).listFiles() ?: return
            val keep = if (keepCode > 0) "update-$keepCode.apk" else null
            for (f in fs) {
                if (f.name.startsWith("update-") && (keep == null || !f.name.startsWith(keep))) f.delete()
            }
        } catch (ignored: Throwable) {}
    }

    // ------------------------------------------------------------ 检查

    private fun runCheck(host: Activity, manual: Boolean) {
        checking = true
        val app = host.applicationContext
        POOL.execute {
            var r: UpdateChecker.Result
            try { r = UpdateChecker.check(app) } catch (e: Throwable) { r = UpdateChecker.Result(false, null) }
            checking = false
            if (r.ok) {
                val checkedAt = System.currentTimeMillis()
                lastSessionCheckAt = checkedAt
                prefs().edit().putLong(P_LAST, checkedAt).apply()
                purgeExcept(app, if (r.info == null) -1 else r.info!!.versionCode)
            }
            val res = r
            MAIN.post {
                try {
                    if (res.info != null) {
                        info = res.info
                        val f = File(UpdateDownloader.dir(app), info!!.fileName())
                        if (f.isFile && UpdateDownloader.verify(f, info!!)) { ready = f; state = State.READY }
                        else if (state != State.DOWNLOADING) state = State.AVAILABLE
                        if (host.isFinishing) return@post
                        if (state == State.READY) { if (manual) install(host) else promptReadyOnce(host) }
                        else if (state == State.AVAILABLE && (manual || shouldPrompt(info!!))) showFound(host)
                    } else if (manual) {
                        toast(host, if (res.ok) "已是最新版本" else "检查失败，请稍后重试")
                    }
                } catch (ignored: Throwable) {}
            }
        }
    }

    /** 自动弹窗策略：签名模块更新只在关于页展示；忽略过的版本不再打扰。 */
    private fun shouldPrompt(i: UpdateInfo): Boolean = !i.quiet() && !ignored(i)

    private fun ignored(i: UpdateInfo): Boolean = prefs().getInt(P_IGNORED, 0) == i.versionCode

    /** 关于页展示：有待安装的新版本时返回版本名，否则返回 null。 */
    @JvmStatic
    fun availableVersion(): String? {
        val i = info
        return if (i == null || state == State.IDLE) null else i.versionName
    }

    // ------------------------------------------------------------ 弹窗

    private fun showFound(host: Activity) {
        val i = info ?: return
        if (host.isFinishing) return
        var msg = String.format(Locale.US, "%s · %.1f MB", i.versionName, i.size / 1048576.0)
        if (i.notes.isNotEmpty()) msg += "\n\n" + i.notes
        val title = "发现新版本 " + i.versionName
        // 可忽略：记住这一版，之后不再自动弹窗，只能在关于页手动更新
        val ignore = UpdateDialog.Btn("忽略本次更新", false, Runnable { prefs().edit().putInt(P_IGNORED, i.versionCode).apply() })
        val go = UpdateDialog.Btn("更新", true, Runnable { startDownload(host, i, true); showProgress(host) })
        UpdateDialog(host, title, msg, false, null, ignore, go)
    }

    private fun showProgress(host: Activity) {
        val i = info ?: return
        if (host.isFinishing) return
        if (progressDialog != null && progressDialog!!.showing()) return
        progressDialog = UpdateDialog(host, "正在下载 " + i.versionName, progressText(), true,
            { progressDialog = null },
            UpdateDialog.Btn("取消", false, Runnable { cancelDownload() }),
            UpdateDialog.Btn("后台更新", true, Runnable { toast(host, "已转入后台下载") }))
        tickProgress()
    }

    private fun tickProgress() {
        val d = progressDialog ?: return
        if (!d.showing()) return
        d.setProgress(if (total > 0) done.toFloat() / total else 0f, progressText())
        if (state == State.DOWNLOADING) MAIN.postDelayed({ tickProgress() }, 300)
    }

    private fun progressText(): String =
        String.format(Locale.US, "%d%% · %.1f / %.1f MB", percent(), done / 1048576.0, total / 1048576.0)

    private fun percent(): Int = if (total > 0) Math.min(100, (done * 100 / total).toInt()) else 0

    private fun promptReadyOnce(host: Activity) {
        val i = info
        if (readyPrompted || i == null || ready == null || host.isFinishing || ignored(i)) return
        readyPrompted = true
        UpdateDialog(host, "新版本已下载", i.versionName + " 已准备好，是否现在安装？", false, null,
            UpdateDialog.Btn("取消", false, null),
            UpdateDialog.Btn("安装", true, Runnable { install(host) }))
    }

    // ------------------------------------------------------------ 下载 / 安装

    private fun startDownload(host: Activity, i: UpdateInfo, foreground: Boolean) {
        if (state == State.DOWNLOADING) return
        state = State.DOWNLOADING
        done = 0
        total = i.size
        val app = host.applicationContext
        val d = UpdateDownloader()
        downloader = d
        POOL.execute {
            var f: File? = null
            try { f = d.download(app, i, UpdateDownloader.Progress { a, t -> done = a; total = t }) } catch (ignored: Throwable) {}
            downloader = null
            val out = f
            MAIN.post {
                try {
                    val pd = progressDialog
                    if (out != null) {
                        ready = out
                        state = State.READY
                        readyPrompted = true
                        if (pd != null && pd.showing()) pd.dismiss()
                        if (!host.isFinishing && isForeground(host)) {
                            // 用户还停在这个界面：直接进入安装；否则只提示
                            if (foreground || pd != null) install(host)
                            else UpdateDialog(host, "新版本已下载", i.versionName + " 已准备好，是否现在安装？", false, null,
                                UpdateDialog.Btn("取消", false, null), UpdateDialog.Btn("安装", true, Runnable { install(host) }))
                        }
                    } else {
                        // 取消或失败：回到「有更新」状态；只有用户在盯着进度条时才提示
                        state = State.AVAILABLE
                        if (pd != null && pd.showing()) {
                            pd.dismiss()
                            if (!d.isCancelled()) safeToast(host, "下载失败，可在「设置 · 关于」重试")
                        }
                    }
                } catch (ignored: Throwable) {}
            }
        }
    }

    private fun cancelDownload() { downloader?.cancel() }

    private fun isForeground(a: Activity): Boolean = !a.isFinishing && !a.isDestroyed

    private const val INSTALL_COUNTDOWN = 5

    /** 安装前先倒计时：系统安装自身会结束当前进程，不提示的话看起来像闪退。 */
    private fun install(host: Activity) {
        val f = ready
        if (f == null || !f.isFile) { state = State.AVAILABLE; return }
        if (host.isFinishing || host.isDestroyed) return
        val ver = info?.versionName ?: "新版本"
        val cancelled = booleanArrayOf(false)
        var tickRunnable: Runnable? = null
        var dlg: UpdateDialog? = null
        val go = Runnable {
            if (cancelled[0]) return@Runnable
            cancelled[0] = true
            tickRunnable?.let { MAIN.removeCallbacks(it) }
            dlg?.dismiss()
            UpdateRelaunchReceiver.arm(host)   // 安装完成后自动重新打开
            if (!UpdateInstaller.install(host, f)) {
                toast(host, "无法调起系统安装器，请重新下载或使用 U 盘安装")
            }
        }
        dlg = UpdateDialog(host, "即将安装 $ver", countdownText(INSTALL_COUNTDOWN), true,
            { if (!cancelled[0]) { cancelled[0] = true; tickRunnable?.let { MAIN.removeCallbacks(it) } } },
            UpdateDialog.Btn("取消", false, null),
            UpdateDialog.Btn("立即安装", true, go))
        val start = android.os.SystemClock.uptimeMillis()
        val totalMs = INSTALL_COUNTDOWN * 1000L
        tickRunnable = object : Runnable {
            override fun run() {
                if (cancelled[0]) return
                val el = android.os.SystemClock.uptimeMillis() - start
                if (el >= totalMs) { go.run(); return }
                val left = Math.ceil((totalMs - el) / 1000.0).toInt()
                dlg?.setProgress(el / totalMs.toFloat(), countdownText(left))
                MAIN.postDelayed(this, 100)
            }
        }
        MAIN.post(tickRunnable)
    }

    private fun countdownText(sec: Int): String = "$sec 秒后安装，完成后自动重新打开。"

    /** 用户去系统设置里放行「安装未知应用」后回到应用：继续刚才的安装。 */
    private fun resumePendingInstall(host: Activity) {
        val f = UpdateInstaller.pending ?: return
        if (Build.VERSION.SDK_INT >= 26 && !host.packageManager.canRequestPackageInstalls()) return
        UpdateInstaller.pending = null
        if (f.isFile) UpdateInstaller.install(host, f)
    }

    private fun toast(host: Activity, s: String) {
        try { Toast.makeText(host, s, Toast.LENGTH_SHORT).show() } catch (ignored: Throwable) {}
    }

    private fun safeToast(host: Activity, s: String) { toast(host, s) }
}
