package ink.pengfei.lvguo.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.App
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * 设计系统：颜色 / 尺寸 / 形状 / 文字 / 聚焦状态。
 *
 * TV 端采用 dp 布局，卡片随可用宽度调整，保持遥控器焦点清晰可见。
 * 所有颜色集中在这里，避免散落硬编码。
 */
object Ui {

    /** Consume the entire BACK gesture inside the top dialog, including key repeats. */
    @JvmStatic
    fun closeOnBack(dialog: Dialog) {
        val pressed = booleanArrayOf(false)
        val openedAt = android.os.SystemClock.uptimeMillis()
        dialog.setOnKeyListener { _, key, event ->
            // 返回键：标准 BACK 之外，部分投影/盒子遥控器的返回发的是 ESC 或手柄 B 键
            if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_ESCAPE && key != KeyEvent.KEYCODE_BUTTON_B) return@setOnKeyListener false
            // An event from the gesture that opened this dialog must not close it.
            if (event.downTime < openedAt) return@setOnKeyListener true
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) pressed[0] = true
            if (event.action == KeyEvent.ACTION_UP) {
                val close = pressed[0] && !event.isCanceled
                pressed[0] = false
                if (close) dialog.dismiss()
            }
            true
        }
    }

    // ========================================================================
    //  主题 / 调色板
    //  颜色不再是 final —— 它们是「当前主题」的快照，由 applyTheme() 从深色 /
    //  浅色两套调色板填充。所有页面在 build() 时读这些字段，切主题后 Activity
    //  recreate()，视图整棵重建即完成换肤。单一数据源，避免散落硬编码。
    //
    //  命名沿用旧名（BG/SURFACE/PRIMARY/TEXT…）以兼容既有 184 处调用；
    //  另按 Apple HIG 语义补充别名（LABEL/SEPARATOR/FILL/GROUPED_BG…）。
    //  品牌绿分两个角色：PRIMARY 作填充/描边（亮绿），ACCENT_TEXT 作强调文字
    //  （深底用亮绿、浅底压深到对比达标），ON_ACCENT 是落在 PRIMARY 填充上的墨色。
    // ========================================================================

    const val MODE_SYSTEM = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2
    const val MODE_SCHEDULE = 3

    /** TV 默认浅色（白天用深色太暗）；晚上想要深色可选「按时间段」。 */
    private const val DEFAULT_MODE = MODE_LIGHT

    /** 旧版本的暗色时间段预设（起始小时, 结束小时）：只用于把老设置迁移成自由时分。 */
    private val LEGACY_DARK_WINDOWS = arrayOf(
        intArrayOf(18, 7), intArrayOf(19, 7), intArrayOf(20, 7), intArrayOf(21, 7), intArrayOf(22, 6)
    )

    /** 深色时间段默认 19:00 – 次日 07:00（存「一天中的第几分钟」，可设任意时分）。 */
    private const val DEFAULT_DARK_START = 19 * 60
    private const val DEFAULT_DARK_END = 7 * 60

    /** 「按时间段」的结果在一次运行里只算一次：用着用着到点了也不切换，下次启动才按新时间生效。 */
    private var scheduledDark: Boolean? = null

    @JvmField var currentMode = DEFAULT_MODE
    @JvmField var isDark = true

    // ---- 背景层
    @JvmField var BG = 0xFF0D1110.toInt()
    @JvmField var BG_RAIL = 0xFF0D1110.toInt()
    @JvmField var GROUPED_BG = 0xFF0D1110.toInt()
    @JvmField var SURFACE = 0xFF1A1F1D.toInt()
    @JvmField var SURFACE_2 = 0xFF242B28.toInt()
    @JvmField var SURFACE_3 = 0xFF2F3833.toInt()
    @JvmField var ELEVATED = 0xFF1A1F1D.toInt()

    // ---- 填充 / 分隔（iOS systemFill / separator 语义）
    @JvmField var FILL = 0x1FFFFFFF.toInt()
    @JvmField var FILL_2 = 0x14FFFFFF.toInt()
    @JvmField var SEPARATOR = 0x1FFFFFFF.toInt()

    // ---- 强调色
    @JvmField var PRIMARY = 0xFFC6ED92.toInt()        // 品牌绿：填充 / 聚焦描边 / 进度
    @JvmField var PRIMARY_DIM = 0xFF9CBF6D.toInt()
    @JvmField var ACCENT_TEXT = 0xFFC6ED92.toInt()    // 可读的强调文字（浅色主题会压深）
    @JvmField var TINT_PRIMARY = 0x24C6ED92.toInt()   // 强调色淡洗底
    @JvmField var ON_ACCENT = 0xFF14200B.toInt()      // 落在 PRIMARY 填充上的墨色
    @JvmField var ACCENT = 0xFFB8D9CE.toInt()         // 次强调（青瓷）
    @JvmField var GOLD = 0xFFE8B65A.toInt()           // 仅用于榜单名次

    // ---- 文字（label 四级）
    @JvmField var TEXT = 0xFFF5F7F6.toInt()
    @JvmField var TEXT_2 = 0xFFBFC8C4.toInt()
    @JvmField var TEXT_3 = 0xFF8A938F.toInt()
    @JvmField var TEXT_4 = 0xFF6E756F.toInt()

    // ---- 骨架屏占位块
    @JvmField var SKELETON = 0xFF252929.toInt()

    // ---- tvOS 焦点语言：聚焦元素变成实心高亮（深色主题白底黑字，浅色主题黑底白字）
    // 手机版：焦点态用淡色底 + 品牌色文字（等同选中态），不再用 TV 的实心反色块。
    // 触屏点击后 View 会保留焦点，实心高亮会在手机上一直亮着，故统一改成柔和强调。
    @JvmField var FOCUS_FILL = 0x24C6ED92.toInt()
    @JvmField var ON_FOCUS = 0xFF1C9A47.toInt()
    @JvmField var FOCUS_RING = 0xFFFFFFFF.toInt()

    // ---- 尺寸
    /** 手机版：左侧导航已移除，内容区占满宽度，底部导航高度见 BOTTOM_NAV_H。 */
    @JvmField val RAIL_W = 0
    @JvmField val RAIL_OPEN_W = 0
    /** 手机版底部导航栏高度（dp）。 */
    @JvmField val BOTTOM_NAV_H = 56
    /** 手机竖屏两列海报卡片尺寸。 */
    @JvmField val CARD_W = 156
    @JvmField val CARD_H = 208
    /** 网格卡片按手机竖屏双列排布（横滑行仍用 CARD_W/H 的大卡片）。 */
    @JvmField val GRID_CARD_W = 130
    @JvmField val GRID_CARD_H = 174

    /** 卡片剧名显示行数（1~3），设置页控制；PosterCard 构造时读取。 */
    @JvmField var cardTitleLines = 1

    @JvmStatic
    fun loadCardTitleLines(c: Context) {
        cardTitleLines = max(1, min(3, App.prefs().getInt("card_title_lines", 1)))
    }

    // ------------------------------------------------------------ 主题切换

    /** 读持久化的主题模式（默认浅色）。 */
    @JvmStatic
    fun savedMode(): Int = App.prefs().getInt("theme_mode", DEFAULT_MODE)

    /** 老版本存的是预设编号 dark_window：第一次读取时换算成开始 / 结束分钟数，用户原来的选择不丢。 */
    private fun migrateDarkWindow() {
        val p = App.prefs()
        if (p.contains("dark_start") || !p.contains("dark_window")) return
        val i = max(0, min(LEGACY_DARK_WINDOWS.size - 1, p.getInt("dark_window", 1)))
        p.edit().putInt("dark_start", LEGACY_DARK_WINDOWS[i][0] * 60)
            .putInt("dark_end", LEGACY_DARK_WINDOWS[i][1] * 60)
            .remove("dark_window").apply()
    }

    @JvmStatic
    fun darkStart(): Int {
        migrateDarkWindow()
        return App.prefs().getInt("dark_start", DEFAULT_DARK_START)
    }

    @JvmStatic
    fun darkEnd(): Int {
        migrateDarkWindow()
        return App.prefs().getInt("dark_end", DEFAULT_DARK_END)
    }

    @JvmStatic
    fun darkWindowLabel(): String = timeRange(darkStart(), darkEnd())

    /** 「21:30」这样的时间（参数是一天中的第几分钟）。 */
    @JvmStatic
    fun clock(minute: Int): String {
        var m = ((minute % 1440) + 1440) % 1440
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
    }

    /** 时间段文字：结束早于（或等于）开始时表示跨到第二天，例如「21:30 – 次日 07:00」。 */
    @JvmStatic
    fun timeRange(start: Int, end: Int): String =
        clock(start) + " – " + (if (end <= start) "次日 " else "") + clock(end)

    /** 用户主动改了时间段：重新计算（这是用户的操作，不算「使用中自动切换」）。 */
    @JvmStatic
    fun saveDarkWindow(start: Int, end: Int) {
        App.prefs().edit().putInt("dark_start", ((start % 1440) + 1440) % 1440)
            .putInt("dark_end", ((end % 1440) + 1440) % 1440)
            .remove("dark_window").apply()
        scheduledDark = null
    }

    private fun inDarkWindow(): Boolean {
        val c = Calendar.getInstance()
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val s = darkStart()
        val e = darkEnd()
        if (s == e) return false
        return if (s > e) m >= s || m < e else m >= s && m < e
    }

    @JvmStatic
    fun saveMode(mode: Int) {
        scheduledDark = null
        App.prefs().edit().putInt("theme_mode", mode).apply()
    }

    /** 把三态模式解析成「是否深色」。跟随系统时读 uiMode 的夜间标志（未知时默认深色）。 */
    @JvmStatic
    fun resolveDark(c: Context, mode: Int): Boolean {
        if (mode == MODE_LIGHT) return false
        if (mode == MODE_DARK) return true
        if (mode == MODE_SCHEDULE) {
            if (scheduledDark == null) scheduledDark = inDarkWindow()
            return scheduledDark ?: false
        }
        val night = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return night != Configuration.UI_MODE_NIGHT_NO
    }

    /**
     * 手机版：非播放页统一走透明沉浸状态栏 / 虚拟导航栏（红果式 edge-to-edge）。
     * 内容铺到系统栏下，状态栏与导航栏透明，图标颜色随主题深浅。
     * 注意：调用页需自行给顶部内容加 statusBarHeight 的 padding，避免文字被状态栏压住。
     */
    @JvmStatic
    fun applyEdgeToEdge(activity: Activity) {
        applyEdgeToEdge(activity, !isDark)
    }

    /** lightIcons=true 时系统栏用深色图标（适合浅色背景）；深色背景传 false 用浅色图标。 */
    @JvmStatic
    fun applyEdgeToEdge(activity: Activity?, lightIcons: Boolean) {
        if (activity == null) return
        val w = activity.window ?: return
        w.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        // 只布局到系统栏下，不隐藏它们：状态栏、导航栏正常显示且透明
        var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        if (lightIcons && Build.VERSION.SDK_INT >= 23) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        if (lightIcons && Build.VERSION.SDK_INT >= 26) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        @Suppress("DEPRECATION")
        w.decorView.systemUiVisibility = flags
        if (Build.VERSION.SDK_INT >= 21) {
            w.statusBarColor = Color.TRANSPARENT
            w.navigationBarColor = Color.TRANSPARENT
        }
    }

    /**
     * 播放页：状态栏与导航栏正常显示、不透明、不沉浸（内容不铺到系统栏下）。
     * 有三键导航的设备会正常占位显示，不会被隐藏。
     */
    @JvmStatic
    fun applyOpaqueSystemBars(activity: Activity?) {
        if (activity == null) return
        val w = activity.window ?: return
        w.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        // 只保留 LAYOUT_STABLE：不设置 LAYOUT_FULLSCREEN / LAYOUT_HIDE_NAVIGATION，也不隐藏系统栏
        @Suppress("DEPRECATION")
        w.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        if (Build.VERSION.SDK_INT >= 21) {
            w.statusBarColor = Color.BLACK
            w.navigationBarColor = Color.BLACK
        }
    }

    /** 状态栏高度（px），用于顶部内容避让。 */
    @JvmStatic
    fun statusBarHeight(c: Context): Int {
        val id = c.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) c.resources.getDimensionPixelSize(id) else dp(c, 24f)
    }

    /** 虚拟导航栏高度（px），底部导航区需要额外让出这段，避免被系统栏盖住。 */
    @JvmStatic
    fun navBarHeight(c: Context): Int {
        val id = c.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) c.resources.getDimensionPixelSize(id) else 0
    }

    /** 在建视图之前调用：按持久化模式把调色板装入上面的字段。 */
    @JvmStatic
    fun applyTheme(c: Context) {
        // 每次重建调色板都重算「按时间段」缓存，避免跨过深色窗口起点后一直停在旧状态
        scheduledDark = null
        currentMode = savedMode()
        isDark = resolveDark(c, currentMode)
        if (isDark) loadDark() else loadLight()
    }

    /**
     * 强制深色调色板，不改持久化模式。给始终 on-dark 的界面用（播放器叠在黑底视频上，
     * 浅色文字才看得见）。返回这类界面后，承载页应在 onResume 里重新 applyTheme() 恢复。
     */
    @JvmStatic
    fun applyDark() {
        isDark = true
        loadDark()
    }

    /** tvOS 风深色：近黑背景 + 分层 surface + 亮品牌绿。 */
    private fun loadDark() {
        // 与 lvguo-mobile 的 LvguoColors.dark 对齐
        BG = 0xFF070A09.toInt(); BG_RAIL = 0xFF070A09.toInt(); GROUPED_BG = 0xFF070A09.toInt()
        SURFACE = 0xFF191E1C.toInt(); SURFACE_2 = 0xFF1E2421.toInt(); SURFACE_3 = 0xFF252C28.toInt()
        ELEVATED = 0xFF191E1C.toInt()
        FILL = 0x33FFFFFF.toInt(); FILL_2 = 0x1EFFFFFF.toInt(); SEPARATOR = 0x1FFFFFFF.toInt()
        PRIMARY = 0xFF9BE868.toInt(); PRIMARY_DIM = 0xFF75B84C.toInt(); ACCENT_TEXT = 0xFFA6EF76.toInt()
        TINT_PRIMARY = 0x299BE868.toInt(); ON_ACCENT = 0xFF0A1D0D.toInt()
        ACCENT = 0xFF9BA8A1.toInt(); GOLD = 0xFFE8B65A.toInt()
        TEXT = 0xFFF5F8F6.toInt(); TEXT_2 = 0xFF9BA8A1.toInt(); TEXT_3 = 0xFF64716A.toInt(); TEXT_4 = 0xFF4E5A53.toInt()
        SKELETON = 0xFF171B19.toInt()
        // 手机版：焦点态 = 淡绿底 + 亮绿字，不用 TV 的实心反色块
        FOCUS_FILL = TINT_PRIMARY; ON_FOCUS = ACCENT_TEXT; FOCUS_RING = PRIMARY
    }

    /** iOS 系统浅色：分组灰底 + 纯白卡面 + 压深的品牌绿。 */
    private fun loadLight() {
        // 与 lvguo-mobile 的 LvguoColors.light 对齐
        BG = 0xFFEEF3F1.toInt(); BG_RAIL = 0xFFEAF0EE.toInt(); GROUPED_BG = 0xFFEAF0EE.toInt()
        SURFACE = 0xFFFFFFFF.toInt(); SURFACE_2 = 0xFFF4F7F5.toInt(); SURFACE_3 = 0xFFE6EDE9.toInt()
        ELEVATED = 0xFFFFFFFF.toInt()
        FILL = 0x184A5D54.toInt(); FILL_2 = 0x0E4A5D54.toInt(); SEPARATOR = 0x14182820.toInt()
        PRIMARY = 0xFF15A352.toInt(); PRIMARY_DIM = 0xFF5CC782.toInt(); ACCENT_TEXT = 0xFF108442.toInt()
        TINT_PRIMARY = 0x1F15A352.toInt(); ON_ACCENT = 0xFFFFFFFF.toInt()
        ACCENT = 0xFF53635B.toInt(); GOLD = 0xFFB07A14.toInt()
        TEXT = 0xFF0C1511.toInt(); TEXT_2 = 0xFF53635B.toInt(); TEXT_3 = 0xFF8A9991.toInt(); TEXT_4 = 0xFFAAB6AF.toInt()
        SKELETON = 0xFFE1E8E4.toInt()
        FOCUS_FILL = TINT_PRIMARY; ON_FOCUS = ACCENT_TEXT; FOCUS_RING = PRIMARY
    }

    /** 把一个不透明 RGB 色套上指定 8-bit alpha（高位），用于半透明叠层随主题走。 */
    @JvmStatic
    fun alpha(rgb: Int, a: Int): Int = (rgb and 0x00FFFFFF) or (a shl 24)

    @JvmStatic
    fun dp(c: Context, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.resources.displayMetrics).toInt()

    @JvmStatic
    fun dp(v: View, value: Float): Int = dp(v.context, value)

    private var sSysDensity = -1f
    private var sSysScaledDensity = -1f
    private var sSysDensityDpi = -1

    /** 手机版：Manifest 已锁竖屏，不再强制横屏。保留方法名以兼容所有调用点。 */
    @JvmStatic
    fun enforceLandscape(activity: Activity) {}

    /** 手机版：使用系统密度，不做 TV 960×540dp 基准缩放。 */
    @JvmStatic
    fun adaptScreen(activity: Activity) {}

    // ------------------------------------------------------------ 形状

    @JvmStatic
    fun round(c: Context, color: Int, radiusDp: Float): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(c, radiusDp).toFloat()
        return d
    }

    @JvmStatic
    fun roundStroke(c: Context, color: Int, radiusDp: Float, strokeColor: Int, strokeDp: Float): GradientDrawable {
        val d = round(c, color, radiusDp)
        d.setStroke(dp(c, strokeDp), strokeColor)
        return d
    }

    @JvmStatic
    fun focusRing(c: Context, hot: Boolean): GradientDrawable =
        roundStroke(c, if (hot) SURFACE_2 else 0x00000000, 12f, if (hot) PRIMARY else 0x00000000, 2f)

    /** 顶部到底部的黑色渐变遮罩（用于 Hero 文字可读性） */
    @JvmStatic
    fun scrimBottom(c: Context): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.BOTTOM_TOP,
        intArrayOf(0xF20B0E11.toInt(), 0xCC0B0E11.toInt(), 0x400B0E11.toInt(), 0x000B0E11.toInt())
    )

    @JvmStatic
    fun scrimLeft(c: Context): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(0xF20B0E11.toInt(), 0xE00B0E11.toInt(), 0x800B0E11.toInt(), 0x000B0E11.toInt())
    )

    @JvmStatic
    fun pill(c: Context, color: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(c, 100f).toFloat()
        return d
    }

    // ------------------------------------------------------------ 文字

    @JvmStatic
    fun text(c: Context, s: String?, sizeSp: Float, color: Int, bold: Boolean): TextView {
        val t = TextView(c)
        t.setText(if (s == null) "" else s)
        t.setTextSize(sizeSp)
        t.setTextColor(color)
        t.setIncludeFontPadding(false)
        t.typeface = Typeface.defaultFromStyle(if (bold) Typeface.BOLD else Typeface.NORMAL)
        if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
        t.setLineSpacing(dp(c, 5f).toFloat(), 1f)
        return t
    }

    @JvmStatic
    fun ellipsis(c: Context, s: String?, sizeSp: Float, color: Int, maxLines: Int): TextView {
        val t = text(c, s, sizeSp, color, false)
        t.maxLines = maxLines
        t.ellipsize = TextUtils.TruncateAt.END
        return t
    }

    @JvmStatic
    fun icon(view: TextView, type: Int, color: Int, size: Int) {
        val drawable = IconDrawable(type, color)
        val px = dp(view, size.toFloat())
        drawable.setBounds(0, 0, px, px)
        view.setCompoundDrawables(drawable, null, null, null)
        view.compoundDrawablePadding = dp(view, 8f)
    }

    /** Keep a button's pictogram and label in the same foreground color in every state. */
    private class ActionText(context: Context) : TextView(context) {
        var centerGroup = false   // true：图标+文字作为一组整体居中（而不是图标贴最左、文字单独居中）

        override fun setTextColor(color: Int) {
            super.setTextColor(color)
            tintIcons(this, color)
        }

        override fun setCompoundDrawables(left: Drawable?, top: Drawable?, right: Drawable?, bottom: Drawable?) {
            super.setCompoundDrawables(left, top, right, bottom)
            tintIcons(this, currentTextColor)
        }

        override fun onDraw(canvas: Canvas) {
            val d = compoundDrawables
            if (centerGroup && d[0] != null && text != null) {
                val textW = paint.measureText(text.toString())
                val content = d[0].intrinsicWidth + compoundDrawablePadding + textW
                val avail = width - paddingLeft - paddingRight
                val shift = max(0f, (avail - content) / 2f)
                if (shift > 0f) {
                    canvas.save()
                    canvas.translate(shift, 0f)
                    super.onDraw(canvas)
                    canvas.restore()
                    return
                }
            }
            super.onDraw(canvas)
        }
    }

    /** 图标紧挨文字、整组居中的动作按钮（手机验证码登录用）。 */
    @JvmStatic
    fun actionCentered(c: Context, label: String?, type: Int, primary: Boolean): TextView {
        val v = action(c, label, type, primary)
        if (v is ActionText) v.centerGroup = true
        v.gravity = Gravity.START or Gravity.CENTER_VERTICAL   // 文字左对齐紧贴图标，整组由 onDraw 居中
        return v
    }

    @JvmStatic
    fun tintIcons(view: TextView, color: Int) {
        for (drawable in view.compoundDrawables) if (drawable is IconDrawable) drawable.setColor(color)
    }

    @JvmStatic
    fun buttonState(view: TextView, focused: Boolean, selected: Boolean) {
        val c = view.context
        if (focused || view.scaleX != 1f) focus(view)   // 按钮聚焦不缩放
        view.background = pill(c, if (focused) FOCUS_FILL else if (selected) TINT_PRIMARY else FILL_2)
        val foreground = if (focused) ON_FOCUS else if (selected) ACCENT_TEXT else TEXT
        view.setTextColor(foreground)
        tintIcons(view, foreground)
        view.typeface = Typeface.defaultFromStyle(if (focused || selected) Typeface.BOLD else Typeface.NORMAL)
    }

    /**
     * 可选中块的统一画法（选集格子、页签、筛选胶囊、键盘键…）：
     * 静止=淡底+正文色；选中=品牌色淡底+品牌色粗体；聚焦=实心高亮+反色粗体。
     */
    @JvmStatic
    fun tile(v: TextView, focused: Boolean, selected: Boolean, radiusDp: Float) {
        val c = v.context
        v.background = round(c, if (focused) FOCUS_FILL else if (selected) TINT_PRIMARY else FILL_2, radiusDp)
        v.setTextColor(if (focused) ON_FOCUS else if (selected) ACCENT_TEXT else TEXT)
        v.typeface = Typeface.defaultFromStyle(if (focused || selected) Typeface.BOLD else Typeface.NORMAL)
        tintIcons(v, v.currentTextColor)
    }

    @JvmStatic
    fun action(c: Context, label: String?, type: Int, primary: Boolean): TextView {
        val view = ActionText(c)
        view.setText(label)
        view.setTextSize(14f)
        view.setIncludeFontPadding(false)
        view.typeface = Typeface.defaultFromStyle(Typeface.NORMAL)
        view.isSingleLine = true
        view.ellipsize = TextUtils.TruncateAt.END
        view.gravity = Gravity.CENTER
        view.isFocusable = true
        view.minHeight = dp(c, 44f)
        padding(view, 20f, 0f, 20f, 0f)
        if (type >= 0) icon(view, type, TEXT, 18) else view.setCompoundDrawables(null, null, null, null)
        buttonState(view, false, false)
        view.setOnFocusChangeListener { _, has -> buttonState(view, has, false) }
        return view
    }

    // ------------------------------------------------------------ 聚焦状态

    /** 统一清理焦点变换状态；焦点只通过描边、实底和标题字重表达，不放大或浮起。 */
    @JvmStatic
    fun focus(v: View) {
        v.animate().cancel()
        v.scaleX = 1f
        v.scaleY = 1f
        v.translationZ = 0f
    }

    /** 是否在弹窗（而不是 Activity 主窗口）里。 */
    private fun inDialog(v: View): Boolean {
        var c: Context = v.context
        while (c is ContextWrapper && c !is Activity) c = c.baseContext ?: break
        return c is Activity && v.rootView !== c.window.decorView
    }

    /** 页面进入：从 (dx, dy) dp 处淡入滑到原位。 */
    @JvmStatic
    fun enter(v: View, dxDp: Float, dyDp: Float, ms: Long) {
        v.animate().cancel()
        v.alpha = 0f
        v.translationX = dp(v.context, dxDp).toFloat()
        v.translationY = dp(v.context, dyDp).toFloat()
        v.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(ms).withLayer()   // 硬件层：低配机也顺滑
            .setInterpolator(DecelerateInterpolator(2f)).start()
    }

    /** 弹窗出现：从 94% 放大到 100% 并淡入。 */
    @JvmStatic
    fun popIn(v: View) {
        v.alpha = 0f
        v.scaleX = .94f
        v.scaleY = .94f
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200).withLayer()
            .setInterpolator(DecelerateInterpolator(2f)).start()
    }

    // ------------------------------------------------------------ 常用容器

    @JvmStatic
    fun column(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.orientation = LinearLayout.VERTICAL
        return l
    }

    @JvmStatic
    fun row(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }

    @JvmStatic
    fun spacer(c: Context): View = View(c)

    @JvmStatic
    fun lp(w: Int, h: Int): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h)

    @JvmStatic
    fun lp(w: Int, h: Int, weight: Float): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h, weight)

    /** 加一层点击/聚焦都无反馈的透明层（用于占位） */
    @JvmStatic
    fun blank(c: Context): View {
        val v = View(c)
        v.setBackgroundColor(Color.TRANSPARENT)
        return v
    }

    @JvmStatic
    fun hide(v: View?) {
        if (v != null) v.visibility = View.GONE
    }

    @JvmStatic
    fun show(v: View?) {
        if (v != null) v.visibility = View.VISIBLE
    }

    @JvmStatic
    fun padding(v: View, l: Float, t: Float, r: Float, b: Float) {
        v.setPadding(dp(v, l), dp(v, t), dp(v, r), dp(v, b))
    }

    @JvmStatic
    fun margin(v: View, l: Float, t: Float, r: Float, b: Float) {
        val p = v.layoutParams
        if (p is ViewGroup.MarginLayoutParams) {
            p.setMargins(dp(v, l), dp(v, t), dp(v, r), dp(v, b))
            v.layoutParams = p
        }
    }
}
