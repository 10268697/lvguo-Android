package ink.pengfei.lvguo.ui.page

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.care.RestMode
import ink.pengfei.lvguo.care.WatchCare
import ink.pengfei.lvguo.core.CoreUpdateManager
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.img.ImageUrls
import ink.pengfei.lvguo.media.PlaybackDiagnostics
import ink.pengfei.lvguo.media.VideoCache
import ink.pengfei.lvguo.net.Account
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.store.Store
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.Page
import ink.pengfei.lvguo.ui.RootActivity
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.widget.DanmakuView
import ink.pengfei.lvguo.ui.widget.DetailPanel
import ink.pengfei.lvguo.ui.widget.FocusScrollView
import ink.pengfei.lvguo.ui.widget.TimeDialog
import ink.pengfei.lvguo.ui.widget.TimeRangeDialog
import ink.pengfei.lvguo.ui.widget.TvDialog
import ink.pengfei.lvguo.update.UpdateManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * 设置（手机版两级结构）：
 * - 一级：本页是一列分类入口（图标 + 4 字标题 + 箭头，单行），如「播放设置 >」。
 * - 二级：点分类用 host.openList 压栈打开 SectionPage，顶部「返回」+ 该分类的设置项；
 *   系统返回键逐层回退（RootActivity.closeOverlay 的页面栈）。
 * - 设置项枚举仍弹 TvDialog 二级选择框，选完原地刷新数值。
 */
open class SettingsPage : Page() {
    private fun interface Value {
        fun get(): String?
    }

    private fun interface Action {
        fun run(row: View)
    }

    private class Item(
        @JvmField val key: String,
        @JvmField val label: String,
        @JvmField val value: Value?,
        @JvmField val action: Action?,
        @JvmField val danger: Boolean = false
    ) {
        constructor(key: String, label: String, value: Value?, action: Action?) : this(key, label, value, action, false)
    }

    private class Section(
        @JvmField val key: String,
        @JvmField val title: String,
        @JvmField val icon: Int,
        @JvmField val note: String?
    ) {
        @JvmField val items = ArrayList<Item>()

        /** 一级入口右侧的当前值摘要：取第一个设置项的当前值。 */
        fun summary(): String = if (items.isEmpty() || items[0].value == null) "" else items[0].value!!.get() ?: ""
    }

    companion object {
        private val QUALITIES = arrayOf("1080p", "720p", "540p", "480p", "360p")
        private val QUALITY_LABEL = arrayOf("1080P 超清", "720P 高清", "540P 标清", "480P 流畅", "360P 省流")
        private val THEME_LABEL = arrayOf("跟随系统", "浅色", "深色", "按时间段")
        private val RESUME_LABEL = arrayOf("询问", "直接继续", "不提示")

        private fun indexOf(options: IntArray, value: Int, fallback: Int): Int {
            for (i in options.indices) if (options[i] == value) return i
            return fallback
        }

        private fun resumeMode(): Int = max(0, min(2, App.prefs().getInt("resume_on_launch", 0)))

        private fun qualityIndex(): Int {
            val q = App.prefs().getString("quality", "720p")
            for (i in QUALITIES.indices) if (QUALITIES[i] == q) return i
            return 1
        }

        private fun mb(bytes: Long): String {
            val m = bytes / 1048576.0
            return if (m < 0.1) "0 MB" else String.format(Locale.US, if (m < 10) "%.1f MB" else "%.0f MB", m)
        }
    }

    private val sections = ArrayList<Section>()
    private val entryViews = ArrayList<View>()
    private var navId = 0
    private var cacheTotal = "正在统计…"
    private var cacheDetail: String? = null
    private var lastRowKey: String? = null
    private var rebuildingRows = false

    // 当前显示的二级页上下文（主题原地重建后用于把焦点放回对应项）
    private var activeSection: Section? = null
    private var activeRows: LinearLayout? = null
    private var activeTitle: TextView? = null
    private var activeNote: TextView? = null
    private var activeBack: View? = null

