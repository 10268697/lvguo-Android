package ink.pengfei.lvguo.ui

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Intent
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.FocusFinder
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.PlaybackHostActivity
import ink.pengfei.lvguo.R
import ink.pengfei.lvguo.care.RestActivity
import ink.pengfei.lvguo.care.RestMode
import ink.pengfei.lvguo.core.CoreUpdateManager
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.media.PlaybackWarmup
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.LibrarySync
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.ui.page.DetailPage
import ink.pengfei.lvguo.ui.page.FilterPage
import ink.pengfei.lvguo.ui.page.HomePage
import ink.pengfei.lvguo.ui.page.SearchPage
import ink.pengfei.lvguo.ui.page.SettingsPage
import ink.pengfei.lvguo.ui.widget.CoverBackdrop
import ink.pengfei.lvguo.ui.widget.HScrollRow
import ink.pengfei.lvguo.ui.widget.LoginPrompt
import ink.pengfei.lvguo.ui.widget.PosterCard
import ink.pengfei.lvguo.ui.widget.ResumePrompt
import ink.pengfei.lvguo.ui.widget.TvDialog
import ink.pengfei.lvguo.ui.widget.UsageConsent
import ink.pengfei.lvguo.update.UpdateManager
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * 唯一的主 Activity。左侧竖排导航 + 右侧页面，详情页以全屏覆盖层的形式压栈。
 *
 * 导航采用「焦点即切换」：焦点落到哪个导航项就切到哪个页面，不需要按确认键。
 * 这是电视上最省操作的做法 —— 从内容区按左回到导航只需一次按键。
 */
class RootActivity : PlaybackHostActivity() {

    companion object {
        // 导航：首页 / 榜单 / 分类 / 搜索 / 我的 / 设置（历史与收藏并入「我的」）
        const val TAB_HOME = 0
        const val TAB_RANK = 1
        const val TAB_FILTER = 2
        const val TAB_SEARCH = 3
        const val TAB_FAVORITES = 4
        const val TAB_HISTORY = TAB_FAVORITES
        const val TAB_ME = TAB_FAVORITES
        const val TAB_MINE = 5

        /** 直接打开刷剧播放器的导航动作，不对应 mPages 页面。 */
        const val TAB_FEED = 6

        // 左侧导航：首页 / 刷剧 / 榜单 / 分类 / 我的 / 设置；搜索和手机遥控是首页右上角的按钮
        private val NAV_TITLES = arrayOf("首页", "刷剧", "榜单", "分类", "我的", "设置")
        private val NAV_TABS = intArrayOf(TAB_HOME, TAB_FEED, TAB_RANK, TAB_FILTER, TAB_ME, TAB_MINE)
        private val NAV_ICONS = intArrayOf(
            IconView.HOME, IconView.DISCOVER, IconView.RANK, IconView.FILTER, IconView.USER, IconView.SETTING
        )

        private var sCurrent = WeakReference<RootActivity>(null)

        /** 当前打开的主界面（手机改电视设置时用来原地生效），可能为空。 */
        @JvmStatic
        fun current(): RootActivity? = sCurrent.get()

        /** 导航文字（图标下方两个字），可在 设置 → 外观 关掉。 */
        @JvmStatic
        fun railLabels(): Boolean = App.prefs().getBoolean("rail_labels", true)

        private fun isDescendant(parent: View?, child: View?): Boolean {
            if (parent == null || child == null) return false
            var cur: View? = child
            while (cur != null) {
                if (cur === parent) return true
                cur = cur.parent as? View
            }
            return false
        }

        private fun horizontalAncestor(view: View?): HorizontalScrollView? {
            var current = view
            while (current != null) {
                if (current is HorizontalScrollView) return current
                current = current.parent as? View
            }
            return null
        }

        /** 页面对应的导航项：搜索页没有自己的导航项，算作「首页」。 */
        private fun navIndex(tab: Int): Int = if (tab == TAB_SEARCH) TAB_HOME else tab
    }

    private var mRoot: FrameLayout? = null
    private var mCoverBackdrop: CoverBackdrop? = null
    private var mContent: FrameLayout? = null

    /** 播放是否处于全屏态：全屏时底部导航隐藏、内容区留白归零。 */
    private var playbackFullscreen = false
    private var mOverlay: FrameLayout? = null
    private var mRail: LinearLayout? = null

    private val mNavItems = ArrayList<NavItem>()
    private val mPages = arrayOfNulls<Page>(TAB_FEED + 1)
    private val mHorizontalFocus = WeakHashMap<HorizontalScrollView, WeakReference<View>>()
    private val mPageFocus = WeakHashMap<Page, WeakReference<View>>()
    private var mCur = -1

    /** 搜索页键盘设置改过：下次进搜索页时重建页面。 */
    private var mSearchDirty = false
    private var mResumed = false

    private var mDetail: DetailPage? = null
    private var mFocusBeforeOverlay: View? = null
    private var mRestoreOverlayPosition: Runnable? = null
    private var mExitDialog: Dialog? = null
    private var startupFrameDrawn = false
    private var loginPromptChecked = false

    // ------------------------------------------------------------ 生命周期

