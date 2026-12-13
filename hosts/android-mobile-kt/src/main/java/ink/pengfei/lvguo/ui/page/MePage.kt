package ink.pengfei.lvguo.ui.page

import android.content.Intent
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Account
import ink.pengfei.lvguo.net.LibrarySync
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.store.Store
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.LoginActivity
import ink.pengfei.lvguo.ui.Page
import ink.pengfei.lvguo.ui.RootActivity
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.widget.FocusScrollView
import ink.pengfei.lvguo.ui.widget.HScrollRow
import ink.pengfei.lvguo.ui.widget.MoreTile
import ink.pengfei.lvguo.ui.widget.PosterCard
import ink.pengfei.lvguo.ui.widget.RoundFrame
import ink.pengfei.lvguo.ui.widget.TvDialog
import java.util.Calendar
import java.util.Collections
import kotlin.math.max
import kotlin.math.min

/**
 * 我的：账号资料（真实头像 / 昵称 / 签名）+ 观看历史 + 我的收藏 + 我的预约（已上线 / 待上线 标签切换）。
 * 数据都来自登录账号，与手机红果 App 同步；删除、清空会写回云端。
 *
 * 遥控器：上下在分区之间移动，左右在一行卡片里移动；确定=打开剧集；
 * 长按确定（或菜单键）=对这张卡片的操作（删除这条历史 / 取消收藏）。
 * 「清空」按钮放在分区标题的右侧，和卡片行分开，避免误触。
 */
open class MePage : Page() {
    companion object {
        /** 每行最多放 10 部，多出来的进「查看全部」页（网格，可长按删除）。 */
        private const val ROW_MAX = 10

        /** 进度角标（压在封面上）：已看/全部，纯数字，如 56/619；总集数未知时用缓存的详情补，再没有就只写已看集数。 */
        @JvmStatic
        fun progress(it: Store.Item): String? {
            if (it.lastEpisode <= 0) return null
            var total = it.episodeCount
            if (total <= 0) {
                val d = Repo.cachedDetail(it.seriesId)
                if (d != null) total = d.episodes.size
            }
            return if (total > 0) "${it.lastEpisode}/$total" else "第${it.lastEpisode}集"
        }

        private fun date(t: Long): String {
            val c = Calendar.getInstance()
            c.timeInMillis = if (t > 10_000_000_000L) t else t * 1000L
            val now = Calendar.getInstance()
            val md = "${c.get(Calendar.MONTH) + 1}月${c.get(Calendar.DAY_OF_MONTH)}日"
            return if (c.get(Calendar.YEAR) == now.get(Calendar.YEAR)) md else "${c.get(Calendar.YEAR)}年$md"
        }
    }

    private var scroll: ScrollView? = null
    private var avatar: ImageView? = null
    private var letter: TextView? = null
    private var name: TextView? = null
    private var signature: TextView? = null
    private var meta: TextView? = null
    private var stats: LinearLayout? = null
    private var phoneButton: View? = null
    private var actionTiles: LinearLayout? = null
    private var loginBanner: View? = null
    private var reservationCount = -1
    private var historyRow: HScrollRow? = null
    private var favoriteRow: HScrollRow? = null
    private var reserveRow: HScrollRow? = null
    private var historyCount: TextView? = null
    private var favoriteCount: TextView? = null
    private var historyEmpty: TextView? = null
    private var favoriteEmpty: TextView? = null
    private var reserveEmpty: TextView? = null
    private var historyClear: View? = null
    private var favoriteClear: View? = null
    private var reserveSkeleton: LinearLayout? = null
    private val reserveTabs = arrayOfNulls<TextView>(2)
    private var reserveTab = -1                       // 0 已上线 / 1 待上线；-1 = 尚未决定
    private var reservationsReady = false
    private var reservationsFailed = false
    private var onlineItems: List<Account.Entry> = ArrayList()
    private var offlineItems: List<Account.Entry> = ArrayList()
    private var onlineTotal = 0
    private var offlineTotal = 0
    private var navId = 0
    private var reservationsLoadedAt = 0L

    private val libraryListener = object : Store.Listener {
        override fun onLibraryChanged() {
            if (root != null && root!!.isShown) renderLibrary()
        }
    }