    override fun build(): View {
        val c = ctx!!
        buildSections()
        val root = FrameLayout(c)
        val scroll = FocusScrollView(c)
        scroll.isVerticalScrollBarEnabled = false
        scroll.clipToPadding = false
        val list = Ui.column(c)
        Ui.padding(list, 12f, 12f, 12f, 24f)
        for (sec in sections) {
            val entry = entryRow(sec)
            list.addView(entry, entryLp())
            entryViews.add(entry)
        }
        scroll.addView(list, FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        for (i in entryViews.indices) {
            val v = entryViews[i]
            v.nextFocusUpId = if (i == 0) v.id else entryViews[i - 1].id
            v.nextFocusDownId = if (i == entryViews.size - 1) v.id else entryViews[i + 1].id
        }
        return root
    }

    /** 一级入口：图标 + 标题（单行）+ 右箭头。 */
    private fun entryRow(sec: Section): View {
        val c = ctx!!
        val row = Ui.row(c)
        row.gravity = Gravity.CENTER_VERTICAL
        row.isFocusable = true
        row.id = View.generateViewId()
        row.setTag(sec.key)
        Ui.padding(row, 16f, 0f, 14f, 0f)
        val ic = IconView(c, sec.icon, 24)
        row.addView(ic, Ui.lp(Ui.dp(c, 24f), Ui.dp(c, 24f)))
        val title = Ui.text(c, sec.title, 17f, Ui.TEXT, true)
        title.isSingleLine = true
        val tl = Ui.lp(0, -2, 1f)
        tl.leftMargin = Ui.dp(c, 16f)
        title.minimumWidth = 0
        row.addView(title, tl)
        val chev = IconView(c, IconView.CHEVRON_RIGHT, 16)
        chev.setColor(Ui.TEXT_3)
        val cl = Ui.lp(Ui.dp(c, 16f), Ui.dp(c, 16f))
        cl.leftMargin = Ui.dp(c, 10f)
        row.addView(chev, cl)
        val paint = Runnable {
            val f = row.hasFocus()
            row.background = Ui.round(c, if (f) Ui.FOCUS_FILL else Ui.FILL_2, 14f)
            ic.setColor(if (f) Ui.ON_FOCUS else Ui.ACCENT_TEXT)
            title.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT)
            chev.setColor(if (f) Ui.ON_FOCUS else Ui.TEXT_3)
        }
        paint.run()
        row.onFocusChangeListener = View.OnFocusChangeListener { _, _ -> paint.run() }
        row.setOnClickListener { openSection(sec) }
        return row
    }

    private fun entryLp(): LinearLayout.LayoutParams {
        val lp = Ui.lp(-1, Ui.dp(ctx!!, 66f))
        lp.bottomMargin = Ui.dp(ctx!!, 8f)
        return lp
    }

    /** 打开二级分类页：整页压栈，返回键逐层回退。 */
    private fun openSection(sec: Section) {
        host!!.openList(SectionPage(sec))
    }

    // ------------------------------------------------------------ 内容