    override fun onCreate(b: Bundle?) {
        sCurrent = WeakReference(this)
        super.onCreate(b)
        if (RestMode.enforce(this)) {
            StartupGate.drawn()
            return
        }   // 强制休息时段内：不进入正常界面
        try {
            UpdateManager.cleanup(this)
        } catch (ignored: Throwable) {
        }
        Ui.applyTheme(this)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ui.BG))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersive()
        Session.listen(sessionWatcher)
        if (App.prefs().getBoolean("usage_consent", false)) enterApplication()
        else UsageConsent.show(this, Runnable { enterApplication() })
    }

    // 会话变化（退出登录 / 续期失败）：原地刷新当前页，不强制踢回登录页
    private val sessionWatcher = Runnable {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (mCur >= 0 && mCur < mPages.size && mPages[mCur] != null) mPages[mCur]!!.onShow()
            if (!Session.loggedIn() && Session.wasExpired()) {
                toast("登录已过期，当前以游客模式继续观看")
            }
        }
    }

    private fun enterApplication() {
        if (isFinishing || isDestroyed || mRoot != null) return
        LibrarySync.preloadHistory()
        buildShell()
        Browse.preloadFilters()
        switchTab(TAB_HOME, true)
        focusNav(TAB_HOME)
        // 导航默认收起：启动后把焦点交给内容区（首页数据到达后会再落到第一张卡）。
        mPages[TAB_HOME]!!.focusFirst()
        reportStartupDrawn()
        maybeShowLoginPrompt()
        // 启动续播：上次没看完的剧（弹窗询问 / 直接续播 / 不提示，见设置 → 播放）
        // 强制休息结束回到首页时不续播（需求：休息结束不自动恢复之前的视频）
        if (!intent.getBooleanExtra(RestActivity.EXTRA_AFTER_REST, false)) {
            mRoot!!.post {
                ResumePrompt.afterHistoryReady(
                    this,
                    ResumePrompt.CanShow { mResumed && mCur == TAB_HOME && !isOverlayOpen() && !RestMode.isResting() }
                )
            }
        }
    }

    private fun maybeShowLoginPrompt() {
        if (loginPromptChecked || mRoot == null || isFinishing || isDestroyed) return
        if (Session.loggedIn() || RestMode.isResting()) return
        if (!App.prefs().getBoolean("usage_consent", false)) return
        loginPromptChecked = true
        mRoot!!.post {
            if (mResumed && !isFinishing && !Session.loggedIn() && !RestMode.isResting()) {
                LoginPrompt.showIfFirstVisit(this, Runnable {
                    if (mCur == TAB_HOME && mPages[TAB_HOME] != null) mPages[TAB_HOME]!!.focusFirst()
                })
            }
        }
    }

    /** 首页首帧真正上屏时通知启动页；之前已出过画（进程还活着）时 onResume 直接放行。 */
    private fun reportStartupDrawn() {
        val decor = window.decorView
        decor.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val observer = decor.viewTreeObserver
                if (observer.isAlive()) observer.removeOnPreDrawListener(this)
                startupFrameDrawn = true
                StartupGate.drawn()
                return true
            }
        })
    }

    /** 停在首页等界面（没在看剧）时，到了休息开始时间直接进入休息页，不需要倒计时。 */
    private val mainHandler = Handler(Looper.getMainLooper())
    private val restWatch = object : Runnable {
        override fun run() {
            mainHandler.removeCallbacks(this)
            if (isFinishing) return
            if (RestMode.enforce(this@RootActivity)) return
            mainHandler.postDelayed(this, 15_000L)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    override fun onResume() {
        super.onResume()
        Ui.enforceLandscape(this)
        mResumed = true
        if (RestMode.enforce(this)) return
        if (startupFrameDrawn) StartupGate.drawn()
        restWatch.run()
        maybeShowLoginPrompt()
        // 播放器会把全局调色板强制成深色；返回后恢复 App 选定的主题，后续新建的视图才一致。
        Ui.applyTheme(this)
        applyImmersive() // 从独立播放页返回时按当前页重建系统栏，杜绝状态栏残留隐藏
        for (it in mNavItems) paintNav(it, it.index == navIndex(mCur))

        // 在后台期间登录失效了：直接回扫码页；否则距上次续期太久就补一次续期
        if (Session.loggedIn()) {
            LibrarySync.keepAliveIfStale()
            LibrarySync.pull()
        }
        // 检查更新：打开首页同时检查安装包升级与单文件 Core 热更新（均在后台执行，不阻塞首帧）
        try {
            window.decorView.post {
                try {
                    if (!isFinishing && !RestMode.isResting()) {
                        UpdateManager.onHomeResume(this)
                        CoreUpdateManager.onHomeResume(this)
                    }
                } catch (ignored: Throwable) {
                }
            }
        } catch (ignored: Throwable) {
        }
    }

    /** 手机版系统栏统一入口：刷剧页普通状态栏/导航栏（非沉浸）；其它页面 edge-to-edge 透明沉浸。 */
    private fun applyImmersive() {
        val feed = mCur == TAB_FEED
        if (feed) Ui.applyOpaqueSystemBars(this) else Ui.applyEdgeToEdge(this)
        // 刷剧页是非沉浸系统栏：系统已经把内容区放到状态栏下沿、导航栏上沿，必须把为沉浸模式
        // 预留的 statusBarHeight / navBarHeight 收回，否则上下都会多让一段、露出浅色底形成白条。
        // 其它页面走透明沉浸，内容铺到系统栏下，仍需保留这两段避让图标。
        val content = mContent
        if (content != null && content.layoutParams is FrameLayout.LayoutParams) {
            val lp = content.layoutParams as FrameLayout.LayoutParams
            val top = if (feed) 0 else Ui.statusBarHeight(this)
            val bottom = if (playbackFullscreen) 0 else Ui.dp(this, Ui.BOTTOM_NAV_H.toFloat()) + (if (feed) 0 else Ui.navBarHeight(this))
            if (lp.topMargin != top || lp.bottomMargin != bottom) {
                lp.topMargin = top
                lp.bottomMargin = bottom
                content.layoutParams = lp
            }
        }
        // 覆盖层整页同样让出状态栏：与 mContent 保持一致，杜绝二级页返回栏/标题钻进状态栏
        val overlay = mOverlay
        if (overlay != null && overlay.layoutParams is FrameLayout.LayoutParams) {
            val olp = overlay.layoutParams as FrameLayout.LayoutParams
            val top = Ui.statusBarHeight(this)
            if (olp.topMargin != top) {
                olp.topMargin = top
                overlay.layoutParams = olp
            }
        }
        // 底部导航栏同理：沉浸时向下延伸 navBarHeight 盖住透明导航栏保持颜色连贯；
        // 刷剧页非沉浸时收回，避免菜单栏与虚拟导航键之间露出一条白带。
        val rail = mRail
        if (rail != null && rail.layoutParams != null) {
            val navH = if (feed) 0 else Ui.navBarHeight(this)
            rail.setPadding(rail.paddingLeft, rail.paddingTop, rail.paddingRight, navH)
            val rp = rail.layoutParams
            val railH = Ui.dp(this, Ui.BOTTOM_NAV_H.toFloat()) + navH
            if (rp.height != railH) {
                rp.height = railH
                rail.layoutParams = rp
            }
        }
    }

    private fun buildShell() {
        val root = FrameLayout(this)
        mRoot = root
        root.setBackgroundColor(Ui.BG)
        mCoverBackdrop = CoverBackdrop(this)
        root.addView(mCoverBackdrop, FrameLayout.LayoutParams(-1, -1))

        val content = FrameLayout(this)
        mContent = content
        content.id = View.generateViewId()
        content.clipChildren = false

        val contentLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        // 手机版：顶部让出状态栏、底部让出「自己的导航 + 系统导航栏」；封面背景铺满全屏做沉浸效果
        contentLp.topMargin = Ui.statusBarHeight(this)
        contentLp.bottomMargin = Ui.dp(this, Ui.BOTTOM_NAV_H.toFloat()) + Ui.navBarHeight(this)
        root.addView(content, contentLp)

        // 手机版：不需要左侧渐变遮罩，底部导航固定在屏幕底部
        mRailScrim = View(this)
        mRailScrim.alpha = 0f

        val rail = buildRail()
        mRail = rail
        // 手机版：底部导航背景延伸到系统导航栏区域（图标仍留在导航区高度内），颜色连贯不被截断
        val navH = Ui.navBarHeight(this)
        rail.setPadding(rail.paddingLeft, rail.paddingTop, rail.paddingRight, rail.paddingBottom + navH)
        val railLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, Ui.BOTTOM_NAV_H.toFloat()) + navH, Gravity.BOTTOM
        )
        root.addView(rail, railLp)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, newFocus ->
            setRailOpen(isDescendant(rail, newFocus))
            rememberHorizontalFocus(newFocus)
            rememberPageFocus(newFocus)
        }

        val overlay = FrameLayout(this)
        mOverlay = overlay
        overlay.visibility = View.GONE
        overlay.setBackgroundColor(Ui.BG)
        // 覆盖层整页（设置→关于、查看全部、详情…）也必须让出状态栏，否则页内顶部返回栏/标题会钻进状态栏
        val overlayLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        overlayLp.topMargin = Ui.statusBarHeight(this)
        root.addView(overlay, overlayLp)

        setContentView(root)
    }

    /**
     * 切换主题：不 recreate 整个 Activity（会黑屏闪一下、焦点全丢），
     * 而是淡出 → 用新调色板原地重建界面 → 回到设置页并把焦点放回原来那一行 → 淡入。
     */
    fun applyThemeInPlace(focusKey: String) {
        if (mRoot == null) {
            recreate()
            return
        }
        val old = mRoot!!
        old.animate().alpha(0f).setDuration(140).withEndAction {
            Ui.applyTheme(this)
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ui.BG))
            applyImmersive()
            for (i in mPages.indices) mPages[i] = null
            mNavItems.clear()
            mDetail = null
            mCur = -1
            buildShell()
            mRoot!!.alpha = 0f
            // 换主题 / 画面效果后回到原处：我的 → 设置页，焦点回到刚改的那一项
            switchTab(TAB_MINE, true)
            mSettings = mPages[TAB_MINE] as? SettingsPage
            if (mSettings != null) mSettings!!.restoreFocus(focusKey)
            mRoot!!.animate().alpha(1f).setDuration(200).start()
        }.start()
    }

    // ------------------------------------------------------------ 左侧导航

    private inner class NavItem {
        lateinit var box: FrameLayout
        lateinit var bar: View
        lateinit var icon: IconView
        lateinit var label: TextView
        var index = 0
    }

    private lateinit var mRailScrim: View
    private var mRailWordmark: TextView? = null
    private var mLogoRow: View? = null
    private var mRailOpen = false
    private var mRailAnim: ValueAnimator? = null

    /** 收起：只露图标；展开：图标 + 文字，宽度动画到 RAIL_OPEN_W 并压上左侧渐变。 */
    private fun setRailOpen(open: Boolean) {
        // 导航只显示图标，不再展开文字。
        if (true) return
        val rail = mRail ?: return
        if (open == mRailOpen) return
        mRailOpen = open
        if (mRailAnim != null) mRailAnim!!.cancel()
        val lp = rail.layoutParams
        mRailAnim = ValueAnimator.ofInt(lp.width, Ui.dp(this, if (open) Ui.RAIL_OPEN_W.toFloat() else Ui.RAIL_W.toFloat()))
        mRailAnim!!.duration = if (open) 220L else 180L
        mRailAnim!!.interpolator = DecelerateInterpolator(1.8f)
        mRailAnim!!.addUpdateListener { a ->
            lp.width = a.animatedValue as Int
            rail.layoutParams = lp
        }
        mRailAnim!!.start()
        mRailScrim.animate().cancel()
        mRailScrim.animate().alpha(if (open) 1f else 0f).setDuration(if (open) 220L else 160L).start()
        val labelAlpha = if (open) 1f else 0f
        mRailWordmark!!.animate().alpha(labelAlpha).setDuration(160L).start()
        for (it in mNavItems) it.label.animate().alpha(labelAlpha).setDuration(if (open) 200L else 100L).start()
    }

    private fun buildRail(): LinearLayout {
        val rail = LinearLayout(this)
        rail.orientation = LinearLayout.HORIZONTAL
        rail.clipChildren = false
        rail.setPadding(Ui.dp(this, 2f), 0, Ui.dp(this, 2f), 0)
        rail.setBackgroundColor(Ui.SURFACE)

        // 手机版：底部导航均分宽度，无 logo 占位
        val menuItems = LinearLayout(this)
        menuItems.orientation = LinearLayout.HORIZONTAL
        menuItems.clipChildren = false
        menuItems.clipToPadding = false
        rail.addView(menuItems, Ui.lp(-1, -1, 1f))

        for (i in NAV_TITLES.indices) {
            val idx = NAV_TABS[i]
            val it = NavItem()
            it.index = idx

            val box = FrameLayout(this)
            box.isFocusable = true
            box.isFocusableInTouchMode = true
            box.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            box.id = View.generateViewId()
            box.contentDescription = NAV_TITLES[i]
            if (Build.VERSION.SDK_INT >= 26) box.setDefaultFocusHighlightEnabled(false)

            // 当前页指示：左缘的短竖条
            val bar = View(this)
            // 当前页：图标下方的品牌色小圆点
            bar.background = Ui.pill(this, Ui.PRIMARY)
            bar.visibility = View.GONE
            val barLp = FrameLayout.LayoutParams(
                Ui.dp(this, 5f), Ui.dp(this, 5f), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
            barLp.bottomMargin = Ui.dp(this, 6f)
            box.addView(bar, barLp)

            val icon = IconView(this, NAV_ICONS[i], if (railLabels()) 26 else 28)
            val label = navLabel(NAV_TITLES[i])
            box.addView(navContent(icon, label), FrameLayout.LayoutParams(-1, -1))

            box.setOnFocusChangeListener { _, has ->
                if (has && intentionalRailFocus) switchTab(idx, false)
                paintNav(it, it.index == navIndex(mCur))
            }
            box.setOnTouchListener { v, event ->
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    focusNav(idx)
                    v.performClick()
                }
                true
            }
            box.setOnClickListener {
                for (guard in 0 until 8) {
                    if (!isOverlayOpen()) break
                    closeOverlay()
                }
                switchTab(idx, false)
                if (idx == TAB_FEED) focusFeed()
            }

            // 56dp 圆角方块居中在导航栏里（图标中心距屏幕左缘 54dp，在电视安全区内）
            // 六个入口要在常见电视上一屏放下；导航顺序与焦点移动保持一致。
            menuItems.addView(box, lp2())

            it.box = box
            it.bar = bar
            it.icon = icon
            it.label = label
            mNavItems.add(it)
        }
        return rail
    }

    private fun lp2(): LinearLayout.LayoutParams {
        // 手机版：六个入口等宽均分底部导航栏
        return LinearLayout.LayoutParams(0, Ui.dp(this, Ui.BOTTOM_NAV_H.toFloat()), 1f)
    }

    private fun navLabel(text: String): TextView {
        val label = Ui.text(this, text, 12f, Ui.TEXT_2, false)
        label.isSingleLine = true
        label.gravity = Gravity.CENTER
        return label
    }

    private fun navContent(icon: IconView, label: TextView): LinearLayout {
        val col = Ui.column(this)
        col.gravity = Gravity.CENTER
        col.addView(icon)
        val lbp = Ui.lp(-2, -2)
        lbp.topMargin = Ui.dp(this, 3f)
        col.addView(label, lbp)
        label.visibility = if (railLabels()) View.VISIBLE else View.GONE
        return col
    }

    /** 设置里切换「导航栏文字」后原地生效，不重建界面。 */
    fun applyRailLabels() {
        val labels = railLabels()
        val all = ArrayList(mNavItems)
        if (mRailWordmark != null) mRailWordmark!!.visibility = if (labels) View.VISIBLE else View.GONE
        if (mLogoRow != null) {
            (mLogoRow!!.layoutParams as LinearLayout.LayoutParams).bottomMargin = Ui.dp(this, if (labels) 8f else 20f)
            mLogoRow!!.requestLayout()
        }
        for (it in all) {
            it.label.visibility = if (labels) View.VISIBLE else View.GONE
            val lp = it.icon.layoutParams
            lp.height = Ui.dp(this, if (labels) 26f else 28f)
            lp.width = lp.height
            it.icon.requestLayout()
            it.box.layoutParams = lp2()
            paintNav(it, it.index == mCur)
        }
    }

    private fun paintNav(it: NavItem, active: Boolean) {
        val focused = it.box.hasFocus()
        it.box.background = if (focused) Ui.round(this, Ui.FOCUS_FILL, 18f) else null
        Ui.focus(it.box)
        // 有文字时靠文字/图标的主题色表示当前页，不再画底部小圆点（会和文字挤在一起）
        it.bar.visibility = if (active && !focused && !railLabels()) View.VISIBLE else View.GONE
        val color = if (focused) Ui.ON_FOCUS else if (active) Ui.ACCENT_TEXT else Ui.TEXT_3
        it.icon.setColor(color)
        it.label.setTextColor(color)   // 文字与图标同色：选中/当前页时一起变色
        it.label.typeface = Typeface.defaultFromStyle(if (focused || active) Typeface.BOLD else Typeface.NORMAL)
    }

    // ------------------------------------------------------------ 页面切换

    fun switchTab(index: Int, force: Boolean) {
        PlaybackWarmup.cancel()
        if (index < 0 || index >= mPages.size) return
        if (index == mCur && !force) return
        val leavingFeed = mCur == TAB_FEED
        if (mCur >= 0 && mPages[mCur] != null) mPages[mCur]!!.onHide()
        mCur = index
        applyImmersive() // 切页即同步系统栏：从刷剧页退出后状态栏必须立刻正常显示
        if (mCoverBackdrop != null) mCoverBackdrop!!.setHero(index == TAB_HOME)

        // 搜索页从首页右上角进入：导航上点亮「首页」
        for (it in mNavItems) paintNav(it, it.index == navIndex(index))

        if (index == TAB_SEARCH && mSearchDirty) {
            val stale = mPages[index]
            if (stale != null) mContent!!.removeView(stale.root)
            mPages[index] = null
            mSearchDirty = false
        }
        if (mPages[index] == null) {
            val page = createPage(index)
            mPages[index] = page
            page.attach(this)
            mContent!!.addView(
                page.root,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
        }
        for (i in mPages.indices) {
            val p = mPages[i]
            if (p != null) p.root!!.visibility = if (i == index) View.VISIBLE else View.GONE
        }
        val p = mPages[index]!!
        if (!force && index != TAB_FEED && !leavingFeed) Ui.enter(p.root!!, 0f, 14f, 220L)   // 切换页面：轻微上浮淡入
        p.onShow()
        if (force) p.focusFirst()   // 强制重进（换页/换主题）时把焦点落到新页面
        val nav = navItem(index)
        if (nav != null) p.bindNav(nav.box.id)
    }

    /** 卡片剧名行数变化后调用：丢弃除当前页外的已缓存页面，下次进入时按新行数重建（当前设置页不刷新、不闪屏）。 */
    fun invalidateCardPages() {
        for (i in mPages.indices) {
            if (i == mCur || mPages[i] == null) continue
            try {
                mPages[i]!!.onHide()
            } catch (ignored: Throwable) {
            }
            mContent!!.removeView(mPages[i]!!.root)
            mPages[i] = null
        }
        if (mDetail != null && mDetail!!.root!!.parent == null) mDetail = null
    }

    /** 搜索页键盘设置变化后调用：下次打开搜索页时按新设置重建（不用重启 App）。 */
    fun invalidateSearchPage() {
        mSearchDirty = true
    }

    private fun createPage(index: Int): Page = when (index) {
        TAB_FEED -> ink.pengfei.lvguo.ui.page.FeedPage()
        TAB_RANK -> FilterPage(true)
        TAB_FILTER -> FilterPage(false)
        TAB_SEARCH -> SearchPage()
        TAB_ME -> ink.pengfei.lvguo.ui.page.MePage()
        TAB_MINE -> SettingsPage()
        else -> HomePage()
    }

    private fun rememberHorizontalFocus(focused: View?) {
        val row = horizontalAncestor(focused)
        if (row != null && focused !== row) mHorizontalFocus[row] = WeakReference(focused)
    }

    private fun rememberPageFocus(focused: View?) {
        if (focused == null || mCur < 0 || mCur >= mPages.size) return
        val page = mPages[mCur]
        if (page != null && isDescendant(page.root, focused)) {
            mPageFocus[page] = WeakReference(focused)
        }
    }

    /** Return to the current page's last focused control when leaving the rail. */
    private fun focusPageRemembered() {
        val page: Page? = if (mCur >= 0 && mCur < mPages.size) mPages[mCur] else null
        if (page == null) return
        if (mCur == TAB_FEED) {
            page.focusFirst()
            return
        }
        val remembered = mPageFocus[page]?.get()
        if (remembered != null && remembered.isAttachedToWindow &&
            isDescendant(page.root, remembered) &&
            remembered.visibility == View.VISIBLE && remembered.isFocusable &&
            remembered.requestFocus(View.FOCUS_RIGHT)
        ) return
        page.focusFirst()
    }

    private fun rememberedHorizontalFocus(row: HorizontalScrollView): View? {
        if (row is HScrollRow) {
            val remembered = row.rememberedFocus()
            if (remembered != null) return remembered
        }
        val remembered = mHorizontalFocus[row]?.get()
        return if (remembered != null && remembered.isAttachedToWindow && isDescendant(row, remembered) &&
            remembered.visibility == View.VISIBLE && remembered.isFocusable
        ) remembered else null
    }

    fun page(index: Int): Page? = mPages[index]

    // ------------------------------------------------------------ 详情覆盖层

    // 「查看全部」页：放在覆盖层里；从它打开详情时把它记下来，关闭详情时回到它（焦点回到原卡片）
    private var mListPage: Page? = null
    private var mFocusInList: View? = null
    private var mDetailOverList = false

    /** 覆盖层里的页面栈（设置 → 关于 …），返回逐层回退。 */
    private val mPageStack = ArrayList<Array<Any?>>()

    /** 在覆盖层里打开一个全屏子页面（查看全部 / 关于…），返回键回到原处。 */
    fun openList(page: Page?) {
        if (page == null) return
        val overlay = mOverlay!!
        if (!isOverlayOpen()) {
            mFocusBeforeOverlay = currentFocusView()
            if (mPages[mCur] != null) mRestoreOverlayPosition = mPages[mCur]!!.rememberScroll()
        }
        // 已经开着一个整页（如设置）再打开下一页（如关于）：压栈，返回时回到上一页原来的焦点
        if (isOverlayOpen() && mListPage != null && mListPage!!.root!!.parent === overlay && mListPage !== page) {
            mPageStack.add(arrayOf(mListPage, currentFocusView()))
        }
        page.attach(this)
        mListPage = page
        mDetailOverList = false
        overlay.removeAllViews()
        overlay.addView(
            page.root,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        overlay.visibility = View.VISIBLE
        overlay.animate().cancel()
        overlay.alpha = 1f
        Ui.enter(page.root!!, 40f, 0f, 240L)   // 整页从右侧滑入
        mRail!!.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        mContent!!.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        page.onShow()
    }

    fun openDetail(s: Series) {
        val overlay = mOverlay!!
        if (isOverlayOpen() && mListPage != null && mListPage!!.root!!.parent === overlay) {
            mFocusInList = currentFocusView()
            mDetailOverList = true
        }
        if (!isOverlayOpen()) {
            mFocusBeforeOverlay = currentFocusView()
            if (mPages[mCur] != null) mRestoreOverlayPosition = mPages[mCur]!!.rememberScroll()
        }
        if (mDetail == null) {
            val detail = DetailPage()
            detail.attach(this)
            mDetail = detail
        }
        mDetail!!.setSeries(s)
        overlay.removeAllViews()
        overlay.addView(
            mDetail!!.root,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        overlay.visibility = View.VISIBLE
        overlay.animate().cancel()
        overlay.alpha = 1f
        Ui.enter(mDetail!!.root!!, 40f, 0f, 240L)   // 详情从右侧滑入
        mRail!!.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        mContent!!.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        mDetail!!.onEnter()
    }

    fun closeOverlay() {
        val overlay = mOverlay ?: return
        if (overlay.visibility != View.VISIBLE) return
        // 详情是从「查看全部」页打开的：先回到全部页，焦点放回原来那张卡片
        if (mDetailOverList && mListPage != null) {
            mDetailOverList = false
            if (mDetail != null) mDetail!!.onLeave()
            overlay.removeAllViews()
            overlay.addView(
                mListPage!!.root,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
            val f = mFocusInList
            mFocusInList = null
            if (f != null && f.isAttachedToWindow) f.requestFocus() else mListPage!!.focusFirst()
            return
        }
        if (mPageStack.isNotEmpty()) {
            val prev = mPageStack.removeAt(mPageStack.size - 1)
            mListPage = prev[0] as Page
            overlay.removeAllViews()
            overlay.addView(
                mListPage!!.root,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
            val f = prev[1] as? View
            if (f != null && f.isAttachedToWindow) f.requestFocus() else mListPage!!.focusFirst()
            return
        }
        mListPage = null
        mRail!!.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        mContent!!.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        // 先把焦点还给原来的控件，再隐藏覆盖层：反过来的话系统会先把焦点塞给第一个可聚焦控件
        // （设置页会因此切到「通用」分类、重建右栏，原来那一行就没了）
        val back = mFocusBeforeOverlay
        mFocusBeforeOverlay = null
        val restored = back != null && back.isAttachedToWindow && back.requestFocus()
        overlay.visibility = View.GONE
        overlay.removeAllViews()
        if (!restored) {
            val p = mPages[mCur]
            if (p != null) p.focusFirst()
        }
        if (mDetail != null) mDetail!!.onLeave()
        val restore = mRestoreOverlayPosition
        if (restore != null) {
            mRestoreOverlayPosition = null
            restore.run()
            mContent!!.post(restore)
        }
        // 恢复滚动位置后，确保焦点所在的控件仍在屏幕内（否则焦点会停在看不见的地方）
        if (restored && back != null) {
            val f = back
            mContent!!.postDelayed({
                if (f.isAttachedToWindow && f.hasFocus()) {
                    f.requestRectangleOnScreen(Rect(0, 0, f.width, f.height), false)
                }
            }, 60L)
        }
    }

    /** 当前焦点：getCurrentFocus() 在窗口刚切换时可能为空，兜底用视图树查找。 */
    private fun currentFocusView(): View? {
        var f: View? = currentFocus
        if (f == null && window != null) f = window.decorView.findFocus()
        return f
    }

    /** 从找剧左侧导航跳回来：切到对应页并把焦点放在导航上。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val tab = intent.getIntExtra("open_tab", -1)
        if (tab >= 0 && mRoot != null) {
            if (isOverlayOpen()) closeOverlay()
            switchTab(tab, false)
            mRoot!!.post { focusNav(tab) }
        }
    }

    fun isOverlayOpen(): Boolean = mOverlay?.visibility == View.VISIBLE

    // ------------------------------------------------------------ 键处理

    private var backDownTime = -1L

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (mRoot == null) return super.dispatchKeyEvent(event)
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) backDownTime = event.downTime
            if (event.action == KeyEvent.ACTION_UP) {
                // Some remotes assign a new downTime to KEY_UP; pair by ownership.
                val complete = backDownTime >= 0 && !event.isCanceled
                backDownTime = -1
                if (complete) handleBack()
            }
            return true
        }
        if (mCur == TAB_FEED && !isFeedMasked() && !isOverlayOpen() && !isDescendant(mRail, currentFocusView())) {
            if (playbackKey(event)) return true
            return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        if (mCur == TAB_FEED && isFeedMasked() && !isOverlayOpen() && !isDescendant(mRail, currentFocusView())) {
            val code = event.keyCode
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (event.repeatCount == 0) focusFeed()
                return true
            }
            focusNav(TAB_FEED)
        }
        val key = event.keyCode
        val direction = if (key == KeyEvent.KEYCODE_DPAD_LEFT) View.FOCUS_LEFT
        else if (key == KeyEvent.KEYCODE_DPAD_RIGHT) View.FOCUS_RIGHT
        else if (key == KeyEvent.KEYCODE_DPAD_UP) View.FOCUS_UP
        else if (key == KeyEvent.KEYCODE_DPAD_DOWN) View.FOCUS_DOWN
        else 0
        if (direction == 0) return super.dispatchKeyEvent(event)
        val focused = currentFocusView()
        // 先交给当前焦点自己处理（控件的方向键逻辑，如设置分类「右键进第一项、左键回当前分类」），
        // 它不处理时再按几何位置找下一个焦点；之前直接几何查找，控件自己的逻辑全被跳过
        if (focused != null && !isDescendant(mRail, focused) && focused.dispatchKeyEvent(event)) return true
        if (isOverlayOpen()) {
            val next = focused?.let { FocusFinder.getInstance().findNextFocus(mOverlay, it, direction) }
            if (next == null || !isDescendant(mOverlay, next)) return true
            next.requestFocus(direction)
            return true
        }
        if (isDescendant(mRail, focused)) {
            if (direction == View.FOCUS_RIGHT) {
                focusPageRemembered()
                return true
            }
            if (direction == View.FOCUS_LEFT) return true
            // 按导航上的实际顺序移动（找剧不是页面，之前按页面序号跳会直接跳过它）
            val order = railOrder()
            var at = 0
            for (i in order.indices) {
                if (isDescendant(order[i].box, focused) || order[i].box === focused) at = i
            }
            val to = max(0, min(order.size - 1, at + if (direction == View.FOCUS_DOWN) 1 else -1))
            focusNav(order[to].index)
            return true
        }
        val page = mPages[mCur]
        if (page != null && isDescendant(page.root, focused) && focused != null) {
            // Page widgets often provide an explicit edge target (for example the
            // first card in each grid row points left to the rail). Respect it
            // before geometric search, which can otherwise pick a filter near
            // the top of a scrolled page and move the whole page unexpectedly.
            val explicitId = if (direction == View.FOCUS_LEFT) focused.nextFocusLeftId
            else if (direction == View.FOCUS_RIGHT) focused.nextFocusRightId
            else if (direction == View.FOCUS_UP) focused.nextFocusUpId
            else focused.nextFocusDownId
            val explicit = if (explicitId == View.NO_ID) null else mRoot!!.findViewById<View>(explicitId)
            if (explicit != null && explicit.isFocusable && explicit.visibility == View.VISIBLE &&
                (isDescendant(page.root, explicit) || isDescendant(mRail, explicit)) &&
                explicit.requestFocus(direction)
            ) return true
            var next = FocusFinder.getInstance().findNextFocus(page.root as ViewGroup, focused, direction)
            if (next != null && isDescendant(page.root, next)) {
                if (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN) {
                    val currentRow = horizontalAncestor(focused)
                    val targetRow = horizontalAncestor(next)
                    if (targetRow != null && targetRow !== currentRow) {
                        val remembered = rememberedHorizontalFocus(targetRow)
                        if (remembered != null) next = remembered
                    }
                }
                next.requestFocus(direction)
                return true
            }
            if (direction == View.FOCUS_LEFT) focusNav(mCur)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.repeatCount == 0) handleBack()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            openSettings()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (mRoot == null) finish() else handleBack()
    }

    /** 设置：和「关于」一样是单独的整页（覆盖层），返回回到打开它的地方（「我的」里的设置入口）。 */
    private var mSettings: SettingsPage? = null

    /** 打开设置页（从「我的」或遥控器菜单键进入），焦点落在分类上。 */
    fun openSettings() {
        for (guard in 0 until 8) {
            if (!isOverlayOpen()) break
            closeOverlay()
        }   // 关掉所有层再打开设置
        switchTab(TAB_MINE, false)
        mSettings = mPages[TAB_MINE] as? SettingsPage
        val sp = mSettings
        mRoot!!.post { sp?.focusFirst() }
    }

    /** 首页右上角「搜索」：打开搜索页，返回回到首页的搜索按钮。 */
    fun openSearch() {
        for (guard in 0 until 8) {
            if (!isOverlayOpen()) break
            closeOverlay()
        }
        switchTab(TAB_SEARCH, false)
        val sp = mPages[TAB_SEARCH]
        mRoot!!.post { sp?.focusFirst() }
    }

    private fun handleBack() {
        if (PosterCard.dismissActive()) return   // 先关封面上的「移除」蒙层
        if (isOverlayOpen()) {
            closeOverlay()
            return
        }
        if (mCur == TAB_FEED && (!isFeedMasked() || feedIsFullscreen()) && embeddedPlaybackBack()) return
        // 设置页返回「我的」，焦点回到「设置」按钮
        val page = mPages[mCur]
        if (page != null && page.onBack()) return
        if (page != null && page.returnToTop()) return
        if (mCur == TAB_SEARCH) {   // 搜索页返回首页，焦点回到右上角的搜索按钮
            switchTab(TAB_HOME, false)
            val home = mPages[TAB_HOME]
            if (home is HomePage) home.focusSearchButton()
            return
        }
        if (!isDescendant(mRail, currentFocusView())) {
            focusNav(mCur)
            return
        }
        if (mCur != TAB_HOME) {
            switchTab(TAB_HOME, false)
            focusNav(TAB_HOME)
            return
        }
        confirmExit()
    }

    /** 显示「退出绿果手机版？」确认框。 */
    fun confirmExit() {
        if (mExitDialog != null && mExitDialog!!.isShowing) return
        mExitDialog = TvDialog.confirm(this, "退出绿果手机版？", "", "退出", Runnable { finish() })
    }

    override fun isEmbeddedPlaybackHost(): Boolean = true

    fun feedView(): View = embeddedFeedView()

    fun showFeed() {
        showEmbeddedPlayback()
    }

    fun hideFeed() {
        if (feedIsFullscreen()) onPlaybackFullscreenChanged(false)
        hideEmbeddedPlayback()
    }

    fun focusFeed() {
        focusEmbeddedPlayback()
    }

    override fun focusPlaybackNavigation() {
        focusNav(TAB_FEED)
    }

    override fun onPlaybackFullscreenChanged(fullscreen: Boolean) {
        playbackFullscreen = fullscreen
        mRail!!.visibility = if (fullscreen) View.GONE else View.VISIBLE
        // 系统栏与上下边距统一由 applyImmersive 按当前页/播放态处理，避免各处重复设置导致白条。
        applyImmersive()
    }

    fun setCoverBackground(url: String?) {
        if (mCoverBackdrop != null && url != null) mCoverBackdrop!!.showCover(url, false)
    }

    fun seedCoverBackground(url: String?) {
        if (mCoverBackdrop != null && url != null) mCoverBackdrop!!.seed(url)
    }

    private var intentionalRailFocus = false

    /** 导航项的显示顺序：首页、刷剧、榜单、分类、我的、设置（和添加顺序一致）。 */
    private fun railOrder(): List<NavItem> = ArrayList(mNavItems)

    private fun navItem(tab: Int): NavItem? {
        val t = navIndex(tab)
        for (it in mNavItems) if (it.index == t) return it
        return null
    }

    fun focusNav(index: Int) {
        val it = navItem(index)
        if (it != null) {
            intentionalRailFocus = true
            try {
                it.box.requestFocus()
            } finally {
                intentionalRailFocus = false
            }
        }
    }

    fun currentTab(): Int = mCur

    fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        mResumed = false
        mainHandler.removeCallbacks(restWatch)
        super.onPause()
        // 离开界面时释放不必要的位图，回来会从磁盘/内存 LRU 重新取
    }

    override fun onDestroy() {
        Session.unlisten(sessionWatcher)
        super.onDestroy()
        if (isFinishing) {
            ImageLoader.clearMemory()
        }
    }
}