    override fun build(): View {
        val c = ctx!!
        Store.listen(libraryListener)
        scroll = FocusScrollView(c)
        scroll!!.isVerticalScrollBarEnabled = false
        scroll!!.clipToPadding = false
        val col = Ui.column(c)
        Ui.padding(col, 16f, 24f, 16f, 32f)
        col.clipChildren = false
        scroll!!.addView(col, FrameLayout.LayoutParams(-1, -2))

        // ---------- 资料头：头像 + 昵称 + 签名 + 统计（不再用背景图）
        val head = Ui.row(c)
        head.gravity = Gravity.CENTER_VERTICAL
        Ui.padding(head, 0f, 8f, 0f, 8f)   // 资料区不套卡片底板，直接落在页面上
        val frame = RoundFrame(c, 36f)
        letter = Ui.text(c, "", 26f, 0xFFFFFFFF.toInt(), true)
        letter!!.gravity = Gravity.CENTER
        letter!!.setBackgroundColor(Ui.PRIMARY_DIM)
        frame.addView(letter, FrameLayout.LayoutParams(-1, -1))
        avatar = ImageView(c)
        avatar!!.scaleType = ImageView.ScaleType.CENTER_CROP
        frame.addView(avatar, FrameLayout.LayoutParams(-1, -1))
        head.addView(frame, Ui.lp(Ui.dp(c, 64f), Ui.dp(c, 64f)))
        val info = Ui.column(c)
        name = Ui.text(c, "", 18f, Ui.TEXT, true)
        name!!.isSingleLine = true
        name!!.ellipsize = android.text.TextUtils.TruncateAt.END
        info.addView(name, Ui.lp(-2, -2))
        signature = Ui.text(c, "", 14f, Ui.TEXT_3, false)
        signature!!.isSingleLine = true
        signature!!.ellipsize = android.text.TextUtils.TruncateAt.END
        val sl = Ui.lp(-1, -2)
        sl.topMargin = Ui.dp(c, 6f)
        info.addView(signature, sl)
        meta = Ui.text(c, "", 12f, Ui.ACCENT_TEXT, true)
        meta!!.visibility = View.GONE
        val ml = Ui.lp(-2, -2)
        ml.topMargin = Ui.dp(c, 8f)
        info.addView(meta, ml)
        val il = Ui.lp(0, -2, 1f)
        il.leftMargin = Ui.dp(c, 10f)
        head.addView(info, il)
        // 数据收进名字下方一行；右侧是三个常用入口：手机遥控 / 设置 / 退出登录
        stats = Ui.row(c)
        stats!!.gravity = Gravity.CENTER_VERTICAL
        // 数字放在资料卡右侧（大号数字 + 小字说明），和左边的头像昵称左右平衡
        val stl = Ui.lp(-2, -2)
        stl.rightMargin = Ui.dp(c, 10f)
        head.addView(stats, stl)
        // 设置、手机遥控各有自己的入口（左侧导航 / 首页右上角），这里只留快捷退出，放在资料卡最右边
        actionTiles = Ui.row(c)
        val logout = exitButton({
            scrollPageToTop()
            if (!Session.loggedIn()) {   // 匿名：这个按钮是「登录」入口
                host!!.startActivity(Intent(host, LoginActivity::class.java))
                return@exitButton
            }
            TvDialog.confirm(host!!, "退出登录？", "退出后需重新登录。", "退出登录") {
                scrollPageToTop()
                val cookie = Session.cookieHeader()
                App.io().execute { Account.logoutRemote(cookie) }
                Session.logout()
                clearReservations()
                renderProfile()
                renderReservationArea()
            }
        }) { scrollPageToTop() }
        actionTiles!!.addView(logout, Ui.lp(Ui.dp(c, 60f), Ui.dp(c, 52f)))
        head.addView(actionTiles, Ui.lp(-2, -2))
        phoneButton = logout
        logout.id = View.generateViewId()
        logout.nextFocusRightId = logout.id
        logout.nextFocusUpId = logout.id
        logout.setOnKeyListener { _, code, e ->   // 左键回导航，不斜着跳到海报
            if (e.action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DPAD_LEFT) {
                host!!.focusNav(RootActivity.TAB_ME)
                return@setOnKeyListener true
            }
            false
        }
        col.addView(head, Ui.lp(-1, -2))

        // ---------- 登录横幅：未登录时醒目提示，点了进扫码登录页；登录后自动隐藏
        val banner = Ui.row(c)
        banner.gravity = Gravity.CENTER_VERTICAL
        banner.background = Ui.round(c, Ui.TINT_PRIMARY, 16f)
        Ui.padding(banner, 18f, 14f, 18f, 14f)
        val bannerText = Ui.column(c)
        bannerText.addView(Ui.text(c, "登录红果", 17f, Ui.ACCENT_TEXT, true), Ui.lp(-2, -2))
        val bSub = Ui.text(c, "扫码登录，同步进度与收藏", 12f, Ui.TEXT_2, false)
        val bsLp = Ui.lp(-2, -2)
        bsLp.topMargin = Ui.dp(c, 3f)
        bannerText.addView(bSub, bsLp)
        banner.addView(bannerText, Ui.lp(0, -2, 1f))
        val bGo = Ui.text(c, "去登录", 14f, Ui.ACCENT_TEXT, true)
        bGo.gravity = Gravity.CENTER
        banner.addView(bGo, Ui.lp(Ui.dp(c, 72f), Ui.dp(c, 36f)))
        banner.isFocusable = true
        if (android.os.Build.VERSION.SDK_INT >= 26) banner.setDefaultFocusHighlightEnabled(false)
        banner.setOnClickListener { host!!.startActivity(Intent(host, LoginActivity::class.java)) }
        banner.onFocusChangeListener = View.OnFocusChangeListener { _, f ->
            banner.background = Ui.round(c, if (f) Ui.FOCUS_FILL else Ui.TINT_PRIMARY, 16f)
        }
        val bannerLp = Ui.lp(-1, -2)
        bannerLp.topMargin = Ui.dp(c, 16f)
        col.addView(banner, bannerLp)
        loginBanner = banner

        // ---------- 观看历史
        historyRow = HScrollRow(c, 14)
        historyCount = sectionHead(col, "观看历史")
        historyClear = clearButton(historyCount!!.parent as LinearLayout, "清空历史") {
            TvDialog.confirm(host!!, "清空观看历史？", "将同步清空红果 App 的观看历史。", "清空") {
                Store.clearHistory()
                renderLibrary()
            }
        }
        historyEmpty = empty(col, "暂无观看记录")
        col.addView(historyRow, rowLp())

        // ---------- 我的收藏
        favoriteRow = HScrollRow(c, 14)
        favoriteCount = sectionHead(col, "我的收藏")
        favoriteClear = clearButton(favoriteCount!!.parent as LinearLayout, "清空收藏") {
            TvDialog.confirm(host!!, "清空全部收藏？", "将同步取消红果 App 的收藏。", "清空") {
                val ids = ArrayList<String>()
                for (it in Store.favorites()) if (it.seriesId != null) ids.add(it.seriesId!!)
                Store.removeFavorites(ids)
                renderLibrary()
            }
        }
        favoriteEmpty = empty(col, "暂无收藏")
        col.addView(favoriteRow, rowLp())

        // ---------- 我的预约：「已上线 / 待上线」用标签切换，同一行卡片里显示；数据没回来前先放占位
        val reserveHead = Ui.row(c)
        reserveHead.gravity = Gravity.CENTER_VERTICAL
        reserveHead.addView(Ui.text(c, "我的预约", 20f, Ui.TEXT, true))
        val tabs = Ui.row(c)
        reserveTabs[0] = reserveTab("已上线", 0)
        reserveTabs[1] = reserveTab("待上线", 1)
        tabs.addView(reserveTabs[0], Ui.lp(-2, Ui.dp(c, 36f)))
        val t1 = Ui.lp(-2, Ui.dp(c, 36f))
        t1.leftMargin = Ui.dp(c, 8f)
        tabs.addView(reserveTabs[1], t1)
        val tabsLp = Ui.lp(-2, -2)
        tabsLp.leftMargin = Ui.dp(c, 20f)
        reserveHead.addView(tabs, tabsLp)
        val rhl = Ui.lp(-1, Ui.dp(c, 44f))
        rhl.topMargin = Ui.dp(c, 30f)
        col.addView(reserveHead, rhl)
        reserveRow = HScrollRow(c, 14)
        col.addView(reserveRow, rowLp())
        reserveEmpty = empty(col, "")
        reserveSkeleton = Ui.row(c)
        for (i in 0 until 7) {
            val ph = View(c)
            ph.background = Ui.round(c, Ui.SKELETON, 14f)
            val pl = Ui.lp(Ui.dp(c, Ui.CARD_W.toFloat()), Ui.dp(c, Ui.CARD_H.toFloat()))
            if (i > 0) pl.leftMargin = Ui.dp(c, 14f)
            reserveSkeleton!!.addView(ph, pl)
        }
        col.addView(reserveSkeleton, rowLp())
        reserveRow!!.visibility = View.GONE
        reserveSkeleton!!.visibility = View.GONE
        updateReserveTabs()

        return scroll!!
    }