    private fun buildSections() {
        sections.clear()

        val play = Section("play", "播放设置", IconView.PLAY_CIRCLE, null)
        play.items.add(Item("resume", "启动续播", { RESUME_LABEL[resumeMode()] }) { row ->
            TvDialog.choose(host!!, "启动续播", null, RESUME_LABEL, resumeMode(), row) { i ->
                App.prefs().edit().putInt("resume_on_launch", i).apply()
                refreshRows()
            }
        })
        play.items.add(Item("quality", "默认画质", { QUALITY_LABEL[qualityIndex()] }) { row ->
            TvDialog.choose(host!!, "默认画质", null, QUALITY_LABEL, qualityIndex(), row) { i ->
                App.prefs().edit().putString("quality", QUALITIES[i]).apply()
                refreshRows()
            }
        })
        play.items.add(Item("autoplay", "自动连播", { if (App.prefs().getBoolean("autoplay_next", true)) "开启" else "关闭" }) { row ->
            choiceOnOff(row, "自动连播", null, App.prefs().getBoolean("autoplay_next", true)) { on ->
                App.prefs().edit().putBoolean("autoplay_next", on).apply()
            }
        })
        play.items.add(Item("speedlock", "保持倍速", { if (App.prefs().getBoolean("speed_lock", false)) "开启" else "关闭" }) { row ->
            choiceOnOff(row, "保持倍速", "换集后沿用倍速", App.prefs().getBoolean("speed_lock", false)) { on ->
                App.prefs().edit().putBoolean("speed_lock", on).apply()
            }
        })
        sections.add(play)

        val danmaku = Section("danmaku", "弹幕设置", IconView.DANMAKU, null)
        danmaku.items.add(Item("dm_on", "弹幕显示", { if (DanmakuView.enabled()) "开启" else "关闭" }) { row ->
            choiceOnOff(row, "弹幕显示", null, DanmakuView.enabled()) { on ->
                App.prefs().edit().putBoolean("dm_on", on).apply()
            }
        })
        danmaku.items.add(Item("dm_density", "弹幕密度", { DanmakuView.DENSITY_LABELS[DanmakuView.densityIndex()] }) { row ->
            TvDialog.choose(host!!, "弹幕密度", null, DanmakuView.DENSITY_LABELS, DanmakuView.densityIndex(), row) { i ->
                App.prefs().edit().putInt("dm_density", i).apply()
                refreshRows()
            }
        })
        danmaku.items.add(Item("dm_area", "显示区域", { DanmakuView.AREA_LABELS[DanmakuView.areaIndex()] }) { row ->
            TvDialog.choose(host!!, "显示区域", null, DanmakuView.AREA_LABELS, DanmakuView.areaIndex(), row) { i ->
                App.prefs().edit().putInt("dm_area", i).apply()
                refreshRows()
            }
        })
        danmaku.items.add(Item("dm_speed", "弹幕速度", { DanmakuView.SPEED_LABELS[DanmakuView.speedIndex()] }) { row ->
            TvDialog.choose(host!!, "弹幕速度", null, DanmakuView.SPEED_LABELS, DanmakuView.speedIndex(), row) { i ->
                App.prefs().edit().putInt("dm_speed", i).apply()
                refreshRows()
            }
        })
        danmaku.items.add(Item("dm_size", "弹幕字号", { DanmakuView.SIZE_LABELS[DanmakuView.sizeIndex()] }) { row ->
            TvDialog.choose(host!!, "弹幕字号", null, DanmakuView.SIZE_LABELS, DanmakuView.sizeIndex(), row) { i ->
                App.prefs().edit().putInt("dm_size", i).apply()
                refreshRows()
            }
        })
        danmaku.items.add(Item("dm_alpha", "弹幕透明", { "${DanmakuView.ALPHAS[DanmakuView.alphaIndex()]}%" }) { row ->
            val a = Array(DanmakuView.ALPHAS.size) { "" }
            for (i in a.indices) a[i] = "${DanmakuView.ALPHAS[i]}%"
            TvDialog.choose(host!!, "弹幕透明度", null, a, DanmakuView.alphaIndex(), row) { i ->
                App.prefs().edit().putInt("dm_alpha", i).apply()
                refreshRows()
            }
        })
        sections.add(danmaku)

        buildCareSections()

        // 偏好（原「外观」）：主题选「按时间段」后接着选时间段（二级），不再单独占一行
        val look = Section("look", "偏好设置", IconView.SLIDERS, null)
        look.items.add(Item("theme", "界面主题", {
            if (Ui.savedMode() == Ui.MODE_SCHEDULE) "按时间段 · ${Ui.darkWindowLabel()}" else THEME_LABEL[Ui.savedMode()]
        }) { row ->
            TvDialog.choose(host!!, "界面主题", null, THEME_LABEL, Ui.savedMode(), row) { i ->
                if (i == Ui.MODE_SCHEDULE) {
                    chooseWindow(row)
                    return@choose
                }
                if (i == Ui.savedMode()) return@choose
                Ui.saveMode(i)
                host!!.applyThemeInPlace("theme")
            }
        })

        look.items.add(Item("rail_labels", "导航文字", { if (RootActivity.railLabels()) "显示" else "隐藏" }) { row ->
            TvDialog.choose(host!!, "导航文字", null, arrayOf("显示", "隐藏"), if (RootActivity.railLabels()) 0 else 1, row) { i ->
                App.prefs().edit().putBoolean("rail_labels", i == 0).apply()
                host!!.applyRailLabels()
                refreshRows()
            }
        })

        val cardLines = arrayOf("1 行", "2 行", "3 行")
        look.items.add(Item("card_lines", "剧名行数", { cardLines[Ui.cardTitleLines - 1] }) { row ->
            TvDialog.choose(host!!, "剧名行数", "卡片标题最多显示几行", cardLines, Ui.cardTitleLines - 1, row) { i ->
                App.prefs().edit().putInt("card_title_lines", i + 1).apply()
                Ui.loadCardTitleLines(host!!)
                host!!.invalidateCardPages()   // 其他页下次进入时按新行数重建；设置页只刷新这一行
                refreshRows()
            }
        })
        sections.add(look)

        // 数据：缓存、观看记录各一行，清理操作都在二级菜单里
        val storage = Section("storage", "数据设置", IconView.STORAGE, null)
        storage.items.add(Item("cache", "缓存占用", { cacheTotal }) { row ->
            App.io().execute {
                val v = VideoCache.usedBytes(App.ctx())
                val im = ImageLoader.diskBytes()
                host!!.runOnUiThread {
                    DetailPanel.show(host!!, DetailPanel.Spec()
                        .icon(IconView.DOWNLOAD).title("缓存 ${mb(v + im)}").subtitle("清理不影响收藏和观看记录")
                        .fact("视频片段", mb(v)).fact("封面图片", mb(im)).fact("内存中的图片", "${ImageLoader.memoryCount()} 张")
                        .action("清理缓存", false) {
                            App.io().execute {
                                ImageLoader.clearDisk()
                                ImageLoader.clearMemory()
                                VideoCache.clear(App.ctx())
                                host!!.runOnUiThread {
                                    host!!.toast("缓存已清理")
                                    refreshCache()
                                }
                            }
                        }, row)
                }
            }
        })
        storage.items.add(Item("records", "观看记录", { "${Store.history().size} 部" }) { row ->
            val h = Store.history()
            val spec = DetailPanel.Spec()
                .icon(IconView.HISTORY).title("观看记录").subtitle("与手机红果 App 同步")
                .fact("看过的剧", "${h.size} 部")
            if (h.isNotEmpty()) spec.fact("最近在看", if (h[0].title == null) "—" else h[0].title!!)
            DetailPanel.show(host!!, spec.action("清空观看记录", true) {
                TvDialog.confirm(host!!, "清空观看记录？", "将同步清空红果 App 的观看历史。", "清空") {
                    Store.clearHistory()
                    host!!.toast("正在同步删除记录")
                    refreshRows()
                }
            }, row)
        })
        sections.add(storage)

        val account = Section("account", "账号", IconView.USER, null)
        account.items.add(Item("account", "账号信息", {
            val n = Session.profile().name
            if (n.isNullOrEmpty()) "已登录" else n
        }) { row ->
            val pf = Session.profile()
            val nick = if (pf.name.isNullOrEmpty()) "红果用户" else pf.name
            val cp = nick.codePointAt(0)
            val spec = DetailPanel.Spec()
                .avatar(ImageUrls.compatible(pf.avatar), nick.substring(0, Character.charCount(cp)))
                .title(nick).subtitle(if (pf.signature.isNullOrEmpty()) "红果账号 · 收藏与进度实时同步" else pf.signature)
            if (pf.vip) spec.fact("会员", "VIP")
            val hours = pf.watchMs / 3_600_000L
            if (hours > 0) spec.fact("累计观看", "$hours 小时")
            if (pf.activeDays > 0) spec.fact("活跃", "${pf.activeDays} 天")
            spec.fact("看过 / 追剧", "${Store.history().size} / ${Store.favorites().size}")
            DetailPanel.show(host!!, spec.action("退出登录", true) {
                TvDialog.confirm(host!!, "退出登录？", "退出后需重新登录。", "退出登录") {
                    val cookie = Session.cookieHeader()
                    App.io().execute { Account.logoutRemote(cookie) }
                    Session.logout()
                    host!!.toast("已退出登录")
                    refreshRows()
                }
            }, row)
        })
        // 账号不放在设置里：退出在「我的」页右上角

        val about = Section("about", "关于软件", IconView.INFO, "APK 从 GitHub Releases 更新 · Core 随 APK 内置")
        var v = ""
        try {
            v = ctx!!.packageManager.getPackageInfo(ctx!!.packageName, 0).versionName ?: ""
        } catch (ignored: Exception) {
        }
        val version = v.split("-")[0]
        // Core 由本项目自行编译并随 APK 发布，禁止上游热更覆盖自编译基线，故只读展示。
        about.items.add(Item("core_channel", "Core 热更", { "已关闭 · 内置" }, null))
        about.items.add(Item("update", "软件更新", { UpdateManager.statusLabel() }) { row ->
            UpdateManager.onItemClick(host!!)
            row.postDelayed({ refreshRows() }, 1500)
        })
        about.items.add(Item("core_update", "Core 更新", { CoreUpdateManager.statusLabel() }) { row ->
            CoreUpdateManager.onItemClick(host!!)
            row.postDelayed({ refreshRows() }, 1500)
        })
        about.items.add(Item("diagnostics", "设备诊断", { "网络 / 内存 / 性能 / 播放" }) { row -> showDiagnostics(row) })
        about.items.add(Item("about", "关于软件", { version }) { host!!.openList(AboutPage()) })
        sections.add(about)
    }

