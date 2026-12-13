package ink.pengfei.lvguo.ui.page

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.PlaybackHostActivity
import ink.pengfei.lvguo.PlayerActivity
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.model.Episode
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Account
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.store.Store
import ink.pengfei.lvguo.ui.IconDrawable
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.Page
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.widget.CommentsDialog
import ink.pengfei.lvguo.ui.widget.CoverBackdrop
import ink.pengfei.lvguo.ui.widget.FavoriteActions
import ink.pengfei.lvguo.ui.widget.FocusScrollView
import ink.pengfei.lvguo.ui.widget.LoginPrompt
import ink.pengfei.lvguo.ui.widget.RoundFrame
import ink.pengfei.lvguo.ui.widget.SkeletonView
import ink.pengfei.lvguo.ui.widget.TvDialog
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 详情页（全屏覆盖层）：海报 + 简介 + 收藏/喜欢 + 选集网格。
 *
 * 选集是短剧的核心操作，所以直接铺成网格（每行 8 个），
 * 焦点上下移动即可，不需要额外的"换页"动作。
 *
 * 数据来源：album_detail 旁路（2026-10-21 实测免签可用）——
 * 一次请求同时给出介绍/评分/热度/免费标识/演员/多季信息/完整选集。
 * 只有网络失败时才降级：用榜单带出的数据（标题/封面/集数/第 1 集 vid）渲染，
 * 保证"能看"——从第 1 集播放。
 */
open class DetailPage : Page() {
    companion object {
        private const val COLS = 5   // 手机竖屏：选集按钮更大，方便触屏点击
    }

    private var seriesId: String? = null
    private var fallbackTitle: String? = null
    private var fallbackCover: String? = null
    private var series: Series? = null
    private var detail: Repo.Detail? = null
    private var loading = false
    private var loadGeneration = 0
    private var infoSkeleton: SkeletonView? = null
    /** true = 详情接口失败，当前是降级渲染 */
    private var degraded = false

    private var scroll: ScrollView? = null
    private var rangeHost: LinearLayout? = null
    private var compactHeader = false
    private var poster: ImageView? = null
    private var titleView: TextView? = null
    private var meta: TextView? = null
    private var intro: TextView? = null
    private var actors: TextView? = null
    private var favBtn: TextView? = null
    private var likeBtn: TextView? = null
    private var playBtn: TextView? = null
    private var commentBtn: TextView? = null
    private var reserveBtn: TextView? = null
    private var reserved = false
    private var reserveBusy = false
    private var seasonLabel: TextView? = null
    private var seasonScroll: HorizontalScrollView? = null
    private var seasonTabs: LinearLayout? = null
    private var episodeHeader: LinearLayout? = null
    private var hotTag: TextView? = null
    private var episodeHost: LinearLayout? = null
    private var epHint: TextView? = null
    private var actions: LinearLayout? = null
    private var degradedCard: View? = null
    private var seasonRequestAlbum: String? = null
    private var seasonRequestPending = false
    private var seasonRequestResolved = false
    private var continueIndex = 0
    private var detailBackdrop: CoverBackdrop? = null
    private var navId = 0
    private val knownSeasonLists = HashMap<String, List<Repo.Season>>()
    private var episodeEntry: View? = null

    override fun build(): View {
        val c = ctx!!
        val root = FrameLayout(c)
        root.setBackgroundColor(Ui.BG)
        detailBackdrop = CoverBackdrop(c)
        root.addView(detailBackdrop, FrameLayout.LayoutParams(-1, -1))

        val heightDp = (c.resources.displayMetrics.heightPixels / c.resources.displayMetrics.density).toInt()
        compactHeader = heightDp < 480
        val col = Ui.column(c)
        col.clipChildren = true
        col.setPadding(0, Ui.dp(c, if (compactHeader) 16f else 24f), 0, Ui.dp(c, 12f))
        scroll = FocusScrollView(c)
        scroll!!.isVerticalScrollBarEnabled = false
        scroll!!.setFillViewport(true)
        scroll!!.overScrollMode = View.OVER_SCROLL_NEVER
        scroll!!.addView(col, FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        // ---- 头部
        val head = Ui.row(c)
        head.clipChildren = false
        head.clipToPadding = false
        head.gravity = Gravity.TOP
        head.setPadding(Ui.dp(c, 16f), Ui.dp(c, 8f), Ui.dp(c, 16f), 0)

        poster = ImageView(c)
        poster!!.scaleType = ImageView.ScaleType.CENTER_CROP
        poster!!.background = Ui.round(c, Ui.SURFACE, 14f)
        poster!!.clipToOutline = true
        poster!!.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) {
                o.setRoundRect(0, 0, v.width, v.height, Ui.dp(c, 14f).toFloat())
            }
        }
        val posterHeight = max(80, min(180, (heightDp * .30f).toInt()))
        // 用外层容器裁圆角（与海报卡一致），软件渲染的盒子上也能保证圆角。
        val posterFrame = RoundFrame(c, 16f)
        posterFrame.background = Ui.round(c, Ui.SURFACE, 16f)
        posterFrame.addView(poster, FrameLayout.LayoutParams(-1, -1))
        head.addView(posterFrame, Ui.lp(Ui.dp(c, (posterHeight * .727f).roundToInt().toFloat()), Ui.dp(c, posterHeight.toFloat())))

        val info = Ui.column(c)
        info.clipChildren = false
        info.clipToPadding = false
        info.setPadding(Ui.dp(c, 20f), 0, 0, 0)