    /** 预约标签：聚焦即切换内容；选中=主色字，聚焦=高亮底。 */
    private fun reserveTab(label: String, index: Int): TextView {
        val c = ctx!!
        val t = Ui.text(c, label, 16f, Ui.TEXT_2, true)
        t.gravity = Gravity.CENTER
        t.isFocusable = true
        if (android.os.Build.VERSION.SDK_INT >= 26) t.setDefaultFocusHighlightEnabled(false)
        Ui.padding(t, 18f, 0f, 18f, 0f)
        t.onFocusChangeListener = View.OnFocusChangeListener { _, f ->
            if (f && reservationsReady) selectReserveTab(index)
            updateReserveTabs()
        }
        t.setOnClickListener { if (reservationsReady) selectReserveTab(index) }
        t.setOnKeyListener { _, code, e ->
            if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && index == 0) {
                host!!.focusNav(RootActivity.TAB_ME)
                return@setOnKeyListener true
            }
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && index == 1) return@setOnKeyListener true
            if (code == KeyEvent.KEYCODE_DPAD_DOWN && reserveRow!!.visibility == View.VISIBLE && reserveRow!!.size() > 0) {
                reserveRow!!.focusFirst()
                return@setOnKeyListener true
            }
            false
        }
        return t
    }

    private fun updateReserveTabs() {
        val c = ctx ?: return
        for (i in 0 until 2) {
            val t = reserveTabs[i] ?: continue
            val f = t.hasFocus()
            val on = i == reserveTab
            t.background = if (f) Ui.round(c, Ui.FOCUS_FILL, 18f) else if (on) Ui.round(c, Ui.FILL, 18f) else null
            t.setTextColor(if (f) Ui.ON_FOCUS else if (on) Ui.ACCENT_TEXT else Ui.TEXT_2)
        }
    }

    private fun rowLp(): LinearLayout.LayoutParams {
        val lp = Ui.lp(-1, -2)
        lp.topMargin = Ui.dp(ctx!!, 12f)
        return lp
    }

    /** Reset the page's vertical scroll only; keep each horizontal library row's position intact. */
    private fun scrollPageToTop() {
        if (scroll == null) return
        scroll!!.scrollTo(0, 0)
        // FocusScrollView schedules its focused-child visibility check. Run a
        // second reset afterward so the profile card remains fully visible.
        scroll!!.post { if (scroll != null) scroll!!.scrollTo(0, 0) }
    }

    private fun sectionHead(parent: LinearLayout, sectionTitle: String): TextView {
        val c = ctx!!
        val line = Ui.row(c)
        line.gravity = Gravity.CENTER_VERTICAL
        line.addView(Ui.text(c, sectionTitle, 20f, Ui.TEXT, true))
        val count = Ui.text(c, "", 14f, Ui.TEXT_3, false)
        val cl = Ui.lp(0, -2, 1f)
        cl.leftMargin = Ui.dp(c, 10f)
        line.addView(count, cl)
        val lp = Ui.lp(-1, Ui.dp(c, 44f))
        lp.topMargin = Ui.dp(c, 30f)
        parent.addView(line, lp)
        return count
    }

    private fun clearButton(line: LinearLayout, label: String, action: Runnable): View {
        val c = ctx!!
        val b = Ui.action(c, label, IconView.TRASH, false)
        Ui.padding(b, 14f, 0f, 16f, 0f)
        b.setTextSize(13f)
        b.minHeight = Ui.dp(c, 36f)
        b.setOnClickListener { action.run() }
        line.addView(b, Ui.lp(-2, Ui.dp(c, 36f)))
        return b
    }

    private fun empty(parent: LinearLayout, text: String): TextView {
        val c = ctx!!
        val t = Ui.text(c, text, 15f, Ui.TEXT_3, false)
        val lp = Ui.lp(-1, -2)
        lp.topMargin = Ui.dp(c, 10f)
        parent.addView(t, lp)
        t.visibility = View.GONE
        return t
    }

    // ------------------------------------------------------------ 数据

    override fun onShow() {
        root!!.setBackgroundColor(Ui.BG)   // 不透出首页的大封面背景
        if (!Session.loggedIn()) clearReservations()
        renderProfile()
        renderLibrary()
        if (Session.loggedIn()) {
            App.io().execute {
                try {
                    Account.profile()
                    host!!.runOnUiThread { renderProfile() }
                } catch (ignored: Exception) {
                }
            }
            LibrarySync.pull()
            if (System.currentTimeMillis() - reservationsLoadedAt > 60_000) loadReservations()
        } else {
            renderReservationArea()
        }
    }

    private fun renderProfile() {
        val c = ctx ?: return
        val inside = Session.loggedIn()
        // 右上角那枚按钮：已登录=退出账号，匿名=登录
        relabelAccountTile(if (inside) "退出账号" else "登录", if (inside) IconView.LOGOUT else IconView.USER)
        if (loginBanner != null) loginBanner!!.visibility = if (inside) View.GONE else View.VISIBLE
        if (!inside) {
            name!!.text = "未登录"
            letter!!.text = "游"
            signature!!.text = ""   // 未登录时下方登录横幅已有同样说明，这里留空避免截断成「登录后同步…」
            meta!!.visibility = View.GONE
            avatar!!.setImageDrawable(null)
            renderStats()
            return
        }
        val p = Session.profile()
        val nick = if (p.name.isNullOrEmpty()) "红果用户" else p.name
        name!!.text = nick
        val cp = nick.codePointAt(0)
        letter!!.text = nick.substring(0, Character.charCount(cp))
        signature!!.text = if (p.signature.isNullOrEmpty()) "" else p.signature
        meta!!.text = "VIP 会员"
        meta!!.visibility = if (p.vip) View.VISIBLE else View.GONE
        renderStats()
        if (p.avatar != null && p.avatar!!.startsWith("http")) {
            ImageLoader.load(p.avatar, avatar, Ui.dp(c, 160f), Ui.dp(c, 160f))
        }
    }

    /** 更新右上角账号按钮的图标与文字（已登录=退出账号 / 匿名=登录）。 */
    private fun relabelAccountTile(label: String, icon: Int) {
        val g = phoneButton as? ViewGroup ?: return
        for (i in 0 until g.childCount) {
            val c = g.getChildAt(i)
            if (c is IconView) c.setType(icon)
            else if (c is TextView) c.text = label
        }
        phoneButton!!.contentDescription = label
    }

    /** 头部右侧的数字：观看 / 收藏 / 预约 / 累计时长（或活跃天数）。 */
    private fun renderStats() {
        if (stats == null) return
        val c = ctx!!
        stats!!.removeAllViews()
        val cells = ArrayList<Array<String>>()
        cells.add(arrayOf(Store.history().size.toString(), "看过"))
        cells.add(arrayOf(Store.favorites().size.toString(), "收藏"))
        cells.add(arrayOf(if (reservationCount >= 0) reservationCount.toString() else "–", "预约"))   // 没加载完先放占位，不突然冒出来
        for (i in cells.indices) {
            val cell = Ui.column(c)
            cell.gravity = Gravity.CENTER_HORIZONTAL
            val num = Ui.text(c, cells[i][0], 20f, Ui.TEXT, true)
            num.gravity = Gravity.CENTER
            cell.addView(num, Ui.lp(-2, -2))
            val l = Ui.text(c, cells[i][1], 12f, Ui.TEXT_3, false)
            l.gravity = Gravity.CENTER
            val ll = Ui.lp(-2, -2)
            ll.topMargin = Ui.dp(c, 4f)
            cell.addView(l, ll)
            val cl = Ui.lp(-2, -2)
            if (i > 0) cl.leftMargin = Ui.dp(c, 16f)
            stats!!.addView(cell, cl)
        }
    }

    private fun renderLibrary() {
        val history = Store.history()
        val restoreHistoryFocus = historyRow!!.hasFocusInside()
        historyRow!!.clear()
        for (i in 0 until min(ROW_MAX, history.size)) historyRow!!.add(historyCard(history[i]))
        if (history.size > ROW_MAX) historyRow!!.add(moreTile("观看历史", history, true))
        historyCount!!.text = if (history.isEmpty()) "" else "${history.size} 部"
        historyEmpty!!.visibility = if (history.isEmpty()) View.VISIBLE else View.GONE
        historyRow!!.visibility = if (history.isEmpty()) View.GONE else View.VISIBLE
        historyClear!!.visibility = if (history.isEmpty()) View.GONE else View.VISIBLE
        if (restoreHistoryFocus && historyRow!!.size() > 0 && !historyRow!!.focusRemembered()) historyRow!!.focusFirst()

        val favs = Store.favorites()
        val restoreFavoriteFocus = favoriteRow!!.hasFocusInside()
        favoriteRow!!.clear()
        for (i in 0 until min(ROW_MAX, favs.size)) favoriteRow!!.add(favoriteCard(favs[i]))
        if (favs.size > ROW_MAX) favoriteRow!!.add(moreTile("我的收藏", favs, false))
        favoriteCount!!.text = if (favs.isEmpty()) "" else "${favs.size} 部"
        favoriteEmpty!!.visibility = if (favs.isEmpty()) View.VISIBLE else View.GONE
        favoriteRow!!.visibility = if (favs.isEmpty()) View.GONE else View.VISIBLE
        favoriteClear!!.visibility = if (favs.isEmpty()) View.GONE else View.VISIBLE
        if (restoreFavoriteFocus && favoriteRow!!.size() > 0 && !favoriteRow!!.focusRemembered()) favoriteRow!!.focusFirst()
        renderStats()
        bindNav(navId)
    }

    private fun moreTile(title: String, items: List<Store.Item>, history: Boolean): View {
        val c = ctx!!
        val all = ArrayList<Series>()
        val byId = HashMap<String, Store.Item>()
        for (it in items) {
            all.add(series(it.seriesId, it.title, it.cover, it.vid))
            if (it.seriesId != null) byId[it.seriesId!!] = it
        }
        val page = arrayOfNulls<ListPage>(1)
        page[0] = ListPage.of(title, all, { card, s ->
            val it = byId[s.seriesId] ?: return@of
            if (history) card.setBadge(progress(it))
            else if (it.progressTime > 0 && it.lastEpisode > 0) card.setBadge(progress(it))
            else if (it.episodeCount > 0) card.setBadge("共 ${it.episodeCount} 集")
            card.enableRemove("移除") {
                Store.remove(if (history) "history" else "fav", it.seriesId)
                host!!.toast(if (history) "已移除" else "已取消收藏，手机端同步")
                page[0]!!.remove(it.seriesId!!)
            }
        })
        return MoreTile(c, Ui.CARD_W, Ui.CARD_H, HomePage.coversAfter(all, ROW_MAX), items.size - ROW_MAX) {
            host!!.openList(page[0])
        }
    }

    private fun series(id: String?, title: String?, cover: String?, vid: String?): Series {
        val s = Series()
        s.seriesId = id
        s.title = title
        s.cover = Store.bestCover(id, cover)
        s.firstVid = vid
        return s
    }

    private fun historyCard(item: Store.Item): PosterCard {
        val c = ctx!!
        val card = PosterCard(c, series(item.seriesId, item.title, item.cover, item.vid), Ui.CARD_W, Ui.CARD_H)
        card.setBadge(progress(item))
        card.setOnClickListener { host!!.openDetail(series(item.seriesId, item.title, item.cover, item.vid)) }
        card.enableRemove("移除") { removeAndRefocus("history", item.seriesId!!, historyRow!!, card, "已移除") }
        return card
    }

    private fun favoriteCard(item: Store.Item): PosterCard {
        val c = ctx!!
        val card = PosterCard(c, series(item.seriesId, item.title, item.cover, item.vid), Ui.CARD_W, Ui.CARD_H)
        if (item.progressTime > 0 && item.lastEpisode > 0) card.setBadge(progress(item))
        else if (item.episodeCount > 0) card.setBadge("共 ${item.episodeCount} 集")
        card.setOnClickListener { host!!.openDetail(series(item.seriesId, item.title, item.cover, item.vid)) }
        card.enableRemove("移除") { removeAndRefocus("fav", item.seriesId!!, favoriteRow!!, card, "已取消收藏，手机端同步") }
        return card
    }

    private fun loadReservations() {
        App.io().execute {
            try {
                val on = Account.reservations(true)
                val off = Account.reservations(false)
                reservationsLoadedAt = System.currentTimeMillis()
                host!!.runOnUiThread { renderReservations(on, off) }
            } catch (e: Exception) {
                android.util.Log.w("MePage", "reservations failed: ${e.message}")
                if (!reservationsReady) host!!.runOnUiThread {
                    reservationsFailed = true
                    renderReservationArea()
                }
            }
        }
    }

    private fun renderReservations(on: Account.Reservations, off: Account.Reservations) {
        onlineItems = on.items
        offlineItems = off.items
        onlineTotal = max(on.onlineTotal, on.items.size)
        offlineTotal = max(off.offlineTotal, off.items.size)
        reservationCount = onlineTotal + offlineTotal
        reservationsReady = true
        reservationsFailed = false
        renderStats()
        if (reserveTab < 0) reserveTab = if (onlineItems.isEmpty() && offlineItems.isNotEmpty()) 1 else 0   // 默认看有内容的那一边
        renderReservationArea()
    }

    private fun selectReserveTab(index: Int) {
        if (reserveTab == index) return
        reserveTab = index
        renderReservationArea()
    }

    private fun clearReservations() {
        onlineItems = Collections.emptyList()
        offlineItems = Collections.emptyList()
        onlineTotal = 0
        offlineTotal = 0
        reservationCount = -1
        reservationsReady = false
        reservationsFailed = false
        reservationsLoadedAt = 0
    }

    /** 按当前标签重画预约区：未登录 / 为空=一行说明，加载中=占位，失败=一行说明，否则一行卡片。 */
    private fun renderReservationArea() {
        if (!Session.loggedIn()) {
            reserveTabs[0]!!.text = "已上线"
            reserveTabs[1]!!.text = "待上线"
            updateReserveTabs()
            reserveSkeleton!!.visibility = View.GONE
            reserveRow!!.clear()
            reserveRow!!.visibility = View.GONE
            reserveEmpty!!.text = "暂无预约"
            reserveEmpty!!.visibility = View.VISIBLE
            return
        }
        reserveTabs[0]!!.text = if (reservationsReady) "已上线 $onlineTotal" else "已上线"
        reserveTabs[1]!!.text = if (reservationsReady) "待上线 $offlineTotal" else "待上线"
        updateReserveTabs()
        reserveSkeleton!!.visibility = if (!reservationsReady && !reservationsFailed) View.VISIBLE else View.GONE
        if (!reservationsReady) {
            reserveRow!!.visibility = View.GONE
            reserveEmpty!!.text = "预约加载失败"
            reserveEmpty!!.visibility = if (reservationsFailed) View.VISIBLE else View.GONE
            return
        }
        val online = reserveTab == 0
        val items = if (online) onlineItems else offlineItems
        val restoreFocus = reserveRow!!.hasFocusInside()
        reserveRow!!.clear()
        var n = 0
        for (e in items) {
            if (n++ >= ROW_MAX) {
                reserveRow!!.add(reservationMore(if (online) "我的预约 · 已上线" else "我的预约 · 待上线", items))
                break
            }
            val card = PosterCard(ctx!!, series(e.seriesId, e.title, e.cover, e.vid), Ui.CARD_W, Ui.CARD_H)
            if (online) {
                card.setBadge(if (e.time > 0) "${date(e.time)} 上线" else "已上线")
                card.setOnClickListener { host!!.openDetail(series(e.seriesId, e.title, e.cover, e.vid)) }
            } else {
                // 待上线：有官方文案用文案，有时间写时间，都没有就只写「待上线」；点卡进详情（那里可查看 / 取消预约，取消需确认）
                // 有预计上线时间就写时间；没有时间时官方文案带具体日期才用；「敬请期待」这类空话不显示
                var pub = if (e.publishText == null) "" else e.publishText!!.trim()
                if (!pub.matches(".*\\d.*".toRegex())) pub = ""
                if (pub.length > 9 && pub.endsWith("上线")) pub = pub.substring(0, pub.length - 2).trim()   // 角标放不下时省掉「上线」
                val whenText = if (e.time > 0) "${date(e.time)} 上线" else if (pub.isNotEmpty()) pub else "待上线"
                card.setBadge(whenText)   // 上线时间放在封面角标，不单起一行
                card.setOnClickListener { host!!.openDetail(series(e.seriesId, e.title, e.cover, e.vid)) }
            }
            reserveRow!!.add(card)
        }
        reserveRow!!.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        reserveEmpty!!.text = "暂无预约"
        reserveEmpty!!.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        if (restoreFocus && reserveRow!!.size() > 0 && !reserveRow!!.focusRemembered()) reserveRow!!.focusFirst()
        bindNav(navId)
    }

    private fun reservationMore(title: String, items: List<Account.Entry>): View {
        val c = ctx!!
        val all = ArrayList<Series>()
        for (e in items) all.add(series(e.seriesId, e.title, e.cover, e.vid))
        return MoreTile(c, Ui.CARD_W, Ui.CARD_H, HomePage.coversAfter(all, ROW_MAX), items.size - ROW_MAX) {
            host!!.openList(ListPage.of(title, all, null))
        }
    }

    /** 移除一张卡片后重排这一行，焦点落在原位置（没有就前一张），不要跳回行首。 */
    private fun removeAndRefocus(key: String, seriesId: String, row: HScrollRow, card: View, toast: String) {
        val at = row.inner().indexOfChild(card)
        Store.remove(key, seriesId)
        host!!.toast(toast)
        renderLibrary()
        row.post {
            val n = row.size()
            if (n == 0) {
                focusFirst()
                return@post
            }
            val v = row.item(max(0, min(at, n - 1)))
            v?.requestFocus()
        }
    }

    private fun focusRow(row: HScrollRow) {
        row.post { if (row.size() > 0) row.focusFirst() }
    }

    /** 从导航右键进来：先落在第一行海报（不先落在「退出登录」上，避免误按），往上才是退出登录。 */
    override fun focusFirst() {
        for (r in arrayOf(historyRow, favoriteRow, reserveRow)) {
            if (r != null && r.visibility == View.VISIBLE && r.size() > 0 && (r.parent as View).visibility == View.VISIBLE) {
                scroll!!.smoothScrollTo(0, 0)
                r.focusFirst()
                return
            }
        }
        if (phoneButton != null) phoneButton!!.requestFocus()
    }

    override fun bindNav(id: Int) {
        navId = id
        for (r in arrayOf(historyRow, favoriteRow, reserveRow)) {
            if (r != null && r.size() > 0) r.item(0)?.nextFocusLeftId = id
        }
    }

    /** 退出：只放在资料卡最右边，图标在上、「退出账号」在下；聚焦时红底白字。 */
    private fun exitButton(click: View.OnClickListener, onFocused: Runnable?): View {
        val c = ctx!!
        val t = Ui.column(c)
        t.gravity = Gravity.CENTER
        t.isFocusable = true
        if (android.os.Build.VERSION.SDK_INT >= 26) t.setDefaultFocusHighlightEnabled(false)
        t.contentDescription = "退出账号"
        val ic = IconView(c, IconView.LOGOUT, 20)
        t.addView(ic, Ui.lp(Ui.dp(c, 20f), Ui.dp(c, 20f)))
        val tt = Ui.text(c, "退出账号", 11f, Ui.TEXT_2, false)
        val tl = Ui.lp(-2, -2)
        tl.topMargin = Ui.dp(c, 4f)
        t.addView(tt, tl)
        val paint = Runnable {
            val f = t.isFocused
            t.background = if (f) Ui.round(c, 0xFFFF453A.toInt(), 16f) else null
            val fg = if (f) 0xFFFFFFFF.toInt() else Ui.TEXT_2
            tt.setTextColor(fg)
            ic.setColor(fg)
        }
        paint.run()
        t.onFocusChangeListener = View.OnFocusChangeListener { _, f ->
            paint.run()
            if (f) onFocused?.run()
        }
        t.setOnClickListener(click)
        return t
    }
}