    private fun showDiagnostics(anchor: View) {
        host!!.toast("正在采集设备诊断信息…")
        App.io().execute {
            try {
                val diag = PlaybackDiagnostics.fullDiagnostics(true)
                val net = diag.optJSONObject("network")
                val mem = diag.optJSONObject("memory")
                val perf = diag.optJSONObject("performance")
                val pb = diag.optJSONObject("playback")
                val up = net?.optJSONObject("upstream")
                val upd = net?.optJSONObject("update")

                val netVal = (net?.optString("type", "未知") ?: "未知") + " · 上游 " +
                        (if (up != null && up.optBoolean("ok")) "${up.optLong("ms")}ms" else "超时/失败") +
                        " · 更新 " + (if (upd != null && upd.optBoolean("ok")) "${upd.optLong("ms")}ms" else "失败")
                val memVal = if (mem != null) {
                    "系统可用 ${mem.optLong("sysAvailMb")}/${mem.optLong("sysTotalMb")} MB · 堆 " +
                            "${mem.optLong("heapUsedMb")}/${mem.optLong("heapMaxMb")} MB · 磁盘剩 ${mem.optLong("diskAvailMb")} MB"
                } else "—"
                val perfVal = if (perf != null) {
                    "${perf.optString("model")} · Android ${perf.optString("android")} · " +
                            "${perf.optInt("cpuCores")}核 · ${perf.optString("abi")} · " +
                            "${perf.optString("screen", "-")}@${perf.optDouble("refreshHz", 60.0)}Hz"
                } else "—"
                val decs = pb?.optJSONArray("hevcDecoders")
                val hevcCnt = decs?.length() ?: 0
                val evs = pb?.optJSONArray("events")
                var lastEv = "暂无播放事件"
                if (evs != null && evs.length() > 0) {
                    val last = evs.optJSONObject(evs.length() - 1)
                    if (last != null) lastEv = "${last.optString("stage")}: ${last.optString("detail")}"
                }
                val finalLastEv = lastEv
                val pbVal = "HEVC硬解 $hevcCnt 个 · 上限 ${pb?.optInt("maximumQuality") ?: 0}p · Core ${pb?.optString("coreVersion", "") ?: ""}"

                host!!.runOnUiThread {
                    val spec = DetailPanel.Spec()
                        .icon(IconView.INFO)
                        .title("设备与播放诊断")
                        .subtitle("覆盖网络、内存、性能与硬件解码能力")
                        .fact("网络连通", netVal)
                        .fact("内存与存储", memVal)
                        .fact("设备与性能", perfVal)
                        .fact("解码能力", pbVal)
                        .fact("最近播放事件", finalLastEv)
                        .action("重新诊断", false) { showDiagnostics(anchor) }
                    DetailPanel.show(host!!, spec, anchor)
                }
            } catch (e: Exception) {
                host!!.runOnUiThread { host!!.toast("诊断失败: ${e.message}") }
            }
        }
    }