        hotTag = Ui.text(c, "", 11f, Ui.PRIMARY, true)
        hotTag!!.background = Ui.pill(c, Ui.TINT_PRIMARY)
        hotTag!!.setPadding(Ui.dp(c, 10f), Ui.dp(c, 4f), Ui.dp(c, 10f), Ui.dp(c, 4f))
        hotTag!!.visibility = View.GONE

        // 「新剧/热播」标签跟在剧名后面，不再单独占一行（否则下方选集被挤出屏幕）
        val titleRow = Ui.row(c)
        titleRow.gravity = Gravity.CENTER_VERTICAL
        titleView = Ui.text(c, "", if (compactHeader) 20f else 23f, Ui.TEXT, true)
        titleView!!.maxLines = 1
        titleView!!.ellipsize = android.text.TextUtils.TruncateAt.END
        titleRow.addView(titleView, Ui.lp(-2, -2, 1f))   // 宽度随文字，太长时先压缩剧名
        val hotTagLp = Ui.lp(-2, -2)
        hotTagLp.leftMargin = Ui.dp(c, 12f)
        titleRow.addView(hotTag, hotTagLp)
        info.addView(titleRow, Ui.lp(-2, -2))

        infoSkeleton = SkeletonView(c, 1, 1, 0, 1)
        info.addView(infoSkeleton, Ui.lp(-1, Ui.dp(c, if (compactHeader) 32f else 72f)))
        meta = Ui.text(c, "", 13f, Ui.TEXT_3, false)
        val metaLp = Ui.lp(-1, -2)
        metaLp.topMargin = Ui.dp(c, 6f)
        meta!!.maxLines = 1
        meta!!.ellipsize = android.text.TextUtils.TruncateAt.END
        info.addView(meta, metaLp)

        intro = Ui.ellipsis(c, "", 14f, Ui.TEXT_2, 2)
        val introLp = Ui.lp(-1, -2)
        introLp.topMargin = Ui.dp(c, if (compactHeader) 6f else 8f)
        info.addView(intro, introLp)

        actors = Ui.text(c, "", 13f, Ui.TEXT_3, false)
        actors!!.maxLines = 1
        actors!!.ellipsize = android.text.TextUtils.TruncateAt.END
        val actorsLp = Ui.lp(-1, -2)
        actorsLp.topMargin = Ui.dp(c, 6f)
        info.addView(actors, actorsLp)

        // 操作按钮
        actions = Ui.row(c)
        actions!!.clipChildren = false
        actions!!.clipToPadding = false
        val actLp = Ui.lp(-1, -2)
        actLp.topMargin = Ui.dp(c, if (compactHeader) 6f else 10f)

        playBtn = Ui.action(c, "开始播放", IconView.PLAY, false)
        playBtn!!.setTextSize(15f)
        playBtn!!.gravity = Gravity.CENTER
        playBtn!!.isFocusable = true
        playBtn!!.isFocusableInTouchMode = true
        playBtn!!.setIncludeFontPadding(false)
        playBtn!!.setTextColor(Ui.TEXT)
        Ui.buttonState(playBtn!!, false, false)
        playBtn!!.setOnClickListener { play(continueIndex, true) }
        actions!!.addView(playBtn, Ui.lp(Ui.dp(c, 136f), Ui.dp(c, if (compactHeader) 40f else 46f)))

        // 预约按钮：仅未上线的剧/季出现（替代「开始播放」），主动预约追更入口
        reserveBtn = Ui.action(c, "预约", IconView.STAR, false)
        reserveBtn!!.setTextSize(15f)
        reserveBtn!!.gravity = Gravity.CENTER
        reserveBtn!!.isFocusable = true
        reserveBtn!!.isFocusableInTouchMode = true
        reserveBtn!!.setIncludeFontPadding(false)
        reserveBtn!!.setTextColor(Ui.TEXT)
        Ui.buttonState(reserveBtn!!, false, false)
        reserveBtn!!.visibility = View.GONE
        reserveBtn!!.setOnClickListener { toggleReserve() }
        actions!!.addView(reserveBtn, Ui.lp(Ui.dp(c, 176f), Ui.dp(c, if (compactHeader) 40f else 46f)))

        favBtn = iconButton("追剧", IconView.STAR)
        favBtn!!.setOnClickListener {
            if (seriesId == null) return@setOnClickListener
            FavoriteActions.toggle(host!!, seriesId!!, displayTitle() ?: "", usableCover() ?: "", firstVid() ?: "") {
                refreshToggles()
                host!!.toast(if (Store.isFavorite(seriesId)) "已加入追剧" else "已取消追剧")
            }
        }
        val favLp = Ui.lp(-2, Ui.dp(c, if (compactHeader) 40f else 52f))
        favLp.leftMargin = Ui.dp(c, 14f)
        actions!!.addView(favBtn, favLp)

        val comments = iconButton("剧评", IconView.COMMENT)
        commentBtn = comments
        comments.setOnClickListener { if (seriesId != null) CommentsDialog.show(host!!, seriesId!!) }
        val commentLp = Ui.lp(-2, Ui.dp(c, if (compactHeader) 40f else 52f))
        commentLp.leftMargin = Ui.dp(c, 10f)
        actions!!.addView(comments, commentLp)
        info.addView(actions, actLp)
        head.addView(info, Ui.lp(0, -2, 1f))
        col.addView(head, Ui.lp(-1, -2))