    // ------------------------------------------------------------ 观看时间 / 强制休息 / 遥控安全

    /** 倒计时阶段和休息中不能改休息规则（防止用倒计时期间去关掉它）。 */
    private fun restLocked(): Boolean {
        if (!RestMode.locked()) return false
        host!!.toast("休息中，暂不可修改")
        return true
    }

    /** 改完休息规则后：如果现在已经落在休息时段内，立即进入休息。 */
    private fun afterRestChange() {
        refreshRows()
        RestMode.enforce(host!!)
    }

    private fun buildCareSections() {
        val care = Section("care", "提醒设置", IconView.HISTORY, "仅在播放时提示。")
        care.items.add(Item("care_remind", "久看提醒", { if (WatchCare.remindOn()) "开启" else "关闭" }) { row ->
            choiceOnOff(row, "久看提醒", "连续观看每满 1 小时提示一次", WatchCare.remindOn()) { on ->
                WatchCare.setRemindOn(on)
            }
        })
        care.items.add(Item("care_clock", "整点报时", { WatchCare.clockLabel(WatchCare.clockStep()) }) { row ->
            val labels = Array(WatchCare.CLOCK_OPTIONS.size) { "" }
            for (i in labels.indices) labels[i] = WatchCare.clockLabel(WatchCare.CLOCK_OPTIONS[i])
            TvDialog.choose(host!!, "整点报时", "在画面右上角显示当前时间",
                labels, indexOf(WatchCare.CLOCK_OPTIONS, WatchCare.clockStep(), 0), row) { i ->
                WatchCare.setClock(WatchCare.CLOCK_OPTIONS[i])
                refreshRows()
            }
        })
        sections.add(care)

        val rest = Section("rest", "休息设置", IconView.MOON, "休息时段内无法使用应用。")
        rest.items.add(Item("rest_on", "强制休息", { if (RestMode.enabled()) "开启" else "关闭" }) { row ->
            if (restLocked()) return@Item
            TvDialog.choose(host!!, "强制休息", null, arrayOf("开启", "关闭"), if (RestMode.enabled()) 0 else 1, row) { i ->
                val on = i == 0
                if (on && !RestMode.enabled() &&
                    RestMode.inWindowNow(RestMode.startMinute(), RestMode.endMinute())
                ) {
                    TvDialog.confirm(host!!, "现在已在休息时段内", "开启后将立即进入强制休息，直到 ${RestMode.label(RestMode.endMinute())} 才能继续使用。", "开启") {
                        RestMode.setEnabled(true)
                        afterRestChange()
                    }
                    return@choose
                }
                RestMode.setEnabled(on)
                afterRestChange()
            }
        })
        rest.items.add(Item("rest_range", "休息时段", { RestMode.rangeLabel() }) { row ->
            if (restLocked()) return@Item
            TimeRangeDialog.show(host!!, "休息时段", "结束早于开始则为次日", RestMode.startMinute(), RestMode.endMinute(), row) { start, end ->
                RestMode.setStart(start)
                RestMode.setEnd(end)
                afterRestChange()
            }
        })
        rest.items.add(Item("rest_warn", "提前预告", { RestMode.warnLabel(RestMode.warnSeconds()) }) { row ->
            if (restLocked()) return@Item
            val labels = Array(RestMode.WARN_OPTIONS.size) { "" }
            for (i in labels.indices) labels[i] = RestMode.warnLabel(RestMode.WARN_OPTIONS[i])
            TvDialog.choose(host!!, "提前预告", "休息前提示，随后左上角显示秒数", labels,
                indexOf(RestMode.WARN_OPTIONS, RestMode.warnSeconds(), -1), row) { i ->
                RestMode.setWarn(RestMode.WARN_OPTIONS[i])
                refreshRows()
            }
        })
        sections.add(rest)

        // 手机版：已移除「手机遥控」相关设置（TV 遥控分区）
    }

    /** 主题 →「按时间段」：依次设定深色开始、结束时间（任意时分），设好即生效。 */
    private fun chooseWindow(row: View) {
        TimeDialog.show(host!!, "深色开始时间", "从这个时间开始使用深色", Ui.darkStart(), row) { start ->
            TimeDialog.show(host!!, "深色结束时间", "早于开始时间即表示到第二天", Ui.darkEnd(), row) { end ->
                if (start == end) {
                    host!!.toast("开始和结束时间不能相同")
                    return@show
                }
                Ui.saveDarkWindow(start, end)
                Ui.saveMode(Ui.MODE_SCHEDULE)
                host!!.applyThemeInPlace("theme")
            }
        }
    }

    private fun choiceOnOff(row: View, title: String, hint: String?, on: Boolean, apply: (Boolean) -> Unit) {
        TvDialog.choose(host!!, title, hint, arrayOf("开启", "关闭"), if (on) 0 else 1, row) { i ->
            apply(i == 0)
            refreshRows()
        }
    }

    // ------------------------------------------------------------ 二级页渲染（SectionPage 复用）

    /** 把某个分类的设置项渲染进容器 rows，并接好上下焦点链。 */
    private fun renderSection(sec: Section, rows: LinearLayout, title: TextView, note: TextView, upTarget: View) {
        val c = ctx!!
        title.text = sec.title
        note.text = sec.note ?: ""
        note.visibility = if (sec.note == null) View.GONE else View.VISIBLE
        rows.removeAllViews()
        for (item in sec.items) rows.addView(row(item), rowLp())
        val f = ArrayList<View>()
        for (i in 0 until rows.childCount) if (rows.getChildAt(i).isFocusable) f.add(rows.getChildAt(i))
        for (i in f.indices) {
            val r = f[i]
            r.nextFocusUpId = if (i == 0) upTarget.id else f[i - 1].id
            r.nextFocusDownId = (if (i == f.size - 1) r else f[i + 1]).id
            r.nextFocusRightId = r.id
            r.nextFocusLeftId = r.id
        }
        if ("storage" == sec.key) refreshCache()
    }