        seasonLabel = Ui.text(c, "选择季度", 12f, Ui.TEXT_3, false)
        Ui.padding(seasonLabel!!, 16f, 18f, 16f, 8f)
        seasonLabel!!.visibility = View.GONE
        col.addView(seasonLabel, Ui.lp(-1, -2))
        seasonScroll = HorizontalScrollView(c)
        seasonScroll!!.isHorizontalScrollBarEnabled = false
        seasonScroll!!.setFillViewport(true)
        seasonScroll!!.visibility = View.GONE
        seasonTabs = Ui.row(c)
        seasonScroll!!.addView(seasonTabs)
        val seasonsLp = Ui.lp(-1, -2)
        seasonsLp.setMargins(Ui.dp(c, 16f), Ui.dp(c, if (compactHeader) 6f else 10f), Ui.dp(c, 16f), Ui.dp(c, if (compactHeader) 8f else 14f))
        col.addView(seasonScroll, seasonsLp)

        // ---- 选集
        episodeHeader = Ui.row(c)
        episodeHeader!!.setPadding(Ui.dp(c, 16f), Ui.dp(c, 24f), Ui.dp(c, 16f), 0)
        val ac = View(c)
        ac.visibility = View.GONE  // 分区标题统一不加色条
        episodeHeader!!.addView(ac, Ui.lp(Ui.dp(c, 4f), Ui.dp(c, 18f)))
        val epTitle = Ui.text(c, "选集", 21f, Ui.TEXT, true)
        val etLp = Ui.lp(-2, -2)
        etLp.leftMargin = Ui.dp(c, 12f)
        episodeHeader!!.addView(epTitle, etLp)
        epHint = Ui.text(c, "", 12f, Ui.TEXT_3, false)
        val ehLp = Ui.lp(-2, -2)
        ehLp.leftMargin = Ui.dp(c, 10f)
        episodeHeader!!.addView(epHint, ehLp)
        col.addView(episodeHeader, Ui.lp(-1, -2))
        episodeHeader!!.visibility = View.GONE

        rangeHost = Ui.column(c)
        rangeHost!!.setPadding(Ui.dp(c, 16f), Ui.dp(c, if (compactHeader) 8f else 14f), Ui.dp(c, 16f), Ui.dp(c, if (compactHeader) 4f else 10f))
        col.addView(rangeHost, Ui.lp(-1, -2))
        episodeHost = Ui.column(c)
        episodeHost!!.setPadding(Ui.dp(c, 16f), Ui.dp(c, 4f), Ui.dp(c, 16f), Ui.dp(c, 24f))
        col.addView(episodeHost, Ui.lp(-1, -2))