    private fun rowLp(): LinearLayout.LayoutParams {
        val lp = Ui.lp(-1, Ui.dp(ctx!!, 56f))
        lp.bottomMargin = Ui.dp(ctx!!, 8f)
        return lp
    }

    private fun row(item: Item): View {
        val c = ctx!!
        val row = Ui.row(c)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setTag(item.key)
        row.isFocusable = item.action != null
        row.id = View.generateViewId()
        Ui.padding(row, 16f, 0f, 12f, 0f)
        val label = Ui.text(c, item.label, 17f, if (item.danger) 0xFFFF6B60.toInt() else Ui.TEXT, false)
        label.isSingleLine = true
        label.ellipsize = android.text.TextUtils.TruncateAt.END
        val lbl = Ui.lp(0, -2, 1f)
        label.minimumWidth = 0
        row.addView(label, lbl)
        val value = Ui.text(c, item.value?.get() ?: "", 15f, Ui.TEXT_2, false)
        value.isSingleLine = true
        value.ellipsize = android.text.TextUtils.TruncateAt.END
        value.gravity = Gravity.RIGHT
        val vl = Ui.lp(-2, -2)
        vl.leftMargin = Ui.dp(c, 10f)
        value.minimumWidth = 0
        row.addView(value, vl)
        val chev = IconView(c, IconView.CHEVRON_RIGHT, 16)
        val cl = Ui.lp(Ui.dp(c, 16f), Ui.dp(c, 16f))
        cl.leftMargin = Ui.dp(c, 8f)
        chev.visibility = if (item.action == null) View.GONE else View.VISIBLE
        row.addView(chev, cl)
        val paint = Runnable {
            val f = row.hasFocus()
            row.background = Ui.round(c, if (f) Ui.FOCUS_FILL else Ui.FILL_2, 14f)
            label.setTextColor(if (f) Ui.ON_FOCUS else if (item.danger) 0xFFFF6B60.toInt() else Ui.TEXT)
            label.setTypeface(null, if (f) Typeface.BOLD else Typeface.NORMAL)
            value.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT_2)
            chev.setColor(if (f) Ui.ON_FOCUS else Ui.TEXT_3)
        }
        paint.run()
        row.onFocusChangeListener = View.OnFocusChangeListener { _, _ -> paint.run() }
        if (item.action != null) row.setOnClickListener {
            lastRowKey = item.key
            item.action!!.run(row)
        }
        return row
    }

    /** 选项改完后原地刷新当前二级页的数值，焦点留在原行。 */
    private fun refreshRows() {
        if (activeSection == null || activeRows == null) {
            refreshEntries()
            return
        }
        val key = lastRowKey
        rebuildingRows = true
        try {
            renderSection(activeSection!!, activeRows!!, activeTitle!!, activeNote!!, activeBack!!)
            if (key != null) focusRow(activeRows!!, key)
        } finally {
            rebuildingRows = false
        }
        if (key != null) activeRows!!.post {
            rebuildingRows = true
            try {
                focusRow(activeRows!!, key)
            } finally {
                rebuildingRows = false
            }
        }
        refreshEntries()
    }

    private fun focusRow(rows: LinearLayout, key: String) {
        for (i in 0 until rows.childCount) {
            val r = rows.getChildAt(i)
            if (key == r.tag) {
                r.requestFocus()
                return
            }
        }
    }

    /** 一级入口已改为「图标 + 标题」单行，不再显示摘要，无需同步刷新。 */
    private fun refreshEntries() { /* no-op: 一级入口不再显示当前值摘要 */ }

    private fun refreshCache() {
        App.io().execute {
            val v = VideoCache.usedBytes(App.ctx())
            val im = ImageLoader.diskBytes()
            val total = mb(v + im)
            val detail = "视频 ${mb(v)} · 封面 ${mb(im)}"
            host!!.runOnUiThread {
                cacheTotal = total
                cacheDetail = detail
                if (activeSection != null && "storage" == activeSection!!.key && activeRows != null) {
                    for (i in 0 until activeRows!!.childCount) {
                        val r = activeRows!!.getChildAt(i)
                        if ("cache" == r.tag) ((r as LinearLayout).getChildAt(1) as TextView).text = total
                    }
                }
                refreshEntries()
            }
        }
    }

    /** 主题原地重建后：回到「偏好」分类并打开二级页，焦点放回刚改的那一项。 */
    fun restoreFocus(key: String) {
        var target: Section? = null
        outer@ for (sec in sections) for (it in sec.items) if (it.key == key) {
            target = sec
            break@outer
        }
        if (target == null) target = if (sections.isEmpty()) null else sections[0]
        val sec = target ?: return
        root!!.post {
            openSection(sec)
            if (activeRows != null) activeRows!!.post { focusRow(activeRows!!, key) }
        }
    }

    // ------------------------------------------------------------ 二级分类页

    private inner class SectionPage(private val sec: Section) : Page() {
        override fun build(): View {
            val c = ctx!!
            val root = Ui.column(c)
            root.setBackgroundColor(Ui.BG)
            // 顶部返回栏
            val back = Ui.row(c)
            back.gravity = Gravity.CENTER_VERTICAL
            back.isFocusable = true
            back.id = View.generateViewId()
            back.background = Ui.round(c, Ui.FILL_2, 0f)
            Ui.padding(back, 12f, 10f, 12f, 10f)
            val backIcon = IconView(c, IconView.BACK, 22)
            backIcon.setColor(Ui.TEXT)
            back.addView(backIcon, Ui.lp(Ui.dp(c, 22f), Ui.dp(c, 22f)))
            val backText = Ui.text(c, "返回", 16f, Ui.TEXT, true)
            val btl = Ui.lp(-2, -2)
            btl.leftMargin = Ui.dp(c, 8f)
            back.addView(backText, btl)
            val head = Ui.text(c, sec.title, 18f, Ui.TEXT, true)
            head.gravity = Gravity.RIGHT
            back.addView(head, Ui.lp(0, -2, 1f))
            val paintBack = Runnable {
                val f = back.hasFocus()
                back.setBackgroundColor(if (f) Ui.FOCUS_FILL else Ui.FILL_2)
                backIcon.setColor(if (f) Ui.ON_FOCUS else Ui.TEXT)
                backText.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT)
                head.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT)
            }
            paintBack.run()
            back.onFocusChangeListener = View.OnFocusChangeListener { _, _ -> paintBack.run() }
            back.setOnClickListener { host!!.closeOverlay() }
            root.addView(back, Ui.lp(-1, Ui.dp(c, 54f)))

            val divider = View(c)
            divider.setBackgroundColor(Ui.SEPARATOR)
            root.addView(divider, Ui.lp(-1, 1))

            val scroll = FocusScrollView(c)
            scroll.isVerticalScrollBarEnabled = false
            scroll.clipToPadding = false
            val body = Ui.column(c)
            Ui.padding(body, 16f, 18f, 16f, 32f)
            val title = Ui.text(c, sec.title, 20f, Ui.TEXT, true)
            body.addView(title, Ui.lp(-1, -2))
            val note = Ui.text(c, "", 13f, Ui.TEXT_3, false)
            val nl = Ui.lp(-1, -2)
            nl.topMargin = Ui.dp(c, 6f)
            body.addView(note, nl)
            val rows = Ui.column(c)
            val rl = Ui.lp(-1, -2)
            rl.topMargin = Ui.dp(c, 14f)
            body.addView(rows, rl)
            scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
            root.addView(scroll, Ui.lp(-1, 0, 1f))

            // 记住当前二级页上下文，供 refreshRows / restoreFocus 使用
            activeSection = sec
            activeRows = rows
            activeTitle = title
            activeNote = note
            activeBack = back
            renderSection(sec, rows, title, note, back)
            back.nextFocusDownId = if (rows.childCount > 0) rows.getChildAt(0).id else back.id
            return root
        }

        override fun onShow() {
            refreshRows()
        }

        override fun focusFirst() {
            if (activeRows != null && activeRows!!.childCount > 0) activeRows!!.getChildAt(0).requestFocus()
        }
    }

    override fun onShow() {
        root!!.setBackgroundColor(Ui.BG)
        refreshEntries()
    }

    override fun focusFirst() {
        if (entryViews.isNotEmpty()) entryViews[0].requestFocus()
    }

    override fun bindNav(id: Int) {
        navId = id
        if (entryViews.isNotEmpty()) entryViews[0].nextFocusLeftId = id
    }
}