        return root
    }

    /** 降级提示卡：剧集列表不可用时显示，带重试按钮 */
    private fun buildDegradedCard(): View {
        val c = ctx!!
        val card = Ui.column(c)
        card.background = Ui.roundStroke(c, Ui.FILL_2, 16f, 0x00000000, 1f)
        card.setPadding(Ui.dp(c, 26f), Ui.dp(c, 22f), Ui.dp(c, 26f), Ui.dp(c, 22f))

        card.addView(Ui.text(c, "详情暂时未能加载", 16f, Ui.TEXT, true), Ui.lp(-1, -2))
        val t2 = Ui.text(c, "请检查网络后重试。", 13f, Ui.TEXT_3, false)
        val lp2 = Ui.lp(-1, -2)
        lp2.topMargin = Ui.dp(c, 8f)
        card.addView(t2, lp2)

        val retry = TextView(c)
        retry.text = "重新加载"
        retry.setTextSize(13f)
        retry.gravity = Gravity.CENTER
        retry.isFocusable = true
        retry.setIncludeFontPadding(false)
        retry.setTextColor(Ui.TEXT)
        Ui.tile(retry, false, true, 100f)
        retry.setPadding(Ui.dp(c, 22f), Ui.dp(c, 10f), Ui.dp(c, 22f), Ui.dp(c, 10f))
        retry.onFocusChangeListener = View.OnFocusChangeListener { _, has -> Ui.tile(retry, has, true, 100f) }
        retry.setOnClickListener {
            degraded = false
            detail = null
            load(true)
        }
        val rlp = Ui.lp(-2, -2)
        rlp.topMargin = Ui.dp(c, 16f)
        card.addView(retry, rlp)
        return card
    }

    private fun iconButton(label: String, icon: Int): TextView {
        val b = Ui.action(ctx!!, label, icon, false)
        b.onFocusChangeListener = View.OnFocusChangeListener { v, has -> paintToggle(v, has) }
        return b
    }

    /** 已追剧：未聚焦时主题色文字 + 实心星；聚焦时用聚焦配色（不再主题色叠主题色导致看不见），星仍是实心。 */
    private fun paintToggle(view: View, focused: Boolean) {
        val b = view as TextView
        val on = view === favBtn && Store.isFavorite(seriesId)
        Ui.buttonState(b, focused, false)
        if (on && !focused) b.setTextColor(Ui.ACCENT_TEXT)
        if (view === favBtn) {
            Ui.icon(b, IconView.STAR, b.currentTextColor, 18)
            if (b.compoundDrawables[0] is IconDrawable) (b.compoundDrawables[0] as IconDrawable).setFilled(on)
        }
    }

    /** 完整数据入口（首页/筛选/搜索/我的 都传 Series 对象，带第 1 集 vid） */
    fun setSeries(s: Series?) {
        series = s
        seriesId = s?.seriesId
        fallbackTitle = s?.title
        fallbackCover = s?.cover
        resetView()
    }

    /** 兼容旧签名：只有 id/标题/封面时也能开 */
    @JvmOverloads
    fun setSeries(seriesId: String?, title: String?, cover: String?) {
        val s = Series()
        s.seriesId = seriesId
        s.title = title
        s.cover = cover
        setSeries(s)
    }

    private fun usableCover(): String? {
        val c = Store.bestCover(seriesId, fallbackCover)
        if (Store.usableCover(c)) return c
        if (detail != null && detail!!.episodes.isNotEmpty()) {
            val episodeCover = detail!!.episodes[0].cover
            if (Store.usableCover(episodeCover)) return episodeCover
        }
        return null
    }

    private fun resetView() {
        loadGeneration++
        detail = null
        degraded = false
        loading = false
        reserved = false
        seasonRequestAlbum = null
        seasonRequestPending = false
        seasonRequestResolved = false
        continueIndex = 0
        titleView!!.text = fallbackTitle ?: ""
        playBtn!!.text = "开始播放"
        playBtn!!.visibility = View.VISIBLE
        if (reserveBtn != null) reserveBtn!!.visibility = View.GONE
        intro!!.text = ""
        intro!!.visibility = View.VISIBLE
        actors!!.text = ""
        actors!!.visibility = View.GONE
        meta!!.text = ""
        hotTag!!.visibility = View.GONE
        hotTag!!.text = ""
        if (seasonScroll != null) {
            seasonScroll!!.visibility = View.GONE
            seasonTabs!!.removeAllViews()
            setEpisodeHeaderSpacing(false)
        }
        episodeHost!!.removeAllViews()
        rangeHost!!.removeAllViews()
        if (degradedCard != null) {
            episodeHost!!.removeView(degradedCard)
            degradedCard = null
        }
        epHint!!.text = ""
        poster!!.setImageDrawable(null)
        val cover = usableCover()
        if (cover != null) {
            host!!.setCoverBackground(cover)
            detailBackdrop!!.showCover(cover, true)
            ImageLoader.load(cover, poster, Ui.dp(ctx!!, 192f), Ui.dp(ctx!!, 264f))
            Store.updateCover(seriesId, cover)
        }
        refreshToggles()
    }

    fun onEnter() {
        scroll!!.scrollTo(0, 0)
        load(false)
        playBtn!!.post { playBtn!!.requestFocus(); scroll!!.scrollTo(0, 0) }
    }

    fun onLeave() {
        // 不主动清海报：返回首页立刻再进同一部剧时能秒开
    }

    private fun load(force: Boolean) {
        if (seriesId == null || loading) return
        if (detail != null && !force) {
            render()
            return
        }
        loading = true
        val token = ++loadGeneration
        val id = seriesId
        infoSkeleton!!.visibility = View.VISIBLE
        meta!!.visibility = View.GONE
        intro!!.visibility = View.GONE
        actors!!.visibility = View.GONE
        showEpisodeSkeleton()
        epHint!!.text = "加载中…"
        App.io().execute {
            var d: Repo.Detail? = null
            var err: String? = null
            try {
                d = if (force) Repo.retryDetail(id) else Repo.detail(id)
            } catch (e: Throwable) {
                err = e.message
            }
            val dd = d
            val ee = err
            host!!.runOnUiThread {
                if (token != loadGeneration) return@runOnUiThread
                infoSkeleton!!.visibility = View.GONE
                meta!!.visibility = View.VISIBLE
                loading = false
                if (dd != null) {
                    detail = dd
                    degraded = false
                    render()
                } else {
                    // 详情拿不到 → 降级渲染（不挡用户观看）
                    degraded = true
                    renderDegraded(ee)
                }
            }
        }
    }

    private fun displayTitle(): String? {
        if (detail != null && detail!!.title.isNotEmpty()) return detail!!.title
        return fallbackTitle
    }

    /** 当前可用的第 1 集 vid：优先榜单带出，其次收藏/历史里留存的 */
    private fun firstVid(): String? {
        if (series != null && !series!!.firstVid.isNullOrEmpty()) return series!!.firstVid
        for (it in Store.history()) {
            if (seriesId != null && seriesId == it.seriesId && !it.vid.isNullOrEmpty()) return it.vid
        }
        val favorite = historyItem()
        if (favorite != null && !favorite.vid.isNullOrEmpty()) return favorite.vid
        return null
    }

    private fun historyItem(): Store.Item? {
        var history: Store.Item? = null
        for (it in Store.history()) {
            if (seriesId != null && seriesId == it.seriesId) {
                history = it
                break
            }
        }
        var shelfProgress: Store.Item? = null
        for (it in Store.favorites()) {
            if (seriesId != null && seriesId == it.seriesId && it.progressTime > 0 &&
                (shelfProgress == null || it.progressTime > shelfProgress!!.progressTime)
            ) shelfProgress = it
        }
        return if (shelfProgress != null && (history == null || shelfProgress!!.progressTime > history!!.time)) shelfProgress else history
    }

    // ------------------------------------------------------------ 渲染：完整模式

    private fun render() {
        if (detail == null) return
        val cover = usableCover()
        if (cover != null) {
            host!!.setCoverBackground(cover)
            detailBackdrop!!.showCover(cover, true)
            ImageLoader.load(cover, poster, Ui.dp(ctx!!, 192f), Ui.dp(ctx!!, 264f))
            Store.updateCover(seriesId, cover)
        }
        if (degradedCard != null) {
            episodeHost!!.removeView(degradedCard)
            degradedCard = null
        }
        titleView!!.text = displayTitle() ?: ""
        renderIntro()

        // 演员（intro 下方一行，没有则隐藏）
        if (!compactHeader && detail!!.actors.isNotEmpty()) {
            val ab = StringBuilder("主演：")
            for (i in detail!!.actors.indices) {
                if (i > 0) ab.append(" / ")
                ab.append(detail!!.actors[i])
            }
            actors!!.text = ab
            actors!!.visibility = View.VISIBLE
        } else {
            actors!!.visibility = View.GONE
        }

        // 运营标签（爆剧/热播）
        if (!compactHeader && detail!!.hotTag.isNotEmpty()) {
            hotTag!!.text = detail!!.hotTag
            hotTag!!.visibility = View.VISIBLE
        } else {
            hotTag!!.visibility = View.GONE
        }

        val seasonsLoading = loadSeasons()

        val metaText = StringBuilder()
        val cnt = detail!!.episodes.size
        if (!seasonsLoading && cnt > 0) metaText.append("全 ").append(cnt).append(" 集")
        if (!seasonsLoading && detail!!.seasonIndex > 0) {
            if (metaText.isNotEmpty()) metaText.append("   ·   ")
            metaText.append("第 ").append(detail!!.seasonIndex).append(" 季")
        } else if (!seasonsLoading && detail!!.multiSeason) {
            if (metaText.isNotEmpty()) metaText.append("   ·   ")
            metaText.append("多季")
        }
        if (detail!!.rating.isNotEmpty()) {
            if (metaText.isNotEmpty()) metaText.append("   ·   ")
            metaText.append(detail!!.rating)
        }
        if (detail!!.heatText.isNotEmpty()) {
            if (metaText.isNotEmpty()) metaText.append("   ·   ")
            metaText.append("热度 ").append(detail!!.heatText)
        }
        if (detail!!.payType == 0) {
            if (metaText.isNotEmpty()) metaText.append("   ·   ")
            metaText.append("免费")
        } else if (detail!!.payType > 0) {
            if (metaText.isNotEmpty()) metaText.append("   ·   ")
            metaText.append("付费")
        }
        meta!!.text = metaText

        // 历史页数据有延迟时，收藏页按 App 的 read_progress/get 回读进度作为续播补充。
        val progress = historyItem()
        if (progress != null) continueIndex = max(0, min(cnt - 1, progress.episodeIndex))
        val cur: Episode? = if (cnt > 0) detail!!.episodes[min(continueIndex, cnt - 1)] else null
        playBtn!!.text = if (continueIndex > 0) "继续播放" else "开始播放"

        epHint!!.text = if (seasonsLoading) "" else if (cnt > 0) {
            if (continueIndex > 0) "已看 ${cur?.index ?: continueIndex + 1}/$cnt 集" else "共 $cnt 集"
        } else ""
        if (!seasonsLoading) buildEpisodes()
        refreshToggles()
        updateReserveState()
    }

    // ------------------------------------------------------------ 渲染：降级模式

    private fun renderIntro() {
        val introText = detail?.intro
        val available = !introText.isNullOrEmpty()
        intro!!.text = if (available) introText!!.replace("\n", " ") else ""
        intro!!.visibility = if (available) View.VISIBLE else View.GONE
    }

    private fun renderDegraded(err: String?) {
        android.util.Log.w("DetailPage", "Detail unavailable: $seriesId : $err")
        rangeHost!!.removeAllViews()
        rangeHost!!.visibility = View.GONE
        seasonTabs!!.removeAllViews()
        seasonScroll!!.visibility = View.GONE
        setEpisodeHeaderSpacing(false)
        titleView!!.text = displayTitle() ?: ""
        renderIntro()

        val metaText = StringBuilder()
        var cnt = if (detail != null) detail!!.episodes.size else 0
        if (cnt <= 0 && series != null) cnt = series!!.episodeCount
        if (cnt > 0) metaText.append("全 ").append(cnt).append(" 集")
        if (series != null && series!!.durationSec > 0) {
            val min = (series!!.durationSec / 60f).roundToInt()
            if (min > 0) {
                if (metaText.isNotEmpty()) metaText.append("   ·   ")
                metaText.append("约 ").append(min).append(" 分钟")
            }
        }
        metaText.append("   ·   短剧")
        meta!!.text = metaText

        // 播放按钮文案：有历史且带 vid（第 2 集起）→ 继续播放第 N 集；否则从第 1 集
        val his = historyItem()
        val canResume = his != null && !his.vid.isNullOrEmpty() && his.lastEpisode > 1
        playBtn!!.text = if (canResume) "继续播放" else "开始播放"

        epHint!!.text = "暂不可用"
        episodeHost!!.removeAllViews()
        degradedCard = buildDegradedCard()
        episodeHost!!.addView(degradedCard, Ui.lp(-1, -2))
        refreshToggles()
        updateReserveState()
    }

    /** 未上线的剧/季 → 显示「预约」替代「开始播放」；上线或降级可播的隐藏预约、显示播放。 */
    private fun updateReserveState() {
        val playable = (detail != null && detail!!.episodes.isNotEmpty()) || (degraded && firstVid() != null)
        if (reserveBtn == null || playBtn == null) return
        playBtn!!.visibility = if (playable) View.VISIBLE else View.GONE
        reserveBtn!!.visibility = if (playable) View.GONE else View.VISIBLE
        if (!playable) {
            applyReserveLabel()
            if (!reserveBtn!!.hasFocus() && !playBtn!!.hasFocus()) reserveBtn!!.post { reserveBtn!!.requestFocus() }
            // 后台回读是否已预约（只有未上线时才查，不拖慢正常详情）
            val sid = seriesId
            App.pool().execute {
                var isReserved = false
                try {
                    for (e in Account.reservations(false).items) {
                        if (sid != null && sid == e.seriesId) {
                            isReserved = true
                            break
                        }
                    }
                } catch (ignored: Exception) {
                }
                val r = isReserved
                host!!.runOnUiThread {
                    if (sid != null && sid == seriesId) {
                        reserved = r
                        applyReserveLabel()
                    }
                }
            }
        }
    }

    private fun applyReserveLabel() {
        if (reserveBtn != null) reserveBtn!!.text = if (reserved) "已预约" else "预约"
    }

    private fun toggleReserve() {
        if (seriesId == null || reserveBusy) return
        if (!Session.loggedIn()) {
            LoginPrompt.showForFeature(host, "登录后可预约上线提醒，开播第一时间在「我的」查看。")
            return
        }
        if (reserved) {   // 取消预约必须二次确认，防误触
            TvDialog.confirm(host!!, "取消预约？", "《${displayTitle()}》上线后将不再提醒。", "取消预约") { applyReserve(false) }
            return
        }
        applyReserve(true)
    }

    private fun applyReserve(add: Boolean) {
        if (seriesId == null || reserveBusy) return
        reserveBusy = true
        val sid = seriesId
        App.pool().execute {
            var err: String? = null
            try {
                Account.setReservation(sid, add)
            } catch (e: Exception) {
                err = e.message
            }
            val error = err
            host!!.runOnUiThread {
                reserveBusy = false
                if (sid != seriesId) return@runOnUiThread
                if (error != null) {
                    host!!.toast(error)
                    return@runOnUiThread
                }
                reserved = add
                applyReserveLabel()
                host!!.toast(if (add) "已预约" else "已取消预约")
            }
        }
    }

    private fun refreshToggles() {
        if (favBtn != null) {
            favBtn!!.text = if (Store.isFavorite(seriesId)) "已追剧" else "追剧"
            paintToggle(favBtn!!, favBtn!!.hasFocus())
        }
        if (likeBtn != null) {
            likeBtn!!.text = if (Store.isLiked(seriesId)) "已喜欢" else "喜欢"
            paintToggle(likeBtn!!, likeBtn!!.hasFocus())
        }
    }

    private fun buildEpisodes() {
        val c = ctx!!
        episodeHost!!.removeAllViews()
        rangeHost!!.removeAllViews()
        scroll!!.scrollTo(0, 0)
        rangeHost!!.visibility = if (detail != null && detail!!.episodes.size > 100) View.VISIBLE else View.GONE
        if (detail == null || detail!!.episodes.isEmpty()) return
        val episodeLabel = Ui.text(c, "选择剧集", 12f, Ui.TEXT_3, false)
        Ui.padding(episodeLabel, 0f, 8f, 0f, 8f)
        episodeHost!!.addView(episodeLabel)
        if (detail!!.episodes.size > 100) {
            val rangeLabel = Ui.text(c, "集数范围", 12f, Ui.TEXT_3, false)
            Ui.padding(rangeLabel, 0f, 0f, 0f, 8f)
            rangeHost!!.addView(rangeLabel)
        }

        val ranges = HorizontalScrollView(c)
        ranges.isHorizontalScrollBarEnabled = false
        val tabs = Ui.row(c)
        ranges.addView(tabs)
        if (detail!!.episodes.size > 100) rangeHost!!.addView(ranges, Ui.lp(-1, Ui.dp(c, 44f)))
        val target = Ui.column(c)
        episodeHost!!.addView(target, Ui.lp(-1, -2))
        val buttons = ArrayList<TextView>()
        val selected = intArrayOf(continueIndex / 100)
        var page = 0
        while (detail!!.episodes.size > 100 && page * 100 < detail!!.episodes.size) {
            val range = page
            val tab = Ui.action(c, "${page * 100 + 1}～${min(page * 100 + 100, detail!!.episodes.size)}", IconView.EPISODES, false)
            tab.setCompoundDrawables(null, null, null, null)
            tab.compoundDrawablePadding = 0
            paintRangeTab(tab, false, page == selected[0])
            val lp = Ui.lp(Ui.dp(c, 104f), Ui.dp(c, 36f))
            lp.rightMargin = Ui.dp(c, 10f)
            tabs.addView(tab, lp)
            buttons.add(tab)
            tab.onFocusChangeListener = View.OnFocusChangeListener { _, focus -> paintRangeTab(tab, focus, range == selected[0]) }
            tab.setOnClickListener {
                selected[0] = range
                buildEpisodeRange(target, range)
                scroll!!.smoothScrollTo(0, 0)
                for (n in buttons.indices) {
                    val t = buttons[n]
                    paintRangeTab(t, t.hasFocus(), n == range)
                }
                tab.requestFocus()
            }
            page++
        }
        if (buttons.isNotEmpty()) {
            val last = buttons[buttons.size - 1]
            last.id = View.generateViewId()
            last.nextFocusRightId = last.id   // 最后一个范围页签右键停住
            val cur0 = buttons[selected[0]]
            if (cur0.id == View.NO_ID) cur0.id = View.generateViewId()
            for (act in arrayOf(playBtn, favBtn, commentBtn)) if (act != null) act.nextFocusDownId = cur0.id
        }
        if (buttons.isNotEmpty()) {
            val current = buttons[selected[0]]
            paintRangeTab(current, current.hasFocus(), true)
            ranges.post { ranges.smoothScrollTo(current.left, 0) }
        }
        buildEpisodeRange(target, selected[0])
    }

    private fun paintRangeTab(tab: TextView, focus: Boolean, selected: Boolean) {
        Ui.tile(tab, focus, selected, 100f)
    }

    private fun buildEpisodeRange(target: LinearLayout, page: Int) {
        val c = ctx!!
        target.removeAllViews()
        episodeEntry = null
        // 短剧选集比影视长文案更重要：更大的遥控器可点击区域。
        val btnH = Ui.dp(c, 48f)
        val gap = Ui.dp(c, 10f)

        var row: LinearLayout? = null
        val start = page * 100
        val end = min(start + 100, detail!!.episodes.size)
        for (i in start until end) {
            if ((i - start) % COLS == 0) {
                row = Ui.row(c)
                val rlp = Ui.lp(-1, -2)
                rlp.bottomMargin = gap
                target.addView(row, rlp)
            }
            val idx = i
            val ep = detail!!.episodes[i]
            val b = TextView(c)
            b.text = (if (ep.index > 0) ep.index else i + 1).toString()
            b.setTextSize(16f)
            b.gravity = Gravity.CENTER
            val isContinue = i == continueIndex
            b.isFocusable = true
            b.setIncludeFontPadding(false)
            b.setFontFeatureSettings("tnum")
            Ui.tile(b, false, isContinue, 12f)
            b.onFocusChangeListener = View.OnFocusChangeListener { v, has -> Ui.tile(v as TextView, has, isContinue, 12f) }
            b.setOnClickListener { play(idx) }
            b.id = View.generateViewId()
            if ((i - start) % COLS == COLS - 1 || i == end - 1) b.nextFocusRightId = b.id   // 行尾右键停住
            // 从上方按钮往下：落在「继续看的那一集」（不在本页就落在本页第一集），而不是正下方随便一集
            if (isContinue || (i == start && (continueIndex < start || continueIndex >= end))) episodeEntry = b
            val blp = Ui.lp(0, btnH, 1f)
            if ((i - start) % COLS != 0) blp.leftMargin = gap
            row!!.addView(b, blp)
        }
        if (episodeEntry != null && (rangeHost == null || rangeHost!!.visibility != View.VISIBLE)) {
            for (act in arrayOf(playBtn, favBtn, commentBtn)) if (act != null) act.nextFocusDownId = episodeEntry!!.id
        }
        val remainder = (end - start) % COLS
        if (row != null && remainder > 0) for (i in remainder until COLS) {
            val blank = Ui.lp(0, 1, 1f)
            blank.leftMargin = gap
            row.addView(View(c), blank)
        }
    }

    private fun loadSeasons(): Boolean {
        if (detail == null || !detail!!.multiSeason || detail!!.relatedAlbumId.isEmpty()) {
            seasonScroll!!.visibility = View.GONE
            seasonTabs!!.removeAllViews()
            setEpisodeHeaderSpacing(false)
            return false
        }
        val id = seriesId
        val album = detail!!.relatedAlbumId
        val generation = loadGeneration
        val known = knownSeasonLists[album]
        if (known != null) {
            renderSeasonTabs(known)
            return false
        }
        if (album == seasonRequestAlbum) {
            if (seasonRequestPending) return true
            if (seasonRequestResolved) {
                seasonTabs!!.removeAllViews()
                seasonScroll!!.visibility = View.GONE
                setEpisodeHeaderSpacing(false)
                return false
            }
        }
        seasonRequestAlbum = album
        seasonRequestPending = true
        seasonRequestResolved = false
        seasonScroll!!.visibility = View.VISIBLE
        seasonTabs!!.removeAllViews()
        setEpisodeHeaderSpacing(true)
        seasonTabs!!.addView(SkeletonView(ctx!!, SkeletonView.SEASONS, 1, 0, 1), Ui.lp(-1, Ui.dp(ctx!!, 46f)))
        App.io().execute {
            try {
                val seasons = Repo.seasonsQuick(id, album)
                host!!.runOnUiThread {
                    if (generation != loadGeneration || id != seriesId) return@runOnUiThread
                    seasonRequestPending = false
                    seasonRequestResolved = true
                    if (seasons.isNotEmpty()) knownSeasonLists[album] = ArrayList(seasons)
                    renderSeasonTabs(seasons)
                    // Publish the episode grid only after the season request has settled.
                    render()
                }
            } catch (error: Exception) {
                host!!.runOnUiThread {
                    if (generation != loadGeneration || id != seriesId) return@runOnUiThread
                    seasonRequestPending = false
                    seasonRequestResolved = true
                    seasonTabs!!.removeAllViews()
                    seasonScroll!!.visibility = View.GONE
                    setEpisodeHeaderSpacing(false)
                    // Season metadata is optional: show available episodes after the failure.
                    render()
                }
            }
        }
        return true
    }

    private fun renderSeasonTabs(seasonsIn: List<Repo.Season>) {
        val c = ctx!!
        seasonTabs!!.removeAllViews()
        val playable = ArrayList<Repo.Season>()
        if (seasonsIn.isNotEmpty()) for (item in seasonsIn) {
            if (item.episodes > 0 || (seriesId == item.id && detail != null && detail!!.episodes.isNotEmpty())) playable.add(item)
        }
        val seasons = playable
        if (seasons.size <= 1) {
            seasonScroll!!.visibility = View.GONE
            setEpisodeHeaderSpacing(false)
            return
        }
        seasonScroll!!.visibility = View.VISIBLE
        setEpisodeHeaderSpacing(true)
        for (season in seasons) {
            var exact = false
            for (row in seasons) if (seriesId == row.id) exact = true
            val current = seriesId == season.id || (!exact && detail != null && detail!!.seasonIndex == season.number)
            val available = current || season.episodes > 0
            val label = "第 ${season.number} 季"
            val tab = Ui.action(c, label, 0, false)
            tab.setCompoundDrawables(null, null, null, null)
            tab.compoundDrawablePadding = 0
            paintRangeTab(tab, false, current)
            tab.contentDescription = "$label，${season.title}"
            tab.onFocusChangeListener = View.OnFocusChangeListener { _, has -> paintRangeTab(tab, has, current) }
            tab.isEnabled = available
            tab.isFocusable = available
            if (!available) tab.alpha = .5f
            tab.setOnClickListener {
                if (current) return@setOnClickListener
                val s = Series()
                s.seriesId = season.id
                s.title = season.title
                s.cover = season.cover
                host!!.openDetail(s)
            }
            val lp = Ui.lp(-2, Ui.dp(c, if (compactHeader) 36f else 44f))
            lp.rightMargin = Ui.dp(c, 10f)
            seasonTabs!!.addView(tab, lp)
            if (current) tab.post { seasonScroll!!.smoothScrollTo(max(0, tab.left - Ui.dp(c, 24f)), 0) }
        }
    }

    private fun setEpisodeHeaderSpacing(hasSeasons: Boolean) {
        if (seasonLabel != null) seasonLabel!!.visibility = if (hasSeasons) View.VISIBLE else View.GONE
        if (episodeHeader == null) return
        episodeHeader!!.setPadding(Ui.dp(ctx!!, 16f), Ui.dp(ctx!!, if (hasSeasons) 8f else if (compactHeader) 16f else 24f), Ui.dp(ctx!!, 16f), 0)
    }

    private fun showEpisodeSkeleton() {
        val c = ctx!!
        val heightDp = (c.resources.displayMetrics.heightPixels / c.resources.displayMetrics.density).toInt()
        val rows = max(5, (heightDp - 160) / 60)
        seasonTabs!!.removeAllViews()
        seasonScroll!!.visibility = View.GONE
        setEpisodeHeaderSpacing(false)
        episodeHost!!.removeAllViews()
        rangeHost!!.removeAllViews()
        rangeHost!!.visibility = View.GONE
        episodeHost!!.addView(SkeletonView(c, SkeletonView.EPISODES, COLS, 44, rows), Ui.lp(-1, -2))
    }

    private fun play(index: Int) {
        play(index, false)
    }

    private fun play(indexIn: Int, resume: Boolean) {
        if (seriesId == null) return
        var index = indexIn
        val i = Intent(host, PlayerActivity::class.java)
        i.putExtra(PlaybackHostActivity.EXTRA_SERIES, seriesId)
        i.putExtra(PlaybackHostActivity.EXTRA_TITLE, displayTitle())
        val cover = usableCover()
        if (cover != null) i.putExtra(PlaybackHostActivity.EXTRA_COVER, cover)
        if (detail != null && detail!!.episodes.isNotEmpty()) {
            val saved = if (resume) historyItem() else null
            if (saved != null && saved.episodeIndex == index) {
                var position = saved.positionMs
                if (saved.durationMs > 0 && position >= saved.durationMs - 1000) {
                    position = 0
                    if (index + 1 < detail!!.episodes.size) index++
                }
                i.putExtra("position_ms", position)
            }
            i.putExtra(PlaybackHostActivity.EXTRA_INDEX, index)
            if (index >= 0 && index < detail!!.episodes.size) {
                val vid = detail!!.episodes[index].vid
                if (!vid.isNullOrEmpty()) {
                    i.putExtra(PlaybackHostActivity.EXTRA_VID, vid)
                    i.putExtra(PlaybackHostActivity.EXTRA_EPISODE_NO, detail!!.episodes[index].index)
                }
            }
        } else {
            // 降级模式：只带 vid（第 1 集或历史里记录的那一集）
            val his = historyItem()
            var vid = firstVid()
            var epNo = 1
            if (his != null && !his.vid.isNullOrEmpty() && his.lastEpisode > 1) {
                vid = his.vid
                epNo = his.lastEpisode
            }
            if (vid == null) {
                host!!.toast("暂无可播放内容")
                return
            }
            i.putExtra(PlaybackHostActivity.EXTRA_INDEX, 0)
            i.putExtra(PlaybackHostActivity.EXTRA_VID, vid)
            i.putExtra(PlaybackHostActivity.EXTRA_EPISODE_NO, epNo)
        }
        if (host is PlaybackHostActivity) (host as PlaybackHostActivity).releaseForExternalPlayback()
        host!!.startActivity(i)
    }

    override fun focusFirst() {
        if (playBtn != null) playBtn!!.requestFocus()
    }
}
