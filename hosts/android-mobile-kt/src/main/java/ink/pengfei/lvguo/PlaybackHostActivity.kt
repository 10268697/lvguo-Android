package ink.pengfei.lvguo

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.text.InputType
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.RelativeSizeSpan
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import ink.pengfei.lvguo.care.RestMode
import ink.pengfei.lvguo.care.WatchCare
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.media.CompatMediaPlayer
import ink.pengfei.lvguo.media.PlaybackCompatibility
import ink.pengfei.lvguo.media.PlaybackDiagnostics
import ink.pengfei.lvguo.media.PlaybackError
import ink.pengfei.lvguo.media.PlaybackRecoveryPolicy
import ink.pengfei.lvguo.media.PlaybackWarmup
import ink.pengfei.lvguo.media.StreamingSource
import ink.pengfei.lvguo.media.VideoCache
import ink.pengfei.lvguo.media.VideoDecoderSupport
import ink.pengfei.lvguo.model.Episode
import ink.pengfei.lvguo.model.Gear
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Account
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.LibrarySync
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.remote.PlaybackControl
import ink.pengfei.lvguo.store.Store
import ink.pengfei.lvguo.ui.IconDrawable
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.RootActivity
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.widget.CommentsDialog
import ink.pengfei.lvguo.ui.widget.DanmakuView
import ink.pengfei.lvguo.ui.widget.FavoriteActions
import ink.pengfei.lvguo.ui.widget.FocusScrollView
import ink.pengfei.lvguo.ui.widget.ProgressTrack
import ink.pengfei.lvguo.ui.widget.TvDialog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.*
import java.util.concurrent.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** TV playback with bounded streaming buffers and one episode of opening-data lookahead. */
open class PlaybackHostActivity : Activity(), SurfaceHolder.Callback {

    companion object {
        const val EXTRA_SERIES = "series_id"
        const val EXTRA_INDEX = "index"
        const val EXTRA_TITLE = "title"
        const val EXTRA_COVER = "cover"
        const val EXTRA_VID = "vid"
        const val EXTRA_EPISODE_NO = "episode_no"
        const val EXTRA_FEED = "feed"

        private const val MAX_WARMED_CLIPS = 3
        private const val WARMED_TTL_MS = 4 * 60_000L
        private const val BUFFERING_STALL_TIMEOUT_MS = 12_000L
        private const val PERFORMANCE_DOWNGRADE_COOLDOWN_MS = 120_000L
        private const val UP_NEXT_MS = 8000
        private const val SWITCH_COVER_DELAY_MS = 400L
        private const val DRAG_NONE = 0
        private const val DRAG_VERTICAL = 1
        private const val DRAG_SCRUB = 2

        private var timeoutDowngrades = 0

        private fun formatTime(millis: Int): String {
            val seconds = max(0, millis / 1000)
            return String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
        }

        private fun byteSize(bytes: Long): String =
            if (bytes >= 1024 * 1024) String.format(Locale.US, "%.1f MB", bytes / 1048576f)
            else if (bytes >= 1024) String.format(Locale.US, "%.0f KB", bytes / 1024f)
            else "$bytes B"

        @JvmStatic
        fun startFeed(context: Context) {
            if (context is RootActivity) {
                context.switchTab(RootActivity.TAB_FEED, false)
                return
            }
            context.startActivity(
                Intent(context, RootActivity::class.java)
                    .putExtra("open_tab", RootActivity.TAB_FEED)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
    }

    private class WarmedClip(
        val vid: String,
        val gear: Gear,
        val source: StreamingSource,
        val readyAt: Long = SystemClock.elapsedRealtime()
    )

    private class Bullet(val text: String, val offsetMs: Int, val likes: Long)

    private class Clip(val file: File, val gear: Gear) {
        fun exists(): Boolean = file.isFile && file.length() > 1024
    }

    private fun interface ChoiceAction {
        fun accept(index: Int)
    }

    private object Api24 {
        fun interface CopyCallback {
            fun onBitmap(bitmap: Bitmap?)
        }

        fun copySurface(view: SurfaceView, handler: Handler, callback: CopyCallback) {
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0 || !view.holder.surface.isValid) {
                callback.onBitmap(null)
                return
            }
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                PixelCopy.request(view, bmp, { result ->
                    if (result == PixelCopy.SUCCESS) callback.onBitmap(bmp)
                    else {
                        bmp.recycle()
                        callback.onBitmap(null)
                    }
                }, handler)
            } catch (error: Throwable) {
                bmp.recycle()
                callback.onBitmap(null)
            }
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private val preload = Executors.newFixedThreadPool(2)
    private val models = ConcurrentHashMap<String, FutureTask<List<Gear>>>()
    private val qualityChoices = LinkedHashMap<String, List<Gear>>()
    private val clips = ConcurrentHashMap<String, Clip>()
    private var preloadTask: Future<*>? = null
    private var feedPreloadTask: Future<*>? = null
    @Volatile private var preloadEpisodeVid: String? = null
    @Volatile private var feedPreloadSeriesId: String? = null
    @Volatile private var feedPreloadVid: String? = null
    private val warmLock = Any()
    private val warmedClips = LinkedHashMap<String, WarmedClip>(4, 0.75f, true)
    private val warmingByVid = ConcurrentHashMap<String, FutureTask<WarmedClip?>>()
    private val openingSources = Collections.newSetFromMap(ConcurrentHashMap<StreamingSource, Boolean>())

    private var queuedStream: StreamingSource? = null
    private var queuedFile: File? = null
    private var queuedGear: Gear? = null
    private var queuedEpisode = -1
    private var warmupRetryIndex = -1
    private var warmupRetries = 0
    private var lastKnownDuration = 0
    private var playbackStartedAt = 0L
    private var firstFrame = false
    private var startupRewound = false
    private var startupCorrection = false
    private var startupPosition = 0
    private var lastVideoSyncRecoveryAt = 0L
    private var lastMetricsSampleAt = 0L
    private var lastMetricsDataAt = 0L
    private var lastMetricsLogAt = 0L
    private var lastMetricsPosition = 0L
    private var lastMetricsFrames = -1
    private var lastMetricsDropped = -1
    private var startMonitor: Runnable? = null
    @Volatile private var sequence = 0

    private lateinit var root: FrameLayout
    private lateinit var loading: FrameLayout
    private lateinit var episodeOverlay: FrameLayout
    private lateinit var top: LinearLayout
    private lateinit var deck: LinearLayout
    private lateinit var episodeSheet: LinearLayout
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var time: TextView
    private lateinit var readyHint: TextView
    private lateinit var loadingText: TextView
    private lateinit var episodeButton: TextView
    private lateinit var centerToggle: FrameLayout
    private lateinit var centerToggleIcon: IconView
    private lateinit var timeline: ProgressTrack
    private lateinit var remain: TextView
    private lateinit var speedButton: TextView
    private lateinit var qualityButton: TextView
    private lateinit var previousButton: TextView
    private lateinit var nextButton: TextView
    private lateinit var playButton: TextView
    private lateinit var rewindButton: TextView
    private lateinit var forwardButton: TextView
    private lateinit var loadingDetail: TextView
    private lateinit var loadingProgress: ProgressBar
    private var bufferedPercent = 0
    private var episodeChromeBefore = false
    private var measuredSource: StreamingSource? = null
    private var measuredBytes = 0L
    private var measuredAt = 0L
    @Volatile private var openingReceivedBytes = 0L
    private var settingsDialog: Dialog? = null
    private var commentsDialog: Dialog? = null
    private var commentsOpen = false
    private var ended = false
    private var allFinished = false
    private var buffering = false
    private var speedLocked = false
    private var bufferingStartedAt = 0L
    private var lastTickAdvanceAt = 0L
    private var lastTickPosition = -1
    private var playbackSpeed = 1f
    private var appliedSpeed = 1f
    private var restorePosition = 0
    private var seekPreview = -1
    private var seekVersion = 0
    private var pendingResumePosition = 0
    private var progressSavedAt = 0L
    private var restorePaused = false
    private var keepRate = false
    private var lastEpisodeTapKey = KeyEvent.KEYCODE_UNKNOWN
    private var lastEpisodeTapAt = 0L
    private lateinit var episodeGrid: GridView
    private var lastControlId = 0
    private var episodePage = 0
    private lateinit var favoriteButton: TextView
    private var commentButton: TextView? = null
    private lateinit var danmakuButton: TextView
    private var moreButton: TextView? = null
    private lateinit var danmaku: DanmakuView

    private val bullets = ArrayList<Bullet>()
    private var bulletsTimed = false
    private var bulletNext = 0
    private var bulletLastPosition = 0
    private var bulletVid: String? = null

    private lateinit var switchCover: ImageView
    private lateinit var outgoingImage: ImageView
    private lateinit var incomingMask: View
    private lateinit var outgoingFrame: FrameLayout
    private var outgoingBitmap: Bitmap? = null
    private var switchAnimator: ValueAnimator? = null
    private var pendingSlideDir = 0
    private var feedSwitchToken = 0

    private var dragAxis = DRAG_NONE
    private var scrubbing = false
    private var scrubStartPos = 0
    private var scrubTargetMs = 0
    private var scrubDurationMs = 0
    private lateinit var scrubPill: LinearLayout
    private lateinit var scrubNow: TextView
    private lateinit var scrubTotal: TextView
    private val rangeTabs = ArrayList<TextView>()
    private val commitSeek = Runnable { commitPendingSeek() }

    private lateinit var surface: SurfaceView
    private var player: MediaPlayer? = null
    private var stream: StreamingSource? = null
    private var pendingStream: StreamingSource? = null
    private var surfaceReady = false
    private var prepared = false
    private var paused = false
    private var chromeVisible = false
    private var failed = false
    private var foreground = false
    private var resumeAfterPause = false
    private var releasedForBackground = false
    private var backgroundWasPaused = false
    private var backgroundResumePosition = 0
    @Volatile private var destroyed = false
    private var seriesId: String? = null
    private var seriesTitle: String? = null
    private var prefer: String? = "720p"
    private var episodes: List<Episode>? = null
    private var seriesDetail: Repo.Detail? = null
    private var index = 0
    private var degraded = false
    private var pendingFile: File? = null
    private var activeGear: Gear? = null
    private var pendingSequence = 0
    private val episodeCells = ArrayList<TextView>()
    private val controls = ArrayList<TextView>()
    private val verticalTools = HashSet<TextView>()
    private val hideTask = Runnable { if (!overlayOpen()) hideChrome() }

    private var embeddedIntent: Intent? = null
    private var embeddedActive = false
    private var compatSequence = -1
    private var reusePlayer = false
    private var reuseFeedPlayer = false
    @Volatile private var playbackCeiling = PlaybackCompatibility.maxShortSide()
    private var forcedAboveCeiling = false
    @Volatile private var rung = PlaybackCompatibility.RUNG_MEDIA3
    private var networkRetries = 0
    private var sourceRetries = 0
    private var profileRefreshes = 0
    private var decodeBusyRetries = 0
    private var waitingForNetwork = false
    private var profileRefreshInFlight = false
    private var recoveryPosition = 0
    private var recoveryVid: String? = null
    private var retainRung = false
    private var usingMedia3 = false
    private var rungFromTimeout = false
    private var performanceLagEvents = 0
    private var lastPerformanceDowngradeAt = 0L
    private var switchMessage: String? = null
    private var feedHadHistory = false
    private var feedHistoryCommitted = false

    private var browseSeriesId: String? = null
    private var browseDetail: Repo.Detail? = null
    private var browseEpisodes: List<Episode>? = null
    private var browseSeasons: List<Repo.Season>? = null
    private var browseSeasonRequest = 0
    private var episodeOverlayGen = 0
    private lateinit var episodeDetailBox: LinearLayout
    private lateinit var episodeSeasonTabs: LinearLayout
    private lateinit var episodeRangeTabsHost: LinearLayout
    private lateinit var episodeSeasonScroll: HorizontalScrollView
    private lateinit var episodeDetailCover: ImageView
    private lateinit var episodeDetailTitle: TextView
    private lateinit var episodeDetailMeta: TextView
    private lateinit var episodeDetailIntro: TextView
    private lateinit var episodePlayingStatus: TextView
    private lateinit var episodeCountText: TextView
    private val seasonTabViews = ArrayList<TextView>()
    private var seasonSkeletonAnimator: ObjectAnimator? = null

    private var jumpBuffer = ""
    private lateinit var jumpHint: TextView
    private var keypad: View? = null
    private lateinit var episodeRanges: View
    private var keypadDisplay: TextView? = null
    private var jumpPending = false
    private val jumpCommit = Runnable { jumpPending = false; jumpTo(false) }

    private var gestureDetector: GestureDetector? = null
    private var flingHandled = false
    private var swipeStartX = 0f
    private var swipeStartY = 0f

    private var loadingRequested = false
    private var loadingStartedAt = 0L
    private val delayedLoading = Runnable {
        if (!loadingRequested || destroyed || !foreground) return@Runnable
        loading.visibility = View.VISIBLE
        updateLoadingMeter()
        ui.removeCallbacks(loadingTick)
        ui.postDelayed(loadingTick, 500)
    }
    private val loadingTick = object : Runnable {
        override fun run() {
            if (destroyed || !foreground || loading.visibility != View.VISIBLE) return
            updateLoadingMeter()
            ui.postDelayed(this, 500)
        }
    }

    private lateinit var errorPanel: FrameLayout
    private lateinit var errorIcon: IconView
    private lateinit var errorTitle: TextView
    private lateinit var errorMessage: TextView
    private lateinit var errorCode: TextView
    private lateinit var noticeView: TextView
    private lateinit var errorActions: LinearLayout
    private lateinit var episodeCard: LinearLayout
    private lateinit var upNext: LinearLayout
    private lateinit var episodeCardNumber: TextView
    private lateinit var episodeCardSeries: TextView
    private lateinit var upNextTitle: TextView
    private lateinit var upNextFill: View
    private var shownError: PlaybackError? = null
    private var errorPosition = 0
    private var upNextCancelled = false
    private val waitForNetwork = object : Runnable {
        override fun run() {
            if (destroyed || !waitingForNetwork) return
            if (PlaybackError.online(this@PlaybackHostActivity)) {
                waitingForNetwork = false
                refreshPlaySource(recoveryVid)
                playAt(index)
                return
            }
            ui.postDelayed(this, 2000)
        }
    }
    private val noticeHide = Runnable {
        noticeView.animate().alpha(0f).translationY(-dp(8).toFloat()).setDuration(220)
            .withEndAction { noticeView.visibility = View.GONE }.start()
    }

    private var restSeconds: TextView? = null
    private var restStage = 0
    private var clockBadge: TextView? = null
    private var restEnforced = false
    private var clockShownAt = 0L
    private val clockHide = Runnable {
        clockBadge?.animate()?.alpha(0f)?.setDuration(300)
            ?.withEndAction { clockBadge?.visibility = View.GONE }?.start()
    }
    private val careTick = object : Runnable {
        override fun run() {
            ui.removeCallbacks(this)
            if (destroyed || isFinishing) return
            val now = System.currentTimeMillis()
            val left = RestMode.msUntilRest()
            if (left == 0L) {
                enforceRest()
                return
            }
            if (left > 0) {
                showRestCountdown(left)
                ui.postDelayed(this, 1000)
                return
            }
            hideRestCountdown()
            if (isPlayingNow()) {
                val clock = WatchCare.clockDue(now)
                if (clock != null) showClock(clock)
                val minutes = WatchCare.onWatching(now)
                if (minutes > 0) {
                    val label = "已连续观看 ${WatchCare.durationLabel(minutes)}，请适当休息"
                    val wait = if (clockShownAt > 0) max(0L, clockShownAt + 5000 - SystemClock.uptimeMillis()) else 0L
                    if (wait > 0) ui.postDelayed({ if (!destroyed && !restPanelVisible()) notice(label, 5000) }, wait)
                    else notice(label, 5000)
                }
            }
            ui.postDelayed(this, 1000)
        }
    }
    private val sessionWatcher = Runnable {
        runOnUiThread {
            if (isFinishing || Session.loggedIn()) return@runOnUiThread
            Toast.makeText(this, "登录已过期，请重新扫码登录", Toast.LENGTH_LONG).show()
            exitPlayback()
        }
    }

    private var pendingSwitchCover: String? = null
    private val delayedSwitchCover = Runnable {
        if (destroyed || !foreground || firstFrame || failed) return@Runnable
        val cover = pendingSwitchCover
        if (!cover.isNullOrEmpty()) ImageLoader.load(cover, switchCover, 1080, 1080)
        else switchCover.setImageDrawable(null)
        switchCover.animate().cancel()
        pendingSlideDir = 0
        switchCover.translationY = 0f
        if (switchCover.visibility != View.VISIBLE) {
            switchCover.alpha = 0f
            switchCover.visibility = View.VISIBLE
            switchCover.animate().alpha(1f).setDuration(180).start()
        } else switchCover.alpha = 1f
    }

    private var feedMode = false
    private var feedReturn = false
    private var feedSwitching = false
    private var feedLoading = false
    private var feedMore = true
    private val feedList = ArrayList<Series>()
    private val feedSeen = HashSet<String>()
    private var feedIndex = -1
    private var feedCursor = 0
    private var feedWant = -1
    private var feedWantDir = 1
    private var feedErrors = 0
    private var feedSwitchedAt = 0L
    private var feedLayer: FrameLayout? = null
    private var feedMask: FrameLayout? = null
    private var feedFullscreen = false
    private var feedMasked = false
    private var feedInfo: View? = null
    private var feedHints: View? = null
    private lateinit var feedTitle: TextView
    private lateinit var feedIntro: TextView
    private lateinit var feedFullButton: TextView
    private lateinit var feedChannelRow: LinearLayout
    private var feedChannelId = Browse.CH_RECOMMEND
    private var feedChannelsBuilt = false
    private lateinit var transportRow: LinearLayout
    private lateinit var feedToolsRow: LinearLayout
    private var feedFullscreenButton: TextView? = null
    private var feedShownKey = ""
    private val hideFeedInfo = Runnable { if (feedMode && !overlayOpen()) hideChrome() }
    private val feedBlur = Runnable { if (feedMode && !overlayOpen()) hideChrome() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.adaptScreen(this)
        if (isEmbeddedPlaybackHost()) return
        if (RestMode.enforce(this)) return
        initializePlayback(intent, false)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Ui.adaptScreen(this)
    }

    protected open fun isEmbeddedPlaybackHost(): Boolean = false

    fun playbackIntent(): Intent = embeddedIntent ?: intent

    private fun initializePlayback(intent: Intent, embedded: Boolean) {
        if (embedded) embeddedIntent = intent
        Ui.applyTheme(this)
        PlaybackWarmup.cancel()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!isEmbeddedPlaybackHost()) Ui.applyOpaqueSystemBars(this)
        seriesId = playbackIntent().getStringExtra(EXTRA_SERIES)
        seriesTitle = playbackIntent().getStringExtra(EXTRA_TITLE)
        index = playbackIntent().getIntExtra(EXTRA_INDEX, 0)
        pendingResumePosition = playbackIntent().getIntExtra("position_ms", 0)
        prefer = App.prefs().getString("quality", "720p") ?: "720p"
        speedLocked = App.prefs().getBoolean("speed_lock", false)
        playbackSpeed = if (speedLocked) App.prefs().getFloat("play_speed", 1f) else 1f
        feedMode = playbackIntent().getBooleanExtra(EXTRA_FEED, false) && seriesId.isNullOrEmpty()
        PlaybackDiagnostics.event("playback_open", "embedded=$embedded feed=$feedMode index=$index")
        buildUi()
        PlaybackControl.attach(this)
        if (feedMode) {
            buildFeedUi()
            loadFeed()
        } else loadSeries()
    }

    private fun scrim(fromTop: Boolean): GradientDrawable = GradientDrawable(
        if (fromTop) GradientDrawable.Orientation.TOP_BOTTOM else GradientDrawable.Orientation.BOTTOM_TOP,
        if (fromTop) intArrayOf(0xB3000000.toInt(), 0x59000000, 0x00000000)
        else intArrayOf(0xF2000000.toInt(), 0xC2000000.toInt(), 0x66000000, 0x00000000)
    )

    private fun text(value: String?, size: Float, color: Int, bold: Boolean): TextView =
        Ui.text(this, value, size, color, bold)

    private fun buildUi() {
        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.isFocusableInTouchMode = true
        surface = SurfaceView(this)
        surface.holder.addCallback(this)
        surface.setOnClickListener {
            if (feedMode) {
                showFeedInfo()
                return@setOnClickListener
            }
            if (chromeVisible) hideChrome() else revealControls()
        }
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))
        danmaku = DanmakuView(this)
        root.addView(danmaku, FrameLayout.LayoutParams(-1, -1))

        top = Ui.column(this)
        top.setPadding(dp(16), dp(12), dp(16), dp(16))
        top.background = scrim(true)
        title = text(seriesTitle, 28f, 0xFFFFFFFF.toInt(), true)
        title.setShadowLayer(dp(8).toFloat(), 0f, dp(1).toFloat(), 0x80000000.toInt())
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        top.addView(title, Ui.lp(-1, -2))
        subtitle = text("正在准备播放", 15f, 0xCCFFFFFF.toInt(), false)
        val sub = Ui.lp(-1, -2)
        sub.topMargin = dp(8)
        top.addView(subtitle, sub)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        deck = Ui.column(this)
        deck.setPadding(dp(16), dp(20), dp(16), dp(12))
        deck.background = scrim(false)
        deck.clipChildren = false
        deck.clipToPadding = false

        val progressRow = Ui.row(this)
        progressRow.gravity = Gravity.CENTER_VERTICAL
        time = text("00:00", 13f, 0xE6FFFFFF.toInt(), true)
        time.fontFeatureSettings = "tnum"
        time.minWidth = dp(52)
        if (!feedMode) progressRow.addView(time)
        timeline = ProgressTrack(this)
        timeline.max = 1000
        timeline.id = View.generateViewId()
        timeline.setOnTouchListener { v, ev ->
            if (!prepared || player == null || feedMode) return@setOnTouchListener false
            val action = ev.actionMasked
            if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE &&
                action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
            ) return@setOnTouchListener false
            try {
                val duration = player!!.duration
                if (duration <= 0) return@setOnTouchListener false
                val knobR = dp(8).toFloat()
                val usable = max(1f, v.width - knobR * 2f)
                val ratio = max(0f, min(1f, (ev.x - knobR) / usable))
                val target = (duration * ratio).toInt()
                seekPreview = max(0, min(max(0, duration - 300), target))
                timeline.progress = (seekPreview * 1000L / max(1, duration)).toInt()
                val dragging = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE
                timeline.setActive(dragging)
                setTimes(seekPreview, duration)
                readyHint.text = if (dragging) "跳转到 ${formatTime(seekPreview)}" else ""
                showChrome()
                ui.removeCallbacks(commitSeek)
                if (!dragging) commitPendingSeek()
            } catch (ignored: IllegalStateException) {
            }
            true
        }
        val tl = Ui.lp(0, dp(20), 1f)
        tl.leftMargin = dp(10)
        tl.rightMargin = dp(10)
        if (feedMode) progressRow.addView(View(this), Ui.lp(0, 1, 1f))
        else progressRow.addView(timeline, tl)
        remain = text("-00:00", 13f, 0xB3FFFFFF.toInt(), true)
        remain.fontFeatureSettings = "tnum"
        remain.minWidth = dp(52)
        remain.gravity = Gravity.RIGHT
        if (!feedMode) {
            progressRow.addView(remain)
            deck.addView(progressRow, Ui.lp(-1, -2))
        }
        readyHint = text("", 12f, 0xB3FFFFFF.toInt(), false)
        val hintLp = Ui.lp(-2, -2)
        hintLp.topMargin = dp(2)
        hintLp.leftMargin = dp(62)
        deck.addView(readyHint, hintLp)

        val transport = Ui.row(this)
        transportRow = transport
        transport.gravity = Gravity.CENTER_VERTICAL
        transport.clipChildren = false
        transport.clipToPadding = false
        previousButton = addControl(transport, "", IconView.PREVIOUS, false) { playAt(index - 1) }
        rewindButton = addControl(transport, "", IconView.REWIND, false) { seekBy(-10000) }
        playButton = addControl(transport, "", IconView.PAUSE, false, this::togglePause)
        forwardButton = addControl(transport, "", IconView.FAST_FORWARD, false) { seekBy(10000) }
        nextButton = addControl(transport, "", IconView.NEXT, false, this::nextEpisode)
        for (button in arrayOf(previousButton, rewindButton, playButton, forwardButton, nextButton)) {
            val lp = button.layoutParams as LinearLayout.LayoutParams
            lp.width = dp(44)
            lp.height = dp(44)
            lp.leftMargin = 0
            lp.rightMargin = dp(8)
            button.minHeight = dp(44)
            button.minWidth = dp(44)
            button.setPadding(dp(12), 0, dp(12), 0)
            button.compoundDrawablePadding = 0
        }
        previousButton.contentDescription = "上一集"
        nextButton.contentDescription = "下一集"
        rewindButton.contentDescription = "快退10秒"
        forwardButton.contentDescription = "快进10秒"
        val transportLp = Ui.lp(-1, dp(48))
        transportLp.topMargin = dp(6)
        deck.addView(transport, transportLp)

        val tools = Ui.row(this)
        feedToolsRow = tools
        tools.gravity = Gravity.CENTER_VERTICAL
        tools.clipChildren = false
        tools.clipToPadding = false
        episodeButton = addControl(tools, "选集", IconView.EPISODES, false, this::openEpisodes)
        speedButton = addControl(tools, "倍速", IconView.SPEED, false, this::openSpeed)
        qualityButton = addControl(tools, "720P", IconView.QUALITY, false, this::openQuality)
        danmakuButton = addControl(
            tools, if (DanmakuView.enabled()) "弹幕" else "弹幕关",
            IconView.DANMAKU, false, this::openDanmaku
        )
        favoriteButton = addControl(tools, "追剧", IconView.STAR, false, this::toggleFavorite)
        if (!feedMode) {
            commentButton = addControl(tools, "评论", IconView.COMMENT, false) { showComments(true) }
            moreButton = addControl(tools, "更多", IconView.MORE, false, this::openPlaybackSettings)
        }
        val toolButtons = if (feedMode) arrayOf(episodeButton, speedButton, qualityButton, danmakuButton, favoriteButton)
        else arrayOf(episodeButton, speedButton, qualityButton, danmakuButton, favoriteButton, commentButton!!, moreButton!!)
        for (button in toolButtons) {
            val lp = button.layoutParams as LinearLayout.LayoutParams
            lp.width = 0
            lp.weight = 1f
            lp.leftMargin = dp(2)
            lp.rightMargin = dp(2)
            button.setPadding(dp(1), dp(2), dp(1), 0)
            button.gravity = Gravity.CENTER
            button.setTextSize(12f)
            button.minHeight = dp(52)
            lp.height = dp(52)
            verticalTools.add(button)
            iconAbove(
                button,
                when (button) {
                    speedButton -> IconView.SPEED
                    qualityButton -> IconView.QUALITY
                    danmakuButton -> IconView.DANMAKU
                    favoriteButton -> IconView.STAR
                    commentButton -> IconView.COMMENT
                    episodeButton -> IconView.EPISODES
                    else -> IconView.MORE
                }
            )
        }
        val toolsLp = Ui.lp(-1, dp(56))
        toolsLp.topMargin = dp(2)
        deck.addView(tools, toolsLp)
        if (feedMode) {
            deck.setPadding(dp(12), dp(16), dp(12), dp(8))
            transportRow.visibility = View.GONE
            feedToolsRow.visibility = View.GONE
            readyHint.visibility = View.GONE
            time.visibility = View.GONE
        }
        updateSettingsLabels()
        root.addView(deck, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        val deckBaseBottom = dp(if (feedMode) 18 else 12)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            deck.setPadding(deck.paddingLeft, deck.paddingTop, deck.paddingRight, deckBaseBottom + nav)
            if (feedMode) timeline.translationY = -(nav + dp(6)).toFloat()
            insets
        }

        centerToggle = FrameLayout(this)
        centerToggle.isFocusable = true
        centerToggle.isFocusableInTouchMode = true
        centerToggle.isClickable = true
        centerToggle.contentDescription = "播放或暂停"
        centerToggle.setBackground(Ui.roundStroke(this, 0x59000000, 36f, 0x40FFFFFF, 1f))
        centerToggleIcon = IconView(this, IconView.PAUSE, 28)
        centerToggleIcon.setColor(0xFFFFFFFF.toInt())
        centerToggle.addView(centerToggleIcon, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        centerToggle.setOnClickListener { togglePause(); scheduleHide() }
        centerToggle.setOnFocusChangeListener { _, hasFocus ->
            centerToggle.setBackground(
                Ui.roundStroke(this, 0x59000000, 36f, if (hasFocus) 0x80FFFFFF.toInt() else 0x40FFFFFF, 1f)
            )
            centerToggleIcon.setColor(0xFFFFFFFF.toInt())
            scheduleHide()
        }
        centerToggle.visibility = View.GONE
        root.addView(centerToggle, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))

        loading = FrameLayout(this)
        loading.visibility = View.GONE
        loading.setBackgroundColor(0x33000000)
        val loadCard = Ui.column(this)
        loadCard.gravity = Gravity.CENTER
        loadingText = text("正在准备好剧…", 16f, 0xFFFFFFFF.toInt(), true)
        loadingText.gravity = Gravity.CENTER
        val loadingLabel = Ui.lp(-2, -2)
        loadingLabel.topMargin = dp(18)
        loadCard.addView(loadingText, loadingLabel)
        loadingProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        loadingProgress.max = 100
        loadingProgress.progressTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
        loadingProgress.progressBackgroundTintList = ColorStateList.valueOf(0x33FFFFFF)
        loadingProgress.indeterminateTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
        val meterLp = Ui.lp(dp(220), dp(4))
        meterLp.topMargin = dp(14)
        loadCard.addView(loadingProgress, meterLp)
        loadingDetail = text("正在获取播放信息", 12f, 0xB3FFFFFF.toInt(), false)
        loadingDetail.gravity = Gravity.CENTER
        val detailLp = Ui.lp(-2, -2)
        detailLp.topMargin = dp(10)
        loadCard.addView(loadingDetail, detailLp)
        loading.addView(loadCard, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        loading.setOnClickListener { if (failed) playAt(index) }
        root.addView(loading, FrameLayout.LayoutParams(-1, -1))
        centerToggle.bringToFront()

        episodeOverlay = FrameLayout(this)
        episodeOverlay.setBackgroundColor(0x99000000.toInt())
        episodeOverlay.visibility = View.GONE
        episodeOverlay.setOnClickListener { closeEpisodes() }
        root.addView(episodeOverlay, FrameLayout.LayoutParams(-1, -1))

        scrubPill = Ui.row(this)
        scrubPill.gravity = Gravity.CENTER_VERTICAL
        scrubPill.setBackground(Ui.roundStroke(this, 0xAD000000.toInt(), 18f, 0x29FFFFFF, 1f))
        Ui.padding(scrubPill, 16f, 8f, 16f, 8f)
        scrubPill.isClickable = false
        scrubPill.isFocusable = false
        scrubPill.visibility = View.GONE
        scrubNow = text("00:00", 16f, Ui.PRIMARY, true)
        scrubNow.fontFeatureSettings = "tnum"
        scrubPill.addView(scrubNow)
        scrubTotal = text(" / 00:00", 14f, 0xC7FFFFFF.toInt(), true)
        scrubTotal.fontFeatureSettings = "tnum"
        scrubPill.addView(scrubTotal)
        root.addView(scrubPill, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        buildOverlays()
        initGesture()
        if (!isEmbeddedPlaybackHost()) setContentView(root)
        Session.listen(sessionWatcher)

        incomingMask = View(this)
        incomingMask.setBackgroundColor(Color.BLACK)
        incomingMask.visibility = View.GONE
        root.addView(incomingMask, 1, FrameLayout.LayoutParams(-1, -1))

        outgoingFrame = FrameLayout(this)
        outgoingFrame.setBackgroundColor(Color.BLACK)
        outgoingFrame.visibility = View.GONE
        outgoingImage = ImageView(this)
        outgoingImage.scaleType = ImageView.ScaleType.FIT_XY
        outgoingFrame.addView(outgoingImage, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(outgoingFrame, 2, FrameLayout.LayoutParams(-1, -1))

        switchCover = ImageView(this)
        switchCover.scaleType = ImageView.ScaleType.FIT_CENTER
        switchCover.setBackgroundColor(Color.BLACK)
        switchCover.visibility = View.GONE
        root.addView(switchCover, 3, FrameLayout.LayoutParams(-1, -1))
        if (isEmbeddedPlaybackHost()) {
            chromeVisible = false
            top.visibility = View.INVISIBLE
            deck.visibility = View.INVISIBLE
            deck.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            centerToggle.visibility = View.INVISIBLE
        } else revealControls()
    }

    private fun iconAbove(view: TextView, type: Int) {
        val drawable = IconDrawable(type, view.currentTextColor)
        val px = dp(20)
        drawable.setBounds(0, 0, px, px)
        view.setCompoundDrawables(null, drawable, null, null)
        view.compoundDrawablePadding = dp(3)
    }

    private fun addControl(row: LinearLayout, label: String, icon: Int, primary: Boolean, action: Runnable): TextView {
        val button = Ui.action(this, label, icon, primary)
        button.id = View.generateViewId()
        playbackButtonState(button, false)
        Ui.padding(button, 14f, 0f, 16f, 0f)
        button.minHeight = dp(40)
        button.setTextSize(14f)
        button.setOnClickListener { action.run(); scheduleHide() }
        val lp = Ui.lp(-2, dp(40))
        lp.gravity = Gravity.CENTER_VERTICAL
        if (label.isNotEmpty() && row.childCount > 0 && row.getChildAt(row.childCount - 1) is TextView) lp.leftMargin = dp(8)
        row.addView(button, lp)
        controls.add(button)
        button.setOnFocusChangeListener { v, focus ->
            if (focus) {
                lastControlId = v.id
                ui.removeCallbacks(hideTask)
            }
            playbackButtonState(button, focus)
            val iconType = if (button === playButton) {
                if (paused || ended) IconView.PLAY else IconView.PAUSE
            } else icon
            if (verticalTools.contains(button)) iconAbove(button, iconType)
            else Ui.icon(button, iconType, button.currentTextColor, 20)
            if (button === favoriteButton && Store.isFavorite(seriesId)) {
                val drawable = button.compoundDrawables[if (verticalTools.contains(button)) 1 else 0]
                if (drawable is IconDrawable) drawable.setFilled(true)
            }
            if (button.text.isEmpty()) button.compoundDrawablePadding = 0
            scheduleHide()
        }
        return button
    }

    private fun playbackButtonState(button: TextView, focus: Boolean) {
        button.setTextColor(if (focus) 0xFF111113.toInt() else 0xFFFFFFFF.toInt())
        Ui.tintIcons(button, button.currentTextColor)
        button.setBackground(Ui.pill(this, if (focus) 0xFFF5F5F7.toInt() else 0x66000000))
    }

    private fun playbackTile(view: TextView, focused: Boolean, selected: Boolean, radius: Float) {
        val fill = if (focused) 0xFFF5F5F7.toInt() else if (selected) Ui.PRIMARY else 0x22FFFFFF
        view.setBackground(Ui.round(this, fill, radius))
        val fg = if (focused) 0xFF111113.toInt() else 0xFFFFFFFF.toInt()
        view.setTextColor(fg)
        Ui.tintIcons(view, fg)
        view.setTypeface(null, if (focused || selected) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun showChrome() {
        if (isEmbeddedPlaybackHost() && !embeddedActive) return
        val opening = !chromeVisible
        chromeVisible = true
        danmaku.animate().cancel()
        danmaku.animate().alpha(0.2f).setDuration(180).start()
        deck.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        top.visibility = if (feedMode || feedReturn) View.INVISIBLE else View.VISIBLE
        if ((feedMode || feedReturn) && feedLayer != null) feedLayer!!.visibility = View.VISIBLE
        deck.visibility = View.VISIBLE
        centerToggle.visibility = if (loadingRequested) View.INVISIBLE else View.VISIBLE
        top.animate().cancel()
        deck.animate().cancel()
        top.animate().alpha(1f).setDuration(160).start()
        deck.animate().alpha(1f).setDuration(160).start()
        centerToggle.animate().cancel()
        if (opening) {
            centerToggle.alpha = 0f
            centerToggle.animate().alpha(1f).setDuration(160).start()
        } else centerToggle.alpha = 1f
        scheduleHide()
    }

    private fun revealControls() {
        showChrome()
        refreshPauseState()
        if (centerToggle.visibility == View.VISIBLE) centerToggle.requestFocus() else playButton.requestFocus()
    }

    private fun restoreChrome(visible: Boolean, focus: View?) {
        if (isEmbeddedPlaybackHost() && !embeddedActive) return
        if (visible) {
            showChrome()
            if (focus != null && (controls.contains(focus) || focus === centerToggle)) focus.requestFocus()
            else centerToggle.requestFocus()
        } else hideChrome()
    }

    private fun scheduleHide() {
        ui.removeCallbacks(hideTask)
        if (chromeVisible && !overlayOpen()) ui.postDelayed(hideTask, 4500L)
    }

    private fun hideChrome() {
        chromeVisible = false
        ui.removeCallbacks(hideTask)
        if (feedLayer != null && (feedMode || feedReturn)) feedLayer!!.visibility = View.INVISIBLE
        danmaku.animate().cancel()
        danmaku.animate().alpha(DanmakuView.ALPHAS[DanmakuView.alphaIndex()] / 100f).setDuration(220).start()
        val focused = focusedView()
        if (focused === centerToggle || focused === timeline || controls.contains(focused)) root.requestFocus()
        deck.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        top.animate().alpha(0f).setDuration(180).withEndAction {
            if (!chromeVisible) top.visibility = View.INVISIBLE
        }.start()
        deck.animate().alpha(0f).setDuration(180).withEndAction {
            if (!chromeVisible) deck.visibility = View.INVISIBLE
        }.start()
        centerToggle.animate().alpha(0f).setDuration(180).withEndAction {
            if (!chromeVisible) centerToggle.visibility = View.INVISIBLE
        }.start()
    }

    private fun loadSeries() {
        val id = seriesId
        val vid = playbackIntent().getStringExtra(EXTRA_VID)
        val selected = index
        val episodeNo = playbackIntent().getIntExtra(EXTRA_EPISODE_NO, 1)
        val request = ++sequence
        val memory = Repo.memoryDetail(id)
        if (memory != null) {
            applyLoadedSeries(memory, selected, vid, episodeNo)
            return
        }
        setLoading(true, "正在载入剧集…")
        App.io().execute {
            try {
                val detail = Repo.detail(id)
                ui.post {
                    if (destroyed || request != sequence) return@post
                    applyLoadedSeries(detail, selected, vid, episodeNo)
                }
            } catch (error: Exception) {
                ui.post {
                    if (destroyed || request != sequence) return@post
                    if (!vid.isNullOrEmpty()) {
                        val ep = Episode()
                        ep.vid = vid
                        ep.index = episodeNo
                        episodes = arrayListOf(ep)
                        degraded = true
                        playAt(0)
                    } else {
                        showError(
                            request,
                            PlaybackError.of(
                                if (PlaybackError.online(this)) PlaybackError.Kind.SERIES else PlaybackError.Kind.OFFLINE,
                                error
                            )
                        )
                    }
                }
            }
        }
    }

    private fun feedCanRecordHistory(epIndex: Int, posMs: Int, durMs: Int): Boolean {
        if (!feedMode) return true
        if (feedHistoryCommitted || feedHadHistory || epIndex >= 1) {
            feedHistoryCommitted = true
            return true
        }
        return false
    }

    private fun applyLoadedSeries(detail: Repo.Detail, selected: Int, vid: String?, episodeNo: Int) {
        seriesDetail = detail
        episodes = detail.episodes
        if (seriesTitle.isNullOrEmpty()) seriesTitle = detail.title
        val prevWatched = Store.watched(seriesId)
        feedHadHistory = prevWatched != null && prevWatched.episodeIndex >= 1
        feedHistoryCommitted = !feedMode || feedHadHistory || selected >= 1
        index = selected
        val list = episodes!!
        if (!vid.isNullOrEmpty()) {
            var found = false
            for (n in list.indices) {
                if (vid == list[n].vid) {
                    index = n
                    found = true
                    break
                }
            }
            if (!found) {
                val exact = Episode()
                exact.vid = vid
                exact.index = episodeNo
                episodes = arrayListOf(exact)
                index = 0
                degraded = true
            }
        }
        playAt(max(0, min(index, episodes!!.size - 1)))
    }

    private fun gearsFor(episode: Episode): List<Gear> {
        val vid = episode.vid!!
        val created = FutureTask(Callable<List<Gear>> { Repo.play(vid, Repo.DEVICE_LEVEL_H265) })
        val existing = models.putIfAbsent(vid, created)
        val task = existing ?: created
        try {
            task.run()
            val result = task.get()
            synchronized(qualityChoices) {
                qualityChoices.remove(vid)
                qualityChoices[vid] = result
                while (qualityChoices.size > 6) qualityChoices.remove(qualityChoices.keys.iterator().next())
            }
            return result
        } catch (error: ExecutionException) {
            val cause = error.cause
            if (cause is Exception) throw cause
            throw IOException("加载播放源失败", cause)
        } finally {
            if (task.isDone) models.remove(vid, task)
        }
    }

    private fun prepareClip(episode: Episode, progress: VideoCache.Progress): Clip {
        val gear = pickPlaybackGear(gearsFor(episode))
        val hit = clips[episode.vid]
        if (hit != null && hit.exists() && gear != null && hit.gear.definition == gear.definition) return hit
        if (gear == null) throw IllegalStateException("没有可用播放源")
        val file = VideoCache.prepare(App.ctx(), episode.vid!!, gear, progress)
        val clip = Clip(file, gear)
        clips[episode.vid!!] = clip
        return clip
    }

    private fun effectiveCeiling(): Int = min(playbackCeiling, PlaybackCompatibility.ceiling(rung))

    private fun networkSuspect(): Boolean {
        val source = stream ?: pendingStream
        if (source != null && source.failedRecently(12000)) return true
        val received = if (source != null) source.receivedBytes() else openingReceivedBytes
        return !firstFrame && source != null && received < 128 * 1024
    }

    private fun restartPosition(): Int {
        var position = startupPosition
        if (prepared && player != null && firstFrame) {
            try {
                position = player!!.currentPosition
            } catch (ignored: IllegalStateException) {
            }
        }
        return max(0, position)
    }

    private fun fallback(seq: Int, cause: Exception) {
        if (seq != sequence || destroyed || failed) return
        val error = PlaybackError.classify(this, cause, networkSuspect())
        PlaybackDiagnostics.event("recovery", "rung=$rung kind=${error.kind} $cause")
        android.util.Log.w("TVPlayback", "Recovery rung=$rung kind=${error.kind}", cause)
        val position = restartPosition()
        val vid = if (episodes != null && index >= 0 && index < episodes!!.size) episodes!![index].vid else null
        when (error.kind) {
            PlaybackError.Kind.OFFLINE -> {
                waitForNetwork(seq, position, vid)
                return
            }
            PlaybackError.Kind.UNAVAILABLE -> {
                if (sourceRetries < PlaybackRecoveryPolicy.SOURCE_RETRY_LIMIT) {
                    sourceRetries++
                    refreshPlaySource(vid)
                    restartEpisode(position, "正在缓冲…", PlaybackRecoveryPolicy.retryDelayMs(max(1, sourceRetries)))
                } else if (profileRefreshes < 1) {
                    profileRefreshes++
                    restartWithFreshProfile(seq, position, vid, 0L)
                } else showError(seq, error)
                return
            }
            PlaybackError.Kind.NETWORK, PlaybackError.Kind.LICENSE -> {
                if (networkRetries < PlaybackRecoveryPolicy.NETWORK_RETRY_LIMIT) {
                    networkRetries++
                    val delay = PlaybackRecoveryPolicy.retryDelayMs(networkRetries)
                    if (sourceRetries < PlaybackRecoveryPolicy.SOURCE_RETRY_LIMIT) {
                        sourceRetries++
                        refreshPlaySource(vid)
                        restartEpisode(position, "正在缓冲…", delay)
                    } else if (profileRefreshes < 1) {
                        profileRefreshes++
                        restartWithFreshProfile(seq, position, vid, delay)
                    } else restartEpisode(position, "正在缓冲…", delay)
                } else showError(seq, error)
                return
            }
            else -> {
                if (decodeBusyRetries < 2) {
                    decodeBusyRetries++
                    val delay = if (decodeBusyRetries == 1) 1500L else 3000L
                    PlaybackDiagnostics.event(
                        "decoder_busy_retry",
                        "attempt=$decodeBusyRetries delayMs=$delay live=${CompatMediaPlayer.liveCount()}"
                    )
                    restartEpisode(position, "解码器忙，正在重试…", delay)
                    return
                }
                if (forcedAboveCeiling) {
                    showError(seq, error)
                    return
                }
                val current = activeGear?.shortSide() ?: effectiveCeiling()
                if (rung < PlaybackCompatibility.RUNG_LAST) {
                    rung++
                    PlaybackDiagnostics.event("decode_rung", PlaybackCompatibility.label(rung))
                    restartEpisode(position, "正在缓冲…", 0)
                } else {
                    val lower = PlaybackRecoveryPolicy.nextLowerQuality(current)
                    if (lower <= 0) {
                        showError(seq, error)
                        return
                    }
                    playbackCeiling = min(playbackCeiling, lower)
                    PlaybackDiagnostics.event("decode_quality", "${playbackCeiling}P")
                    restartEpisode(position, "正在缓冲…", 0)
                }
            }
        }
    }

    private fun waitForNetwork(seq: Int, position: Int, vid: String?) {
        if (seq != sequence || destroyed) return
        waitingForNetwork = true
        recoveryPosition = position
        recoveryVid = vid
        retainRung = true
        restorePosition = position
        restorePaused = paused
        keepRate = true
        sequence++
        releasePlayer()
        setLoading(true, "正在缓冲…")
        ui.removeCallbacks(waitForNetwork)
        ui.postDelayed(waitForNetwork, 2000)
    }

    private fun restartWithFreshProfile(seq: Int, position: Int, vid: String?, delayMs: Long) {
        if (seq != sequence || destroyed || profileRefreshInFlight) return
        profileRefreshInFlight = true
        waitingForNetwork = false
        recoveryPosition = position
        recoveryVid = vid
        retainRung = true
        restorePosition = position
        restorePaused = paused
        keepRate = true
        sequence++
        val recoverySeq = sequence
        releasePlayer()
        pendingStream?.close()
        pendingStream = null
        setLoading(true, "正在缓冲…")
        try {
            preload.execute {
                try {
                    Repo.refreshPlaybackProfile(vid)
                } catch (error: Exception) {
                    android.util.Log.w("TVPlayback", "Playback profile refresh failed; retrying with refreshed source", error)
                }
                ui.postDelayed({
                    if (recoverySeq != sequence || destroyed) return@postDelayed
                    profileRefreshInFlight = false
                    sourceRetries = 0
                    refreshPlaySource(vid)
                    playAt(index)
                }, max(0, delayMs))
            }
        } catch (error: RejectedExecutionException) {
            profileRefreshInFlight = false
            refreshPlaySource(vid)
            playAt(index)
        }
    }

    private fun isExpiredMediaAddress(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            val message = current.message ?: continue
            if (message.contains("HTTP 401") || message.contains("HTTP 403") ||
                message.contains("HTTP 404") || message.contains("HTTP 410")
            ) return true
            current = current.cause
        }
        return false
    }

    private fun refreshPlaySource(vid: String?) {
        if (vid.isNullOrEmpty()) return
        Repo.invalidatePlay(vid)
        val inflight = warmingByVid.remove(vid)
        inflight?.cancel(true)
        synchronized(warmLock) {
            val removed = warmedClips.remove(vid)
            removed?.source?.close()
        }
    }

    private fun putWarmed(clip: WarmedClip?) {
        if (clip == null) return
        val evicted = ArrayList<StreamingSource>()
        synchronized(warmLock) {
            val previous = warmedClips.remove(clip.vid)
            if (previous != null && previous.source !== clip.source) evicted.add(previous.source)
            warmedClips[clip.vid] = clip
            while (warmedClips.size > MAX_WARMED_CLIPS) {
                val iterator = warmedClips.entries.iterator()
                if (!iterator.hasNext()) break
                val source = iterator.next().value.source
                evicted.add(source)
                iterator.remove()
            }
        }
        for (source in evicted) source.close()
    }

    private fun takeWarmed(vid: String?, definition: String?): StreamingSource? {
        if (vid == null) return null
        val clip: WarmedClip?
        synchronized(warmLock) { clip = warmedClips.remove(vid) }
        if (clip == null) return null
        val expired = SystemClock.elapsedRealtime() - clip.readyAt >= WARMED_TTL_MS
        if (!expired && definition == clip.gear.definition) return clip.source
        clip.source.close()
        return null
    }

    private fun hasWarmed(vid: String?, definition: String?): Boolean {
        if (vid == null) return false
        var stale: WarmedClip? = null
        synchronized(warmLock) {
            val clip = warmedClips[vid] ?: return false
            if (SystemClock.elapsedRealtime() - clip.readyAt >= WARMED_TTL_MS ||
                (definition != null && definition != clip.gear.definition)
            ) {
                warmedClips.remove(vid)
                stale = clip
            } else return true
        }
        stale?.source?.close()
        return false
    }

    private fun closeAllWarmed() {
        for (task in warmingByVid.values) task.cancel(true)
        warmingByVid.clear()
        for (opening in openingSources) opening.close()
        openingSources.clear()
        val active = ArrayList<StreamingSource>()
        synchronized(warmLock) {
            for (clip in warmedClips.values) active.add(clip.source)
            warmedClips.clear()
        }
        for (source in active) source.close()
    }

    private fun restartEpisode(position: Int, message: String?, delayMs: Long) {
        restorePosition = position
        restorePaused = paused
        keepRate = true
        retainRung = true
        switchMessage = message
        releasePlayer()
        pendingStream?.close()
        pendingStream = null
        setLoading(true, message)
        val seq = sequence
        if (delayMs <= 0) {
            playAt(index)
            return
        }
        ui.postDelayed({ if (seq == sequence && !destroyed && !failed) playAt(index) }, delayMs)
    }

    private fun playAt(target: Int) = playAt(target, true)

    private fun playAt(target: Int, allowReuse: Boolean) {
        val currentPlayer = player
        reusePlayer = allowReuse && (reuseFeedPlayer || (target != index && prepared && firstFrame && !failed && !ended && surfaceReady &&
            currentPlayer is CompatMediaPlayer && !currentPlayer.isReleased()))
        reuseFeedPlayer = false
        waitingForNetwork = false
        profileRefreshInFlight = false
        ui.removeCallbacks(waitForNetwork)
        savePlaybackPosition()
        if (target != index) {
            keepRate = false
            retainRung = false
            switchMessage = null
        }
        if (!retainRung) {
            rungFromTimeout = false
            rung = PlaybackCompatibility.startRung()
            networkRetries = 0
            sourceRetries = 0
            profileRefreshes = 0
            decodeBusyRetries = 0
            playbackCeiling = PlaybackCompatibility.maxShortSide()
        }
        retainRung = false
        val restartMessage = switchMessage
        switchMessage = null
        if (destroyed || isFinishing) return
        val list = episodes
        if (list.isNullOrEmpty()) {
            pendingSlideDir = 0
            showError(sequence, PlaybackError.of(PlaybackError.Kind.UNAVAILABLE, null))
            return
        }
        if (target < 0 || target >= list.size) {
            pendingSlideDir = 0
            toast(if (target < 0) "已经是第一集" else "已经是最后一集")
            return
        }
        val visibleBefore = if (isEpisodeOpen()) episodeChromeBefore else chromeVisible
        val focusedBefore = focusedView()
        closeEpisodes()
        if (!keepRate) {
            restorePosition = max(0, pendingResumePosition)
            pendingResumePosition = 0
            restorePaused = false
        }
        upNextCancelled = false
        hideUpNext()
        ended = false
        allFinished = false
        buffering = false
        bufferingStartedAt = 0
        lastTickPosition = -1
        lastTickAdvanceAt = 0
        bufferedPercent = 0
        openingReceivedBytes = 0
        measuredBytes = 0
        measuredAt = SystemClock.elapsedRealtime()
        measuredSource = null
        seekPreview = -1
        ui.removeCallbacks(commitSeek)
        lastEpisodeTapKey = KeyEvent.KEYCODE_UNKNOWN
        lastVideoSyncRecoveryAt = 0
        lastMetricsSampleAt = 0
        lastMetricsDataAt = 0
        lastMetricsLogAt = 0
        lastMetricsPosition = 0
        lastMetricsFrames = -1
        lastMetricsDropped = -1
        performanceLagEvents = 0
        if (!keepRate && !speedLocked) playbackSpeed = 1f
        keepRate = false
        index = target
        val seq = ++sequence
        if (commentsDialog != null) {
            commentsDialog!!.dismiss()
            commentsDialog = null
        }
        playbackStartedAt = SystemClock.elapsedRealtime()
        firstFrame = false
        startupRewound = false
        startupCorrection = false
        startupPosition = restorePosition
        progressSavedAt = 0
        beginEpisodeSwitch()
        pendingFile = null
        paused = false
        failed = false
        hideError()
        updateSettingsLabels()
        val enterDir = pendingSlideDir
        pendingSlideDir = 0
        if (enterDir != 0 && !feedMode && incomingMask != null && root.height > 0) {
            incomingMask.animate().cancel()
            incomingMask.alpha = 1f
            incomingMask.visibility = View.VISIBLE
            startSlideTransition(surface, enterDir)
        }
        pendingStream?.close()
        pendingStream = null
        val episode = list[index]
        if (preloadTask != null && episode.vid != preloadEpisodeVid) {
            preloadTask!!.cancel(true)
            preloadTask = null
            preloadEpisodeVid = null
        }
        loadingRequested = false
        ui.removeCallbacks(delayedLoading)
        loading.visibility = View.GONE
        PlaybackControl.starting(seriesId, seriesTitle, episode.index, playbackIntent().getStringExtra(EXTRA_COVER))
        title.text = seriesTitle ?: "正在播放"
        subtitle.text = "第 ${episode.index} 集  /  ${list.size} 集    ·    ${prefer!!.uppercase(Locale.US)}"
        episodeButton.text = "选集"
        readyHint.text = ""
        timeline.progress = 0
        timeline.secondaryProgress = 0
        setTimes(0, 0)
        refreshFeedInfo()
        loadDanmaku(seq, episode)
        setLoading(true, restartMessage ?: "正在准备播放…")
        restoreChrome(visibleBefore, focusedBefore)
        if (feedCanRecordHistory(index, 0, 0)) {
            Store.markHistory(seriesId, seriesTitle, episode.index, index, episode.vid, playbackIntent().getStringExtra(EXTRA_COVER))
        }
        if (android.os.Build.VERSION.SDK_INT > 28) {
            val memGears = Repo.memoryPlay(episode.vid, Repo.DEVICE_LEVEL_H265)
            if (memGears != null) {
                synchronized(qualityChoices) {
                    qualityChoices.remove(episode.vid)
                    qualityChoices[episode.vid!!] = memGears
                    while (qualityChoices.size > 6) qualityChoices.remove(qualityChoices.keys.iterator().next())
                }
                val gear = pickPlaybackGear(memGears)
                val warmed = if (gear == null) null else takeWarmed(episode.vid, gear.definition)
                if (warmed != null && gear != null) {
                    PlaybackDiagnostics.event("source_selected", gear.definition)
                    android.util.Log.i("TVPreload", "Opening episode=${episode.index} warm=true")
                    activeGear = gear
                    pendingStream = warmed
                    pendingSequence = seq
                    fitVideoSize(gear.width, gear.height)
                    if (surfaceReady) attachPending() else surface.post { attachPending() }
                    return
                }
            }
        }
        App.pool().execute {
            try {
                val gear = pickPlaybackGear(gearsFor(episode))
                PlaybackDiagnostics.event("source_selected", if (gear == null) "none" else gear.definition)
                if (seq != sequence || destroyed) return@execute
                if (gear == null) throw IllegalStateException("没有可用播放源")
                val legacyHigh = android.os.Build.VERSION.SDK_INT <= 28 && gear.shortSide() > 720
                var cached = VideoCache.cached(App.ctx(), episode.vid!!, gear.definition)
                if (cached == null) {
                    val inflight = warmingByVid[episode.vid]
                    if (inflight != null) {
                        try {
                            inflight.get(4, TimeUnit.SECONDS)
                        } catch (ignored: Exception) {
                        }
                        if (seq != sequence || destroyed) return@execute
                        cached = VideoCache.cached(App.ctx(), episode.vid!!, gear.definition)
                    }
                }
                val cachedFile = cached
                if (cachedFile != null) {
                    val clip = Clip(cachedFile, gear)
                    clips[episode.vid!!] = clip
                    ui.post { if (seq == sequence) { if (legacyHigh) compatSequence = seq; queuePlayer(clip, seq) } }
                } else {
                    val warmed = takeWarmed(episode.vid, gear.definition)
                    val source = warmed ?: StreamingSource(gear, StreamingSource.Progress { bytes ->
                        if (seq == sequence) openingReceivedBytes = bytes
                    })
                    android.util.Log.i("TVPreload", "Opening episode=${episode.index} warm=${warmed != null}")
                    ui.post {
                        if (seq != sequence || destroyed) {
                            source.close()
                            return@post
                        }
                        if (legacyHigh) compatSequence = seq
                        activeGear = gear
                        pendingStream = source
                        pendingSequence = seq
                        fitVideoSize(gear.width, gear.height)
                        surface.post { attachPending() }
                    }
                }
            } catch (error: Exception) {
                ui.post { fallback(seq, error) }
            }
        }
    }

    private fun currentSeasonNumber(id: String?, detail: Repo.Detail?, seasons: List<Repo.Season>): Int {
        if (!id.isNullOrEmpty()) {
            for (season in seasons) if (id == season.id && season.number > 0) return season.number
        }
        return detail?.seasonIndex ?: 0
    }

    private fun followingSeason(id: String?, detail: Repo.Detail?): Repo.Season? {
        if (detail == null || !detail.multiSeason) return null
        val seasons = Repo.seasons(id, detail.relatedAlbumId)
        val current = currentSeasonNumber(id, detail, seasons)
        if (current <= 0) return null
        var found: Repo.Season? = null
        for (season in seasons) {
            if (season.number > current && season.episodes > 0 && season.id != id &&
                (found == null || season.number < found!!.number)
            ) found = season
        }
        return found
    }

    private fun scheduleWarmup(seq: Int) {
        ui.postDelayed(object : Runnable {
            override fun run() {
                if (destroyed || seq != sequence || !prepared || ended) return
                if (!foreground || buffering || paused) {
                    ui.postDelayed(this, 2000)
                    return
                }
                warmUpcoming(seq, index)
                if (feedMode) warmFeedNext(seq, feedIndex)
            }
        }, 300)
    }

    private fun warmEpisodeStream(vid: String?, gear: Gear?): WarmedClip? {
        if (vid.isNullOrEmpty() || gear == null) return null
        if (VideoCache.cached(App.ctx(), vid, gear.definition) != null || hasWarmed(vid, gear.definition)) return null
        val created = FutureTask<WarmedClip?> {
            val source = StreamingSource(gear)
            openingSources.add(source)
            try {
                if (destroyed || Thread.currentThread().isInterrupted) {
                    source.close()
                    return@FutureTask null
                }
                source.warmStart()
                if (destroyed || Thread.currentThread().isInterrupted) {
                    source.close()
                    return@FutureTask null
                }
                val clip = WarmedClip(vid, gear, source)
                putWarmed(clip)
                clip
            } catch (error: Exception) {
                source.close()
                throw error
            } finally {
                openingSources.remove(source)
            }
        }
        val existing = warmingByVid.putIfAbsent(vid, created)
        val task = existing ?: created
        try {
            task.run()
            return task.get()
        } catch (error: ExecutionException) {
            val cause = error.cause
            if (cause is Exception) throw cause
            throw IOException("预热失败", cause)
        } finally {
            warmingByVid.remove(vid, task)
        }
    }

    private fun warmUpcoming(seq: Int, current: Int) {
        if (destroyed || seq != sequence || degraded || upNextCancelled ||
            !App.prefs().getBoolean("autoplay_next", true) || episodes == null || queuedEpisode >= 0
        ) return
        if (warmupRetryIndex != current) {
            warmupRetryIndex = current
            warmupRetries = 0
        }
        val list = episodes!!
        val detail = seriesDetail
        val id = seriesId
        val continueSeasons = App.prefs().getBoolean("autoplay_next", true)
        val allowNextSeason = !feedMode && continueSeasons
        val knownNext = if (current + 1 < list.size) list[current + 1] else null
        preloadEpisodeVid = knownNext?.vid
        preloadTask = preload.submit {
            try {
                var next = knownNext
                val nextSeason = next == null
                if (nextSeason) {
                    if (!allowNextSeason) return@submit
                    val season = followingSeason(id, detail) ?: return@submit
                    if (seq != sequence || destroyed || Thread.currentThread().isInterrupted) return@submit
                    val following = Repo.detail(season.id)
                    if (following.episodes.isEmpty()) return@submit
                    next = following.episodes[0]
                    preloadEpisodeVid = next!!.vid
                }
                val nextEpisode = next!!
                if (seq != sequence || destroyed || Thread.currentThread().isInterrupted) return@submit
                val gear = pickPlaybackGear(gearsFor(nextEpisode))
                if (gear == null || seq != sequence || destroyed || Thread.currentThread().isInterrupted) return@submit
                warmEpisodeStream(nextEpisode.vid, gear)
                if (seq != sequence || destroyed || Thread.currentThread().isInterrupted) return@submit
                android.util.Log.i("TVPreload", "Ready nextSeason=$nextSeason episode=${nextEpisode.index}")
                ui.post {
                    if (seq != sequence || destroyed) return@post
                    warmupRetries = 0
                    if (isEpisodeOpen()) refreshEpisodeCells()
                }
            } catch (error: Exception) {
                android.util.Log.w("TVPreload", "Episode preload failed", error)
                ui.post {
                    if (destroyed || seq != sequence || index != current || queuedEpisode >= 0 ||
                        warmupRetryIndex != current || warmupRetries >= 3
                    ) return@post
                    val attempt = ++warmupRetries
                    ui.postDelayed({ warmUpcoming(seq, current) }, PlaybackRecoveryPolicy.retryDelayMs(attempt))
                }
            }
        }
    }

    private fun warmFeedNext(seq: Int, currentFeedIndex: Int) {
        if (!feedMode || destroyed || seq != sequence || currentFeedIndex < 0 || currentFeedIndex + 1 >= feedList.size) return
        val nextDrama = feedList[currentFeedIndex + 1]
        val nextSeriesId = nextDrama.seriesId
        if (nextSeriesId.isNullOrEmpty()) return
        ImageLoader.preload(nextDrama.cover, 1080)
        if (currentFeedIndex + 2 < feedList.size) ImageLoader.preload(feedList[currentFeedIndex + 2].cover, 1080)
        if (feedPreloadTask != null && !feedPreloadTask!!.isDone && nextSeriesId == feedPreloadSeriesId) return
        feedPreloadTask?.cancel(true)
        val seen = Store.watched(nextSeriesId)
        feedPreloadSeriesId = nextSeriesId
        feedPreloadVid = seen?.vid ?: nextDrama.firstVid
        feedPreloadTask = preload.submit {
            try {
                var detail: Repo.Detail? = null
                try {
                    detail = Repo.detail(nextSeriesId)
                } catch (ignored: Exception) {
                }
                if (seq != sequence || destroyed || Thread.currentThread().isInterrupted) return@submit
                var target: Episode? = null
                if (seen != null && !seen.vid.isNullOrEmpty()) {
                    if (detail != null) {
                        for (ep in detail.episodes) if (seen.vid == ep.vid) { target = ep; break }
                    }
                    if (target == null) {
                        target = Episode()
                        target!!.vid = seen.vid
                        target!!.index = max(1, seen.lastEpisode)
                    }
                } else if (detail != null && detail.episodes.isNotEmpty()) {
                    val at = if (seen != null) max(0, min(seen.episodeIndex, detail.episodes.size - 1)) else 0
                    target = detail.episodes[at]
                } else if (!nextDrama.firstVid.isNullOrEmpty()) {
                    target = Episode()
                    target!!.vid = nextDrama.firstVid
                    target!!.index = 1
                }
                val targetEpisode = target
                if (targetEpisode == null || targetEpisode.vid.isNullOrEmpty()) return@submit
                feedPreloadVid = targetEpisode.vid
                if (seq != sequence || destroyed || Thread.currentThread().isInterrupted) return@submit
                val gear = pickPlaybackGear(gearsFor(targetEpisode))
                if (gear == null || seq != sequence || destroyed || Thread.currentThread().isInterrupted) return@submit
                warmEpisodeStream(targetEpisode.vid, gear)
                android.util.Log.i("TVPreload", "Ready nextDrama=$nextSeriesId episode=${targetEpisode.index} vid=${targetEpisode.vid}")
            } catch (error: Exception) {
                android.util.Log.w("TVPreload", "Feed next drama preload failed", error)
            }
        }
    }

    private fun queuePlayer(clip: Clip, seq: Int) {
        if (destroyed || seq != sequence) return
        activeGear = clip.gear
        pendingFile = clip.file
        pendingSequence = seq
        fitVideoSize(activeGear!!.width, activeGear!!.height)
        surface.post { attachPending() }
    }

    private fun attachPending() {
        if ((pendingFile == null && pendingStream == null) || pendingSequence != sequence || !surfaceReady ||
            !surface.holder.surface.isValid
        ) return
        val seq = pendingSequence
        val source = pendingFile
        pendingFile = null
        val incoming = pendingStream
        pendingStream = null
        val currentPlayer = player
        val reuse = reusePlayer && currentPlayer is CompatMediaPlayer && !currentPlayer.isReleased()
        try {
            val media: CompatMediaPlayer
            if (reuse) {
                media = currentPlayer as CompatMediaPlayer
                try {
                    media.setDisplay(surface.holder)
                } catch (ignored: IllegalStateException) {
                }
            } else {
                releasePlayer()
                media = CompatMediaPlayer(this)
                player = media
                usingMedia3 = true
                PlaybackDiagnostics.event("player_create", "live=${CompatMediaPlayer.liveCount()}")
                PlaybackDiagnostics.source(activeGear, "Media3 hardware-only video rung=$rung")
                configurePlayer(media)
                media.setDisplay(surface.holder)
                media.setScreenOnWhilePlaying(true)
            }
            val mediaId = episodes!![index].vid!!
            val previous = stream
            if (reuse) {
                if (incoming != null) media.replaceSource(incoming, mediaId)
                else media.replaceSource(source!!.absolutePath, mediaId)
                stream = incoming
                if (previous != null && previous !== incoming) previous.close()
                android.util.Log.i("TVPlayback", "Seamless replace -> index=$index vid=$mediaId")
            } else {
                stream = incoming
                if (incoming != null) media.setDataSource(incoming, mediaId)
                else media.setDataSource(source!!.absolutePath, mediaId)
                if (restorePosition > 0) media.setInitialPosition(restorePosition.toLong())
                media.prepareAsync()
            }
            PlaybackDiagnostics.event("av_sync_mode", "media3_audio_renderer_clock")
            ui.postDelayed({
                if (seq == sequence && player === media && !prepared && !destroyed) {
                    fallback(seq, IOException("加载超时，请检查网络"))
                }
            }, 20000)
        } catch (error: Exception) {
            incoming?.close()
            fallback(seq, error)
        }
    }

    private fun configurePlayer(media: CompatMediaPlayer) {
        media.setOnVideoSizeChangedListener { _, w, h ->
            if (player === media && !destroyed) fitVideoSize(w, h)
        }
        media.setOnCompletionListener { mp ->
            if (player === mp && !destroyed) onEpisodeComplete()
        }
        media.setPerformanceListener(object : CompatMediaPlayer.PerformanceListener {
            override fun onVideoLag(droppedFrames: Int, windowMs: Long, averageOffsetUs: Long) {
                if (player !== media || destroyed) return
                ui.post {
                    if (player !== media || destroyed || !prepared || !firstFrame || ended || failed ||
                        paused || buffering || !foreground || !surfaceReady
                    ) return@post
                    performanceLagEvents++
                    val gear = activeGear
                    if (gear == null || gear.shortSide() <= 720 || forcedAboveCeiling) return@post
                    if (performanceLagEvents < 2 && droppedFrames < 120 && averageOffsetUs < 400_000L) return@post
                    val now = SystemClock.elapsedRealtime()
                    if (lastPerformanceDowngradeAt != 0L && now - lastPerformanceDowngradeAt < PERFORMANCE_DOWNGRADE_COOLDOWN_MS) return@post
                    lastPerformanceDowngradeAt = now
                    val position = restartPosition()
                    PlaybackDiagnostics.event(
                        "performance_downgrade",
                        "from=${gear.shortSide()}P positionMs=$position dropped=$droppedFrames windowMs=$windowMs offsetUs=$averageOffsetUs"
                    )
                    android.util.Log.w("TVPlayback", "Performance downgrade seq=$sequence from=${gear.shortSide()}P position=$position")
                    PlaybackCompatibility.failed()
                    prefer = "720p"
                    App.prefs().edit().putString("quality", prefer).apply()
                    restartEpisode(position, "解码性能不足，已切换到 720P", 0)
                }
            }
        })
        media.setOnSeekCompleteListener { mp ->
            if (player !== mp || destroyed || !prepared) return@setOnSeekCompleteListener
            if (startupCorrection) {
                startupCorrection = false
                videoReady(sequence, mp, "startup-rewind")
            }
            if (foreground && surfaceReady && !paused && !ended && !commentsOpen) {
                try {
                    mp.start()
                    android.util.Log.i("TVPlayback", "Started seq=$sequence after seek")
                    monitorStart(sequence, mp)
                } catch (error: IllegalStateException) {
                    fallback(sequence, error)
                }
            } else if (foreground && !surfaceReady && !paused && !ended && !commentsOpen) resumeAfterPause = true
        }
        media.setOnBufferingUpdateListener { mp, percent ->
            if (player === mp && !destroyed) {
                bufferedPercent = max(0, min(100, percent))
                timeline.secondaryProgress = bufferedPercent * 10
                PlaybackControl.buffered(bufferedPercent)
            }
        }
        media.setOnInfoListener { mp, what, extra ->
            if (player !== mp || destroyed) return@setOnInfoListener true
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                recordMediaInfo(sequence, mp, what, extra)
                if (!buffering || bufferingStartedAt == 0L) bufferingStartedAt = SystemClock.elapsedRealtime()
                buffering = true
                if (!ended) setLoading(true, "正在缓冲…")
            } else if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                recordMediaInfo(sequence, mp, what, extra)
                if (!firstFrame) {
                    val position = mp.currentPosition
                    android.util.Log.i("TVPlayback", "Decoded first frame seq=$sequence position=$position target=$startupPosition")
                    videoReady(sequence, mp, "rendered")
                }
            } else if (what == MediaPlayer.MEDIA_INFO_VIDEO_TRACK_LAGGING ||
                (android.os.Build.VERSION.SDK_INT >= 26 && what == MediaPlayer.MEDIA_INFO_VIDEO_NOT_PLAYING)
            ) {
                recordMediaInfo(sequence, mp, what, extra)
                recoverVideoSync(sequence, mp, what)
            } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                recordMediaInfo(sequence, mp, what, extra)
                buffering = false
                bufferingStartedAt = 0
                if (firstFrame) setLoading(false, null)
            }
            false
        }
        media.setOnErrorListener { mp, what, extra ->
            if (player !== mp || destroyed) return@setOnErrorListener true
            PlaybackDiagnostics.event("decoder_error", "$what/$extra live=${CompatMediaPlayer.liveCount()}")
            val codecFailure = what == MediaPlayer.MEDIA_ERROR_UNSUPPORTED ||
                what == MediaPlayer.MEDIA_ERROR_MALFORMED ||
                what == MediaPlayer.MEDIA_ERROR_NOT_VALID_FOR_PROGRESSIVE_PLAYBACK ||
                what == MediaPlayer.MEDIA_ERROR_SERVER_DIED ||
                (extra >= 4000 && extra < 5000)
            val failure: Exception = if (codecFailure) {
                PlaybackError.DecoderFailure("播放器/解码器错误 $what/$extra")
            } else {
                IOException((if (what == MediaPlayer.MEDIA_ERROR_IO || extra == MediaPlayer.MEDIA_ERROR_IO) "播放读取失败 " else "播放器错误 ") + what + "/" + extra)
            }
            fallback(sequence, failure)
            true
        }
        media.setOnPreparedListener { mp ->
            if (player !== mp || destroyed) return@setOnPreparedListener
            prepared = true
            paused = restorePaused || !foreground || commentsOpen || !surfaceReady
            startupPosition = max(0, restorePosition)
            mp.setVolume(0f, 0f)
            val duration = mp.duration
            if (duration > 0 && startupPosition >= duration - 1500) startupPosition = 0
            if (!foreground || !surfaceReady) resumeAfterPause = !restorePaused
            android.util.Log.i(
                "TVPlayback",
                "Prepared seq=$sequence ms=${SystemClock.elapsedRealtime() - playbackStartedAt} paused=$paused foreground=$foreground"
            )
            setLoading(!paused, "正在加载画面…")
            subtitle.text = "第 ${episodes!![index].index} 集  /  ${episodes!!.size} 集    ·    ${activeGear!!.shortSide()}P"
            applyPlaybackSpeed(false)
            if (activeGear != null) qualityButton.text = "${activeGear!!.shortSide()}P"
            if (startupPosition > 0 && abs(mp.currentPosition - startupPosition) > 1500) seekNative(mp, startupPosition)
            if (!paused) {
                mp.start()
                monitorStart(sequence, mp)
            } else mp.pause()
            restorePosition = 0
            restorePaused = false
            refreshPauseState()
            ui.removeCallbacks(tick)
            ui.post(tick)
            scheduleHide()
        }
    }

    private fun queuePreparedEpisode(seq: Int, target: Int, episode: Episode, gear: Gear, source: StreamingSource?, file: File?) {
        val currentPlayer = player
        if (destroyed || seq != sequence || target != index + 1 || degraded || currentPlayer == null ||
            !App.prefs().getBoolean("autoplay_next", true) || upNextCancelled ||
            currentPlayer !is CompatMediaPlayer || !prepared
        ) {
            source?.close()
            return
        }
        val media = currentPlayer
        if (queuedEpisode >= 0 || media.hasQueuedEpisode()) {
            source?.close()
            return
        }
        val added: Boolean
        try {
            added = if (source != null) media.appendNextDataSource(source, episode.vid!!)
            else file != null && media.appendNextFile(file, episode.vid!!)
        } catch (error: RuntimeException) {
            android.util.Log.w("TVPlayback", "Could not queue next episode", error)
            source?.close()
            return
        }
        if (!added) {
            source?.close()
            return
        }
        queuedEpisode = target
        queuedStream = source
        queuedFile = file
        queuedGear = gear
        android.util.Log.i("TVPlayback", "Queued episode=${episode.index} without replacing the active player")
    }

    private fun advanceQueuedEpisode(media: CompatMediaPlayer, mediaId: String, oldPosition: Int, completed: Boolean, seq: Int) {
        if (seq != sequence || player !== media || episodes == null || queuedEpisode != index + 1 ||
            queuedEpisode < 0 || queuedEpisode >= episodes!!.size || episodes!![queuedEpisode].vid != mediaId
        ) return
        val previousIndex = index
        val next = episodes!![queuedEpisode]
        val previousStream = stream
        val nextGear = queuedGear!!
        val nextStream = queuedStream
        feedHistoryCommitted = true
        Store.progress(seriesId, previousIndex, max(0, oldPosition), max(lastKnownDuration, oldPosition))
        LibrarySync.flushProgress()
        media.removePlayedEpisodes()
        stream = nextStream
        queuedStream = null
        queuedFile = null
        queuedGear = null
        queuedEpisode = -1
        if (previousStream != null && previousStream !== stream) previousStream.close()
        index = previousIndex + 1
        activeGear = nextGear
        prepared = true
        firstFrame = false
        networkRetries = 0
        sourceRetries = 0
        profileRefreshes = 0
        performanceLagEvents = 0
        startupPosition = 0
        startupRewound = true
        startupCorrection = false
        restorePosition = 0
        restorePaused = false
        playbackStartedAt = SystemClock.elapsedRealtime()
        lastKnownDuration = 0
        progressSavedAt = 0
        startupRewound = true
        ended = false
        allFinished = false
        buffering = false
        bufferingStartedAt = 0
        lastTickPosition = -1
        lastTickAdvanceAt = 0
        bufferedPercent = 0
        upNextCancelled = false
        hideUpNext()
        loadingRequested = false
        ui.removeCallbacks(delayedLoading)
        loading.visibility = View.GONE
        seekPreview = -1
        ui.removeCallbacks(commitSeek)
        timeline.progress = 0
        timeline.secondaryProgress = 0
        setTimes(0, 0)
        subtitle.text = "第 ${next.index} 集  /  ${episodes!!.size} 集    ·    ${nextGear.shortSide()}P"
        qualityButton.text = "${nextGear.shortSide()}P"
        readyHint.text = ""
        PlaybackControl.starting(seriesId, seriesTitle, next.index, playbackIntent().getStringExtra(EXTRA_COVER))
        PlaybackControl.settings(playbackSpeed, "${nextGear.shortSide()}P")
        Store.markHistory(seriesId, seriesTitle, next.index, index, next.vid, playbackIntent().getStringExtra(EXTRA_COVER))
        loadDanmaku(seq, next)
        refreshEpisodeCells()
        if (foreground && !paused) media.start()
        monitorStart(seq, media)
        android.util.Log.i("TVPlayback", "Seamless episode transition $previousIndex -> $index auto=$completed")
    }

    private fun discardQueuedEpisode() {
        val currentPlayer = player
        if (currentPlayer is CompatMediaPlayer) currentPlayer.removeQueuedEpisodes()
        val source = queuedStream
        queuedStream = null
        if (source != null && source !== stream) source.close()
        queuedFile = null
        queuedGear = null
        queuedEpisode = -1
    }

    private fun videoReady(seq: Int, media: MediaPlayer, reason: String) {
        if (seq != sequence || player !== media || firstFrame || startupCorrection) return
        val position = media.currentPosition
        if (!startupRewound && !startupCorrection && position > startupPosition + 250) {
            startupRewound = true
            startupCorrection = true
            media.pause()
            android.util.Log.i("TVPlayback", "Correcting startup seq=$seq position=$position target=$startupPosition")
            seekNative(media, startupPosition)
            return
        }
        firstFrame = true
        buffering = false
        bufferingStartedAt = 0
        lastTickPosition = -1
        lastTickAdvanceAt = SystemClock.elapsedRealtime()
        feedErrors = 0
        decodeBusyRetries = 0
        media.setVolume(1f, 1f)
        setLoading(false, null)
        hideEpisodeCard()
        paintFeedActions()
        val slideDir = pendingSlideDir
        pendingSlideDir = 0
        if (switchCover.visibility == View.VISIBLE) {
            hideIncomingMask(true)
            val coverToken = feedSwitchToken
            val drop = Runnable {
                if (!destroyed && coverToken == feedSwitchToken && switchCover.visibility == View.VISIBLE) hideSwitchCover(false)
            }
            if (switchAnimator != null) ui.postDelayed(drop, 280) else drop.run()
        } else {
            hideSwitchCover(true)
            hideIncomingMask(false)
            if (slideDir != 0 && switchAnimator == null) startSlideTransition(surface, slideDir)
        }
        refreshPauseState()
        val workedRung = rung
        ui.postDelayed({
            if (seq == sequence && player === media && firstFrame && !failed) {
                networkRetries = 0
                sourceRetries = 0
                profileRefreshes = 0
                if (rungFromTimeout && workedRung > PlaybackCompatibility.startRung() && ++timeoutDowngrades < 2) {
                    PlaybackDiagnostics.event("decode_rung_once", PlaybackCompatibility.label(workedRung))
                } else PlaybackCompatibility.rungWorked(workedRung)
            }
        }, 6000)
        if (activeGear!!.shortSide() > 720) {
            ui.postDelayed({
                if (seq == sequence && player === media && firstFrame && !failed && performanceLagEvents == 0) {
                    timeoutDowngrades = 0
                    PlaybackCompatibility.confirmed()
                }
            }, 30000)
        }
        PlaybackDiagnostics.event("first_frame", "${activeGear!!.shortSide()}P position=${media.currentPosition}")
        android.util.Log.i(
            "TVPlayback",
            "Visible first frame seq=$seq position=${media.currentPosition} target=$startupPosition reason=$reason ms=${SystemClock.elapsedRealtime() - playbackStartedAt}"
        )
        scheduleWarmup(seq)
    }

    private fun recoverVideoSync(seq: Int, media: MediaPlayer, info: Int) {
        if (seq != sequence || player !== media || !prepared || !firstFrame || paused || buffering || !surfaceReady || destroyed) return
        val position = try {
            max(0, media.currentPosition)
        } catch (ignored: IllegalStateException) {
            return
        }
        val engine = if (media is CompatMediaPlayer) "Media3" else "system"
        PlaybackDiagnostics.event(
            "video_sync_recovery",
            "engine=$engine info=$info positionMs=$position quality=${activeGear?.shortSide()?.let { "${it}P" } ?: "unknown"}"
        )
        android.util.Log.w("TVPlayback", "Video decoder lag seq=$seq engine=$engine info=$info position=$position")
        val now = SystemClock.elapsedRealtime()
        if (now - lastVideoSyncRecoveryAt < 2500) return
        lastVideoSyncRecoveryAt = now
    }

    private fun recordMediaInfo(seq: Int, media: MediaPlayer, what: Int, extra: Int) {
        if (seq != sequence || player !== media) return
        val position = try {
            if (prepared) media.currentPosition else -1
        } catch (ignored: IllegalStateException) {
            -1
        }
        PlaybackDiagnostics.event(
            "media_info",
            "engine=${if (media is CompatMediaPlayer) "Media3" else "system"} what=$what extra=$extra positionMs=$position buffering=$buffering"
        )
    }

    private fun monitorStart(seq: Int, media: MediaPlayer) {
        startMonitor?.let { ui.removeCallbacks(it) }
        if (paused || !foreground || ended) return
        startMonitor = object : Runnable {
            private var checks = 0
            private var restarts = 0
            private var lastPosition = -1
            private var stagnantChecks = 0
            private var correctionChecks = 0

            override fun run() {
                if (seq != sequence || player !== media || destroyed || !prepared || failed) return
                if (!foreground || paused || ended || commentsOpen) return
                if (startupCorrection) {
                    if (++correctionChecks > 100) {
                        fallback(seq, IOException("首帧定位超时"))
                        return
                    }
                    ui.postDelayed(this, 100)
                    return
                }
                try {
                    val running = media.isPlaying
                    if (firstFrame && running) return
                    val position = media.currentPosition
                    checks++
                    if (!firstFrame && running && position > lastPosition && lastPosition >= 0 && position >= max(0, startupPosition - 500)) {
                        videoReady(seq, media, "advancing")
                        return
                    }
                    android.util.Log.i("TVPlayback", "StartCheck seq=$seq playing=$running position=$position check=$checks")
                    if (position > lastPosition) stagnantChecks = 0 else stagnantChecks++
                    lastPosition = position
                    if (!running && restarts < 3) {
                        media.start()
                        restarts++
                        android.util.Log.w("TVPlayback", "Restarted native playback seq=$seq attempt=$restarts")
                    }
                    if (!firstFrame && stagnantChecks >= 12 && stream != null) {
                        rungFromTimeout = true
                        fallback(seq, IOException("首帧解码停滞，切换兼容内核"))
                        return
                    }
                    if (checks >= if (activeGear != null && activeGear!!.shortSide() > 720) 15 else 30) {
                        rungFromTimeout = true
                        fallback(seq, IOException("首帧启动超时，自动恢复"))
                        return
                    }
                    ui.postDelayed(this, 1000)
                } catch (error: IllegalStateException) {
                    fallback(seq, error)
                }
            }
        }
        startMonitor?.let { ui.postDelayed(it, 350) }
    }

    private fun fitVideoSize(vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0) return
        val sw = root.width
        val sh = root.height
        if (sw <= 0 || sh <= 0) return
        val scale = sh.toFloat() / vh
        val width = (vw * scale).roundToInt()
        val height = (vh * scale).roundToInt()
        val current = surface.layoutParams
        if (current is FrameLayout.LayoutParams && current.width == width && current.height == height && current.gravity == Gravity.CENTER) return
        surface.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER)
    }

    private val tick = object : Runnable {
        override fun run() {
            val currentPlayer = player
            if (!prepared || currentPlayer == null) return
            try {
                val duration = currentPlayer.duration
                val position = if (firstFrame) currentPlayer.currentPosition else startupPosition
                if (duration > 0) lastKnownDuration = duration
                if (duration > 0 && seekPreview < 0) timeline.progress = (position * 1000L / duration).toInt()
                if (seekPreview < 0) setTimes(position, duration)
                refreshFeedInfo()
                if (!paused && firstFrame) feedDanmaku(position, duration)
                PlaybackControl.update(seriesTitle, episodes!![index].index, position, duration, paused)
                captureNativeFrameMetrics(sequence, currentPlayer, position)
                if (SystemClock.elapsedRealtime() - progressSavedAt >= 5000) savePlaybackPosition()
                if (firstFrame && !paused && !ended && !failed && foreground && surfaceReady) {
                    val now = SystemClock.elapsedRealtime()
                    if (lastTickPosition < 0 || position > lastTickPosition + 120) {
                        lastTickPosition = position
                        lastTickAdvanceAt = now
                        if (buffering && currentPlayer.isPlaying) {
                            buffering = false
                            bufferingStartedAt = 0
                            setLoading(false, null)
                        }
                    } else if (buffering && bufferingStartedAt > 0 && now - bufferingStartedAt >= BUFFERING_STALL_TIMEOUT_MS) {
                        val stalled = now - bufferingStartedAt
                        PlaybackDiagnostics.event("buffering_watchdog", "positionMs=$position stalledMs=$stalled")
                        android.util.Log.w("TVPlayback", "Buffering watchdog triggered seq=$sequence position=$position stalledMs=$stalled")
                        buffering = false
                        bufferingStartedAt = 0
                        fallback(sequence, IOException("缓冲超时，正在重新连接"))
                        return
                    } else if (!buffering && loading.visibility == View.VISIBLE && lastTickAdvanceAt > 0 &&
                        now - lastTickAdvanceAt >= BUFFERING_STALL_TIMEOUT_MS
                    ) {
                        val stalled = now - lastTickAdvanceAt
                        PlaybackDiagnostics.event("playback_stall_watchdog", "positionMs=$position stalledMs=$stalled")
                        android.util.Log.w("TVPlayback", "Playback stall watchdog triggered seq=$sequence position=$position stalledMs=$stalled")
                        lastTickAdvanceAt = 0
                        fallback(sequence, IOException("播放停滞，正在重新连接"))
                        return
                    }
                }
            } catch (ignored: IllegalStateException) {
            }
            ui.postDelayed(this, 500)
        }
    }

    private fun captureNativeFrameMetrics(seq: Int, media: MediaPlayer?, position: Int) {
        if (android.os.Build.VERSION.SDK_INT < 26 || media == null || media is CompatMediaPlayer) return
        val now = SystemClock.elapsedRealtime()
        val previousDataAt = lastMetricsDataAt
        if (now - lastMetricsSampleAt < 1500) return
        lastMetricsSampleAt = now
        try {
            val metrics: PersistableBundle? = media.metrics
            if (metrics == null) {
                if (lastMetricsLogAt == 0L) {
                    lastMetricsLogAt = now
                    PlaybackDiagnostics.event("native_metrics_unavailable", "player returned no metrics")
                }
                return
            }
            val codec = metrics.getString(MediaPlayer.MetricsConstants.CODEC_VIDEO, "unknown")
            val audioCodec = metrics.getString(MediaPlayer.MetricsConstants.CODEC_AUDIO, "unknown")
            val videoMime = metrics.getString(MediaPlayer.MetricsConstants.MIME_TYPE_VIDEO, "unknown")
            val audioMime = metrics.getString(MediaPlayer.MetricsConstants.MIME_TYPE_AUDIO, "unknown")
            val frames = metrics.getInt(MediaPlayer.MetricsConstants.FRAMES, -1)
            val dropped = metrics.getInt(MediaPlayer.MetricsConstants.FRAMES_DROPPED, -1)
            val droppedDelta = if (lastMetricsDropped < 0 || dropped < 0) -1 else dropped - lastMetricsDropped
            val frameDelta = if (lastMetricsFrames < 0 || frames < 0) -1 else frames - lastMetricsFrames
            val sampleDeltaMs = if (previousDataAt == 0L) 0L else now - previousDataAt
            val positionDelta = if (previousDataAt == 0L) 0L else position - lastMetricsPosition
            if (droppedDelta > 0 || now - lastMetricsLogAt >= 10000) {
                PlaybackDiagnostics.event(
                    "native_av_metrics",
                    "videoCodec=$codec videoMime=$videoMime audioCodec=$audioCodec audioMime=$audioMime sampleMs=$sampleDeltaMs posMs=$position posDeltaMs=$positionDelta videoFrames=$frames videoFrameDelta=$frameDelta videoDropped=$dropped videoDroppedDelta=$droppedDelta"
                )
                lastMetricsLogAt = now
            }
            if (firstFrame && !paused && !buffering && sampleDeltaMs > 0 && droppedDelta >= 12 && positionDelta >= sampleDeltaMs * 2 / 3) {
                android.util.Log.w("TVPlayback", "Native video dropped frames seq=$seq delta=$droppedDelta in ${sampleDeltaMs}ms; resyncing")
                recoverVideoSync(seq, media, MediaPlayer.MEDIA_INFO_VIDEO_TRACK_LAGGING)
            }
            if (dropped >= 0) lastMetricsDropped = dropped
            if (frames >= 0) lastMetricsFrames = frames
            lastMetricsPosition = position.toLong()
            lastMetricsDataAt = now
        } catch (error: RuntimeException) {
            if (lastMetricsLogAt == 0L) {
                lastMetricsLogAt = now
                PlaybackDiagnostics.event("native_metrics_error", error.javaClass.simpleName)
            }
        }
    }

    private fun savePlaybackPosition() {
        val currentPlayer = player
        if (!prepared || !firstFrame || currentPlayer == null || episodes == null || index < 0 || index >= episodes!!.size) return
        try {
            val position = currentPlayer.currentPosition
            val duration = currentPlayer.duration
            val wasCommitted = feedHistoryCommitted
            if (!feedCanRecordHistory(index, position, duration)) return
            if (feedMode && !wasCommitted) {
                val ep = episodes!![index]
                Store.markHistory(seriesId, seriesTitle, ep.index, index, ep.vid, playbackIntent().getStringExtra(EXTRA_COVER))
            }
            Store.progress(seriesId, index, position, duration)
            progressSavedAt = SystemClock.elapsedRealtime()
        } catch (ignored: IllegalStateException) {
        }
    }

    private fun setTimes(position: Int, duration: Int) {
        if (feedMode || feedLayer != null) time.text = "${formatTime(position)} / ${if (duration > 0) formatTime(duration) else "--:--"}"
        else {
            time.text = formatTime(position)
            remain.text = if (duration > 0) "-${formatTime(max(0, duration - position))}" else "--:--"
        }
        feedProgress(position, duration)
    }

    private fun togglePause() {
        if (failed || ended) {
            restorePosition = 0
            restorePaused = false
            playAt(index)
            return
        }
        val currentPlayer = player
        if (!prepared || currentPlayer == null) {
            paused = !paused
            restorePaused = paused
            refreshPauseState()
            return
        }
        try {
            paused = !paused
            if (paused) {
                bufferingStartedAt = 0
                lastTickAdvanceAt = 0
                if (currentPlayer.isPlaying) currentPlayer.pause()
            } else {
                lastTickAdvanceAt = SystemClock.elapsedRealtime()
                if (buffering) bufferingStartedAt = lastTickAdvanceAt
                currentPlayer.start()
            }
        } catch (ignored: IllegalStateException) {
            return
        }
        refreshPauseState()
        if (!paused) monitorStart(sequence, currentPlayer)
    }

    private fun refreshPauseState() {
        PlaybackControl.paused(paused)
        danmaku.setPaused(paused || ended || !firstFrame)
        playButton.contentDescription = if (ended) "重播本集" else if (paused) "播放" else "暂停"
        Ui.icon(playButton, if (paused || ended) IconView.PLAY else IconView.PAUSE, playButton.currentTextColor, 20)
        centerToggle.contentDescription = if (ended) "重播本集" else if (paused) "播放" else "暂停"
        centerToggleIcon.setType(if (paused || ended) IconView.PLAY else IconView.PAUSE)
        centerToggleIcon.setColor(if (centerToggle.hasFocus()) Ui.ON_FOCUS else 0xFFFFFFFF.toInt())
        paintFeedActions()
    }

    private fun seekBy(delta: Int) {
        val currentPlayer = player
        if (!prepared || currentPlayer == null) return
        try {
            val duration = currentPlayer.duration
            val base = if (seekPreview >= 0) seekPreview else currentPlayer.currentPosition
            seekPreview = max(0, min(max(0, duration - 300), base + delta))
            timeline.progress = (seekPreview * 1000L / max(1, duration)).toInt()
            setTimes(seekPreview, duration)
            timeline.setActive(true)
            readyHint.text = if (delta < 0) "快退 ${abs(delta) / 1000} 秒" else "快进 ${delta / 1000} 秒"
            ui.removeCallbacks(commitSeek)
            ui.postDelayed(commitSeek, 450)
            showChrome()
        } catch (ignored: IllegalStateException) {
        }
    }

    private fun commitPendingSeek() {
        val currentPlayer = player
        if (seekPreview < 0 || !prepared || currentPlayer == null) return
        val position = seekPreview
        seekPreview = -1
        timeline.setActive(false)
        readyHint.text = ""
        try {
            seekNative(currentPlayer, position)
            ended = false
            allFinished = false
            PlaybackControl.ended(false)
            refreshPauseState()
        } catch (ignored: IllegalStateException) {
        }
    }

    private fun seekNative(media: MediaPlayer, position: Int) {
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            media.seekTo(max(0, position).toLong(), if (position <= 0) MediaPlayer.SEEK_PREVIOUS_SYNC else MediaPlayer.SEEK_CLOSEST)
        } else media.seekTo(max(0, position))
    }

    private fun nextEpisode() {
        if (episodes == null || index + 1 >= episodes!!.size) {
            toast("已经是最后一集")
            return
        }
        android.util.Log.i("TVPlayback", "Manual next: index=$index target=${index + 1} seq=$sequence reuse=false")
        restorePosition = 0
        restorePaused = false
        playAt(index + 1, false)
    }

    private fun onEpisodeComplete() {
        savePlaybackPosition()
        LibrarySync.flushProgress()
        if (!feedMode && !degraded && episodes != null && index + 1 >= episodes!!.size) {
            val request = sequence
            FavoriteActions.onCompleted(this, seriesId, episodes!!.size, Runnable {
                if (!destroyed && request == sequence) {
                    paintFavorite()
                    continueAfterEpisodeComplete()
                }
            })
            return
        }
        continueAfterEpisodeComplete()
    }

    private fun continueAfterEpisodeComplete() {
        if (feedMode) {
            if (episodes != null && !degraded && index + 1 < episodes!!.size) {
                restorePosition = 0
                restorePaused = false
                playAt(index + 1)
            } else feedShow(feedIndex + 1, 1)
            return
        }
        android.util.Log.i(
            "TVPlayback",
            "Completed episode=${episodes!![index].index} seq=$sequence auto=${App.prefs().getBoolean("autoplay_next", true)}"
        )
        if (episodes != null && index + 1 < episodes!!.size && App.prefs().getBoolean("autoplay_next", true) && !upNextCancelled) {
            restorePosition = 0
            restorePaused = false
            playAt(index + 1)
            return
        }
        val seasonEnd = !degraded && episodes != null && index + 1 >= episodes!!.size
        if (seasonEnd && App.prefs().getBoolean("autoplay_next", true) && seriesDetail != null && seriesDetail!!.multiSeason) {
            val request = sequence
            val id = seriesId
            val detail = seriesDetail!!
            setLoading(true, "正在加载下一季…")
            App.io().execute {
                try {
                    val next = followingSeason(id, detail)
                    var soon: Repo.Season? = null
                    var reservedSoon = false
                    if (next == null) {
                        soon = upcomingSeason(id, detail)
                        if (soon != null && Session.loggedIn()) {
                            try {
                                for (entry in Account.reservations(false).items) {
                                    if (soon.id == entry.seriesId) {
                                        reservedSoon = true
                                        break
                                    }
                                }
                            } catch (ignored: Exception) {
                            }
                        }
                    }
                    val upcoming = soon
                    val alreadyReserved = reservedSoon
                    ui.post {
                        if (destroyed || request != sequence) return@post
                        if (next == null && upcoming != null) {
                            promptUpcomingSeason(upcoming, alreadyReserved)
                            return@post
                        }
                        if (next == null) {
                            finishPlayback(true)
                            return@post
                        }
                        android.util.Log.i("TVPlayback", "Continue season=${next.number}")
                        val nextIntent = Intent(this, PlayerActivity::class.java)
                        nextIntent.putExtra(EXTRA_SERIES, next.id)
                            .putExtra(EXTRA_TITLE, next.title)
                            .putExtra(EXTRA_COVER, next.cover)
                            .putExtra(EXTRA_INDEX, 0)
                        feedSwitching = true
                        changePlaybackIntent(nextIntent)
                    }
                } catch (error: Exception) {
                    ui.post {
                        if (destroyed || request != sequence) return@post
                        finishPlayback(false)
                        readyHint.text = "本季已播完 · 下一季加载失败"
                    }
                }
            }
            return
        }
        finishPlayback(seasonEnd)
    }

    private fun promptUpcomingSeason(season: Repo.Season, reserved: Boolean) {
        finishPlayback(true)
        val label = "第 ${season.number} 季"
        if (reserved) {
            readyHint.text = "本季已播完 · ${label}已预约"
            return
        }
        if (!Session.loggedIn()) {
            readyHint.text = "本季已播完 · ${label}尚未上线"
            return
        }
        readyHint.text = "本季已播完 · ${label}尚未上线"
        TvDialog.confirm(this, "${label}尚未上线", "上线后可在「我的 · 预约」查看。", "预约", Runnable {
            App.io().execute {
                var error: String? = null
                try {
                    Account.setReservation(season.id, true)
                } catch (e: Exception) {
                    error = e.message
                }
                val failure = error
                ui.post {
                    if (destroyed) return@post
                    if (failure != null) {
                        notice("预约失败：$failure", 4000)
                        return@post
                    }
                    readyHint.text = "本季已播完 · ${label}已预约"
                    notice("已预约$label", 3000)
                }
            }
        })
    }

    private fun upcomingSeason(id: String?, detail: Repo.Detail?): Repo.Season? {
        if (detail == null || !detail.multiSeason) return null
        val seasons = Repo.seasons(id, detail.relatedAlbumId)
        val current = currentSeasonNumber(id, detail, seasons)
        if (current <= 0) return null
        var found: Repo.Season? = null
        for (season in seasons) {
            if (season.number > current && season.episodes <= 0 && season.id != id &&
                (found == null || season.number < found!!.number)
            ) found = season
        }
        return found
    }

    private fun finishPlayback(complete: Boolean) {
        ended = true
        allFinished = complete
        paused = true
        buffering = false
        bufferingStartedAt = 0
        lastTickAdvanceAt = 0
        PlaybackControl.ended(true)
        setLoading(false, null)
        refreshPauseState()
        readyHint.text = if (allFinished) "已全部播放完毕" else "本集结束 · 可选择下一集"
        revealControls()
        ui.removeCallbacks(hideTask)
    }

    private fun pickPlaybackGear(gears: List<Gear>?): Gear? {
        val compatible = VideoDecoderSupport.compatible(gears)
        val highestAvailable = Repo.pickGear(compatible, null, Int.MAX_VALUE)
        if (highestAvailable == null) {
            forcedAboveCeiling = false
            return null
        }
        val chosen = Repo.pickGear(compatible, prefer ?: "720p", effectiveCeiling())
        forcedAboveCeiling = chosen == null
        return chosen ?: highestAvailable
    }

    private fun overlayOpen(): Boolean =
        isEpisodeOpen() || commentsOpen || (settingsDialog != null && settingsDialog!!.isShowing)

    private fun updateSettingsLabels() {
        val quality = if (prepared && activeGear != null) "${activeGear!!.shortSide()}P"
        else (prefer ?: "720P").uppercase(Locale.US)
        PlaybackControl.settings(playbackSpeed, quality)
        var speedValue = String.format(Locale.US, "%.2f", playbackSpeed)
        if (speedValue.indexOf('.') >= 0) speedValue = speedValue.replace(Regex("0+$"), "").replace(Regex("\\.$"), "")
        speedButton.text = "$speedValue×"
        qualityButton.text = quality
    }

    private fun applyPlaybackSpeed(feedback: Boolean) {
        val currentPlayer = player
        if (!prepared || currentPlayer == null) return
        try {
            if (playbackSpeed != appliedSpeed) {
                currentPlayer.setPlaybackParams(PlaybackParams().setSpeed(playbackSpeed).setPitch(1f))
                appliedSpeed = playbackSpeed
            }
            if ((paused || !foreground) && currentPlayer.isPlaying) currentPlayer.pause()
            if (feedback) toast("播放速度 ${playbackSpeed}×")
        } catch (error: RuntimeException) {
            playbackSpeed = 1f
            if (feedback) toast("设备不支持该倍速，已恢复 1x")
        }
        updateSettingsLabels()
    }

    private fun options(heading: String, labels: List<String>, selected: Int, action: ChoiceAction) {
        options(heading, labels, selected, selected, action)
    }

    private fun options(heading: String, labels: List<String>, selected: Int, focus: Int, action: ChoiceAction) {
        settingsDialog?.dismiss()
        val visibleBefore = chromeVisible
        val focusedBefore = focusedView()
        ui.removeCallbacks(hideTask)
        val dialog = Dialog(this)
        settingsDialog = dialog
        Ui.closeOnBack(dialog)
        val panel = Ui.column(this)
        Ui.padding(panel, 24f, 20f, 24f, 20f)
        panel.setBackground(Ui.round(this, Ui.SURFACE, 16f))
        panel.addView(text(heading, 22f, Ui.TEXT, true))
        val scroll = FocusScrollView(this)
        scroll.isFillViewport = false
        val list = Ui.column(this)
        Ui.padding(list, 0f, 16f, 0f, 0f)
        scroll.addView(list)
        panel.addView(scroll, Ui.lp(-1, 0, 1f))
        val buttons = ArrayList<View>()
        for (n in labels.indices) {
            val choice = n
            val on = n == selected
            val row = Ui.row(this)
            row.gravity = Gravity.CENTER_VERTICAL
            row.isFocusable = true
            Ui.padding(row, 18f, 0f, 14f, 0f)
            if (android.os.Build.VERSION.SDK_INT >= 26) row.setDefaultFocusHighlightEnabled(false)
            val parts = labels[n].split("\t", limit = 2)
            val label = text(parts[0], 17f, Ui.TEXT, on)
            row.addView(label, Ui.lp(0, -2, 1f))
            val value = if (parts.size > 1) text(parts[1], 15f, Ui.TEXT_3, false) else null
            if (value != null) {
                val vl = Ui.lp(-2, -2)
                vl.rightMargin = dp(8)
                row.addView(value, vl)
            }
            val check = IconView(this, IconView.CHECK, 18)
            check.visibility = if (on) View.VISIBLE else if (value != null) View.GONE else View.INVISIBLE
            row.addView(check, Ui.lp(dp(18), dp(18)))
            val paint = Runnable {
                val focused = row.hasFocus()
                row.setBackground(if (focused) Ui.round(this, Ui.FOCUS_FILL, 12f) else null)
                val fg = if (focused) Ui.ON_FOCUS else if (on) Ui.ACCENT_TEXT else Ui.TEXT
                label.setTextColor(fg)
                check.setColor(fg)
                if (value != null) value.setTextColor(if (focused) Ui.ON_FOCUS else Ui.TEXT_3)
            }
            paint.run()
            row.setOnFocusChangeListener { _, _ -> paint.run() }
            row.setOnClickListener { dialog.dismiss(); action.accept(choice) }
            val lp = Ui.lp(-1, dp(50))
            lp.bottomMargin = dp(4)
            list.addView(row, lp)
            buttons.add(row)
        }
        dialog.setOnDismissListener {
            if (settingsDialog === dialog) settingsDialog = null
            if (!destroyed) restoreChrome(visibleBefore, focusedBefore)
        }
        dialog.setContentView(panel)
        Ui.popIn(panel)
        dialog.show()
        val window = dialog.window
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent)
            window.setLayout(min(dp(440), root.width - dp(48)), min(root.height - dp(48), dp(80 + labels.size * 56)))
        }
        if (buttons.isNotEmpty()) buttons[max(0, min(focus, buttons.size - 1))].requestFocus()
    }

    private fun openSpeed() {
        val rates = floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        val labels = ArrayList<String>()
        var selected = 1
        for (n in rates.indices) {
            labels.add(rates[n].toString() + "×" + if (rates[n] == 1f) "  正常速度" else "")
            if (rates[n] == playbackSpeed) selected = n
        }
        labels.add("换集保持倍速\t" + if (speedLocked) "开启" else "关闭")
        options("倍速", labels, selected, selected, ChoiceAction { n ->
            if (n == rates.size) {
                speedLocked = !speedLocked
                App.prefs().edit().putBoolean("speed_lock", speedLocked).putFloat("play_speed", playbackSpeed).apply()
                updateSettingsLabels()
                openSpeed()
            } else {
                playbackSpeed = rates[n]
                if (speedLocked) App.prefs().edit().putFloat("play_speed", playbackSpeed).apply()
                applyPlaybackSpeed(true)
            }
        })
    }

    private fun openQuality() {
        val list = episodes ?: return
        val request = sequence
        val episode = list[index]
        val vid = episode.vid
        ui.removeCallbacks(hideTask)
        toast("正在读取可用清晰度")
        App.io().execute {
            try {
                val all = gearsFor(episode)
                val choices = TreeMap<Int, Gear>(Collections.reverseOrder())
                for (gear in VideoDecoderSupport.compatible(all)) {
                    if (gear.shortSide() > 0 && gear.shortSide() <= effectiveCeiling() && !choices.containsKey(gear.shortSide())) {
                        choices[gear.shortSide()] = gear
                    }
                }
                val gears = ArrayList(choices.values)
                ui.post {
                    if (destroyed || request != sequence) return@post
                    val labels = ArrayList<String>()
                    var selected = 0
                    for (n in gears.indices) {
                        val gear = gears[n]
                        labels.add("${gear.shortSide()}P")
                        if (gear.definition == prefer) selected = n
                    }
                    if (gears.isEmpty()) {
                        toast("本集清晰度暂未返回，请重试")
                        return@post
                    }
                    options("清晰度", labels, selected, selected, ChoiceAction { n ->
                        val next = gears[n].definition
                        if (next == prefer) return@ChoiceAction
                        restorePosition = 0
                        restorePaused = paused
                        if (prepared && player != null) {
                            try {
                                restorePosition = player!!.currentPosition
                            } catch (ignored: IllegalStateException) {
                            }
                        }
                        prefer = next
                        App.prefs().edit().putString("quality", prefer).apply()
                        keepRate = true
                        playAt(index)
                    })
                }
            } catch (error: Exception) {
                ui.post { toast("清晰度读取失败，请重试") }
            }
        }
    }

    private fun openPlaybackSettings() = openPlaybackSettings(0)

    private fun openPlaybackSettings(focus: Int) {
        val auto = App.prefs().getBoolean("autoplay_next", true)
        val labels = ArrayList(
            listOf(
                "本集评论",
                "整部剧的剧评",
                "自动连播下一集\t" + if (auto) "开启" else "关闭"
            )
        )
        if (seriesDetail != null && seriesDetail!!.multiSeason) {
            labels.add("切换季" + if (seriesDetail!!.seasonIndex > 0) "\t当前第 ${seriesDetail!!.seasonIndex} 季" else "")
        }
        options("更多", labels, -1, focus, ChoiceAction { n ->
            when (n) {
                0 -> showComments(true)
                1 -> showComments(false)
                2 -> options("自动连播下一集", listOf("开启", "关闭"), if (auto) 0 else 1, ChoiceAction { k ->
                    setAutoNext(k == 0)
                    openPlaybackSettings(2)
                })
                else -> openSeasons()
            }
        })
    }

    private fun toggleFavorite() {
        val id = seriesId ?: return
        val vid = if (episodes.isNullOrEmpty()) null else episodes!![max(0, min(index, episodes!!.size - 1))].vid
        FavoriteActions.toggle(
            this, id, seriesTitle, playbackIntent().getStringExtra(EXTRA_COVER), vid,
            Runnable {
                val on = Store.isFavorite(seriesId)
                toast(if (on) "已加入追剧" else "已取消追剧")
                paintFavorite()
            }
        )
    }

    private fun paintFavorite() {
        val on = Store.isFavorite(seriesId)
        favoriteButton.text = if (on) "已追剧" else "追剧"
        Ui.icon(favoriteButton, IconView.STAR, favoriteButton.currentTextColor, 20)
        val drawable = favoriteButton.compoundDrawables[0]
        if (on && drawable is IconDrawable) drawable.setFilled(true)
        paintFeedActions()
    }

    private fun openSeasons() = openEpisodes(true)

    private fun openComments() = showComments(true)

    private fun showComments(episode: Boolean) {
        val id = seriesId ?: return
        val list = episodes
        if (list == null || commentsOpen) return
        val request = sequence
        val resume = !paused && !ended && !failed
        val visibleBefore = chromeVisible
        val focusedBefore = focusedView()
        if (resume) {
            if (prepared && player != null) {
                try {
                    if (player!!.isPlaying) player!!.pause()
                } catch (ignored: IllegalStateException) {
                }
            }
            paused = true
            refreshPauseState()
        }
        commentsOpen = true
        ui.removeCallbacks(hideTask)
        val current = list[index]
        commentsDialog = CommentsDialog.show(
            this, id, if (episode) current.vid else null,
            if (episode) "第 ${current.index} 集评论" else "整部剧的剧评",
            Runnable {
                commentsOpen = false
                commentsDialog = null
                if (resume && request == sequence && !ended && !failed) {
                    restorePaused = false
                    if (foreground && surfaceReady) {
                        paused = false
                        if (prepared && player != null) {
                            try {
                                player!!.start()
                                monitorStart(sequence, player!!)
                            } catch (ignored: IllegalStateException) {
                            }
                        }
                        refreshPauseState()
                    } else resumeAfterPause = true
                }
                if (request == sequence && !destroyed) restoreChrome(visibleBefore, focusedBefore)
            }
        )
    }

    private fun isEpisodeOpen(): Boolean =
        this::episodeOverlay.isInitialized && episodeOverlay.visibility == View.VISIBLE

    private fun openEpisodes() = openEpisodes(false)

    private fun openEpisodes(focusSeasons: Boolean) {
        val list = episodes
        if (list == null || list.isEmpty() || isEpisodeOpen()) return
        episodeOverlayGen++
        episodeChromeBefore = chromeVisible
        hideChrome()
        episodeOverlay.removeAllViews()
        episodeCells.clear()
        browseSeriesId = seriesId
        browseDetail = seriesDetail
        browseEpisodes = episodes
        browseSeasons = null
        browseSeasonRequest++
        seasonTabViews.clear()
        rangeTabs.clear()
        episodeSheet = Ui.column(this)
        episodeSheet.isClickable = true
        Ui.padding(episodeSheet, 26f, 22f, 26f, 20f)
        episodeSheet.setBackground(Ui.roundStroke(this, 0xEB1C1C1F.toInt(), 28f, 0x1FFFFFFF, 1f))

        val header = Ui.row(this)
        header.addView(text("选集", 22f, 0xFFFFFFFF.toInt(), true))
        episodeCountText = text("共 ${browseEpisodes!!.size} 集", 14f, 0x99FFFFFF.toInt(), false)
        val cl = Ui.lp(0, -2, 1f)
        cl.leftMargin = dp(10)
        header.addView(episodeCountText, cl)
        jumpHint = text("点集数直接播放 · 输入集数快速跳转", 12f, 0x80FFFFFF.toInt(), false)
        jumpHint.isSingleLine = true
        jumpBuffer = ""
        val locate = Ui.action(this, "输入集数", -1, false)
        playbackButtonState(locate, false)
        locate.setOnFocusChangeListener { _, focus -> playbackButtonState(locate, focus) }
        locate.setOnClickListener { showKeypad() }
        header.addView(locate, Ui.lp(-2, dp(40)))
        val close = Ui.action(this, "收起", IconView.CLOSE, false)
        close.id = View.generateViewId()
        playbackButtonState(close, false)
        close.setOnFocusChangeListener { _, focus -> playbackButtonState(close, focus) }
        close.setOnClickListener { closeEpisodes() }
        header.addView(close, Ui.lp(-2, dp(40)))
        (close.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(8)
        episodeSheet.addView(header, Ui.lp(-1, dp(42)))

        episodeDetailBox = Ui.column(this)
        episodeDetailBox.setBackground(Ui.roundStroke(this, 0x14FFFFFF, 14f, 0x18FFFFFF, 1f))
        Ui.padding(episodeDetailBox, 12f, 10f, 12f, 10f)
        val detailRow = Ui.row(this)
        detailRow.gravity = Gravity.CENTER_VERTICAL
        episodeDetailCover = ImageView(this)
        episodeDetailCover.scaleType = ImageView.ScaleType.CENTER_CROP
        episodeDetailCover.setBackground(Ui.round(this, 0x22FFFFFF, 8f))
        episodeDetailCover.clipToOutline = true
        detailRow.addView(episodeDetailCover, Ui.lp(dp(50), dp(68)))
        val detailMetaCol = Ui.column(this)
        val dml = Ui.lp(0, -2, 1f)
        dml.leftMargin = dp(12)
        episodeDetailTitle = text("", 15f, 0xFFFFFFFF.toInt(), true)
        episodeDetailTitle.isSingleLine = true
        episodeDetailTitle.ellipsize = TextUtils.TruncateAt.END
        episodeDetailMeta = text("", 12f, 0xAAFFFFFF.toInt(), false)
        episodeDetailMeta.isSingleLine = true
        episodeDetailMeta.ellipsize = TextUtils.TruncateAt.END
        episodeDetailIntro = text("", 12f, 0x88FFFFFF.toInt(), false)
        episodeDetailIntro.maxLines = 2
        episodeDetailIntro.ellipsize = TextUtils.TruncateAt.END
        detailMetaCol.addView(episodeDetailTitle, Ui.lp(-1, -2))
        val dmtl = Ui.lp(-1, -2)
        dmtl.topMargin = dp(3)
        detailMetaCol.addView(episodeDetailMeta, dmtl)
        val ditl = Ui.lp(-1, -2)
        ditl.topMargin = dp(3)
        detailMetaCol.addView(episodeDetailIntro, ditl)
        detailRow.addView(detailMetaCol, dml)
        episodeDetailBox.addView(detailRow, Ui.lp(-1, -2))
        episodePlayingStatus = text("", 12f, Ui.ACCENT_TEXT, true)
        episodePlayingStatus.isSingleLine = true
        episodePlayingStatus.visibility = View.GONE
        val psl = Ui.lp(-1, -2)
        psl.topMargin = dp(6)
        episodeDetailBox.addView(episodePlayingStatus, psl)
        val dbl = Ui.lp(-1, -2)
        dbl.topMargin = dp(10)
        episodeSheet.addView(episodeDetailBox, dbl)
        renderBrowseDetailHeader()

        episodeSeasonScroll = HorizontalScrollView(this)
        episodeSeasonScroll.isHorizontalScrollBarEnabled = false
        episodeSeasonScroll.clipToPadding = false
        episodeSeasonScroll.isFillViewport = true
        episodeSeasonTabs = Ui.row(this)
        episodeSeasonScroll.addView(episodeSeasonTabs)
        episodeSeasonScroll.visibility = View.GONE
        val ssl = Ui.lp(-1, dp(40))
        ssl.topMargin = dp(10)
        episodeSheet.addView(episodeSeasonScroll, ssl)

        val jl = Ui.lp(-1, -2)
        jl.topMargin = dp(6)
        episodeSheet.addView(jumpHint, jl)

        episodePage = index / 100
        val ranges = HorizontalScrollView(this)
        ranges.isHorizontalScrollBarEnabled = false
        ranges.clipToPadding = false
        episodeRangeTabsHost = Ui.row(this)
        ranges.addView(episodeRangeTabsHost)
        episodeRanges = ranges
        val rangeLayout = Ui.lp(-1, dp(40))
        rangeLayout.topMargin = dp(8)
        episodeSheet.addView(ranges, rangeLayout)

        val columns = 4
        episodeGrid = GridView(this)
        episodeGrid.numColumns = columns
        episodeGrid.horizontalSpacing = dp(10)
        episodeGrid.verticalSpacing = dp(10)
        episodeGrid.clipToPadding = false
        episodeGrid.setPadding(0, dp(4), 0, dp(8))
        episodeGrid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        episodeGrid.selector = android.graphics.drawable.ColorDrawable(android.R.color.transparent)
        episodeGrid.isVerticalScrollBarEnabled = false
        episodeGrid.adapter = object : BaseAdapter() {
            override fun getCount(): Int = browseEpisodes?.let {
                max(0, min(100, it.size - episodePage * 100))
            } ?: 0

            override fun getItem(position: Int): Any? = browseEpisodes!![episodePage * 100 + position]

            override fun getItemId(position: Int): Long = (episodePage * 100 + position).toLong()

            override fun getView(position: Int, recycled: View?, parent: ViewGroup?): View {
                val cell = if (recycled is TextView) recycled else text("", 16f, Ui.TEXT, true)
                cell.gravity = Gravity.CENTER
                cell.layoutParams = AbsListView.LayoutParams(-1, dp(56))
                cell.tag = episodePage * 100 + position
                paintEpisode(cell, episodePage * 100 + position, episodeGrid.hasFocus() && episodeGrid.selectedItemPosition == position)
                return cell
            }
        }
        episodeGrid.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                refreshEpisodeCells()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        episodeGrid.setOnFocusChangeListener { _, _ -> refreshEpisodeCells() }
        episodeGrid.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            val browseList = browseEpisodes ?: return@OnItemClickListener
            val absolute = episodePage * 100 + position
            if (absolute < 0 || absolute >= browseList.size) return@OnItemClickListener
            if (seriesId != null && seriesId == browseSeriesId) {
                if (absolute == index) closeEpisodes()
                else {
                    restorePosition = 0
                    restorePaused = false
                    playAt(absolute)
                }
            } else if (browseDetail != null && browseDetail!!.episodes.isNotEmpty()) {
                switchPlayingSeason(browseSeriesId, browseDetail!!, absolute)
            }
        }
        episodeGrid.setOnKeyListener { _, key, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val position = episodeGrid.selectedItemPosition
            if (key == KeyEvent.KEYCODE_DPAD_LEFT && position % columns == 0) return@setOnKeyListener true
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT && (position % columns == columns - 1 || position == episodeGrid.count - 1)) return@setOnKeyListener true
            if (key == KeyEvent.KEYCODE_DPAD_UP && position < columns) {
                if (rangeTabs.isNotEmpty()) {
                    rangeTabs[min(episodePage, rangeTabs.size - 1)].requestFocus()
                    return@setOnKeyListener true
                }
                if (seasonTabViews.isNotEmpty()) {
                    focusCurrentSeasonTab()
                    return@setOnKeyListener true
                }
                locate.requestFocus()
                return@setOnKeyListener true
            }
            if (key == KeyEvent.KEYCODE_DPAD_DOWN && position + columns >= episodeGrid.count) return@setOnKeyListener true
            false
        }
        val headerKeys = View.OnKeyListener { _, key, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@OnKeyListener false
            if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (seasonTabViews.isNotEmpty()) {
                    focusCurrentSeasonTab()
                    return@OnKeyListener true
                }
                if (rangeTabs.isNotEmpty()) {
                    rangeTabs[min(episodePage, rangeTabs.size - 1)].requestFocus()
                    return@OnKeyListener true
                }
                episodeGrid.requestFocus()
                return@OnKeyListener true
            }
            if (key == KeyEvent.KEYCODE_DPAD_UP) return@OnKeyListener true
            if (key == KeyEvent.KEYCODE_DPAD_LEFT) {
                locate.requestFocus()
                return@OnKeyListener true
            }
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                close.requestFocus()
                return@OnKeyListener true
            }
            false
        }
        locate.setOnKeyListener(headerKeys)
        close.setOnKeyListener(headerKeys)
        rebuildRangeTabs(locate)

        val gridLayout = Ui.lp(-1, 0, 1f)
        gridLayout.topMargin = dp(10)
        episodeSheet.addView(episodeGrid, gridLayout)
        val panelHeight = (root.height * 0.78f).toInt()
        val panel = FrameLayout.LayoutParams(-1, panelHeight, Gravity.BOTTOM)
        episodeSheet.setBackground(Ui.round(this, 0xF21C1C1F.toInt(), 20f))
        episodeOverlay.addView(episodeSheet, panel)
        episodeOverlay.visibility = View.VISIBLE
        episodeSheet.translationY = panelHeight.toFloat()
        episodeSheet.alpha = 0f
        episodeSheet.animate().translationY(0f).alpha(1f).setDuration(220)
            .setInterpolator(DecelerateInterpolator(2f)).start()
        episodeGrid.post {
            selectEpisodePage(index / 100)
            episodeGrid.requestFocus()
            episodeGrid.setSelection(index % 100)
            refreshEpisodeCells()
        }

        val detail = seriesDetail
        if (detail != null && !detail.relatedAlbumId.isNullOrEmpty()) {
            val currentId = seriesId
            val album = detail.relatedAlbumId
            val cached = Repo.cachedSeasonsQuick(currentId, album)
            if (cached != null) {
                val playable = cached.filter { it.episodes > 0 || currentId == it.id }
                if (playable.size > 1) {
                    browseSeasons = playable
                    renderSeasonTabsInDrawer(locate, focusSeasons)
                    renderBrowseDetailHeader()
                }
            } else {
                showSeasonTabsSkeleton()
                val request = browseSeasonRequest
                App.io().execute {
                    try {
                        val all = Repo.seasonsQuick(currentId, album)
                        val playable = all.filter { it.episodes > 0 || currentId == it.id }
                        ui.post {
                            if (!isEpisodeOpen() || request != browseSeasonRequest) return@post
                            stopSeasonSkeletonAnimator()
                            if (playable.size <= 1) {
                                episodeSeasonTabs.removeAllViews()
                                episodeSeasonScroll.visibility = View.GONE
                                return@post
                            }
                            browseSeasons = playable
                            renderSeasonTabsInDrawer(locate, focusSeasons)
                            renderBrowseDetailHeader()
                        }
                    } catch (ignored: Exception) {
                        ui.post {
                            if (!isEpisodeOpen() || request != browseSeasonRequest) return@post
                            stopSeasonSkeletonAnimator()
                            episodeSeasonTabs.removeAllViews()
                            episodeSeasonScroll.visibility = View.GONE
                        }
                    }
                }
            }
        }
    }

    private fun showSeasonTabsSkeleton() {
        if (!this::episodeSeasonTabs.isInitialized || !this::episodeSeasonScroll.isInitialized) return
        stopSeasonSkeletonAnimator()
        episodeSeasonTabs.removeAllViews()
        seasonTabViews.clear()
        for (i in 0 until 4) {
            val pill = View(this)
            pill.isFocusable = false
            pill.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            pill.setBackground(Ui.round(this, 0x24FFFFFF, 18f))
            val lp = Ui.lp(dp(74), dp(36))
            lp.rightMargin = dp(8)
            episodeSeasonTabs.addView(pill, lp)
        }
        episodeSeasonTabs.alpha = 0.55f
        episodeSeasonScroll.visibility = View.VISIBLE
        seasonSkeletonAnimator = ObjectAnimator.ofFloat(episodeSeasonTabs, "alpha", 0.45f, 0.95f)
        seasonSkeletonAnimator!!.duration = 700
        seasonSkeletonAnimator!!.repeatMode = ValueAnimator.REVERSE
        seasonSkeletonAnimator!!.repeatCount = ValueAnimator.INFINITE
        seasonSkeletonAnimator!!.start()
    }

    private fun stopSeasonSkeletonAnimator() {
        seasonSkeletonAnimator?.cancel()
        seasonSkeletonAnimator = null
        if (this::episodeSeasonTabs.isInitialized) episodeSeasonTabs.alpha = 1f
    }

    private fun renderBrowseDetailHeader() {
        if (!this::episodeDetailBox.isInitialized) return
        val detail = browseDetail ?: seriesDetail
        val cover = if (detail != null && !detail.cover.isNullOrEmpty()) detail.cover else playbackIntent().getStringExtra(EXTRA_COVER)
        if (!cover.isNullOrEmpty()) ImageLoader.load(cover, episodeDetailCover, dp(50), dp(68))
        val titleText = if (detail != null && !detail.title.isNullOrEmpty()) detail.title else (seriesTitle ?: "")
        episodeDetailTitle.text = titleText
        val parts = ArrayList<String>()
        if (browseSeasons != null) {
            for (season in browseSeasons!!) {
                if (season.id == browseSeriesId) {
                    parts.add("第 ${season.number} 季")
                    break
                }
            }
        }
        val episodeCount = browseEpisodes?.size ?: 0
        if (episodeCount > 0) parts.add("全 $episodeCount 集")
        if (detail != null && detail.playCount > 0) {
            if (detail.playCount >= 100_000_000L) parts.add(String.format(Locale.US, "%.1f亿播放", detail.playCount / 1e8))
            else if (detail.playCount >= 10_000L) parts.add(String.format(Locale.US, "%.1f万播放", detail.playCount / 1e4))
        }
        episodeDetailMeta.text = TextUtils.join(" · ", parts)
        val introText = if (detail != null && detail.intro != null) detail.intro.trim() else ""
        episodeDetailIntro.text = introText
        episodeDetailIntro.visibility = if (introText.isEmpty()) View.GONE else View.VISIBLE
        episodeCountText.text = "共 $episodeCount 集"
        val differentSeason = seriesId != null && browseSeriesId != null && seriesId != browseSeriesId
        if (differentSeason && episodes != null && index >= 0 && index < episodes!!.size) {
            var currentSeasonLabel = ""
            if (browseSeasons != null) {
                for (season in browseSeasons!!) {
                    if (seriesId == season.id) {
                        currentSeasonLabel = "第 ${season.number} 季 · "
                        break
                    }
                }
            }
            episodePlayingStatus.text = "当前仍在播放：${currentSeasonLabel}第 ${episodes!![index].index} 集"
            episodePlayingStatus.visibility = View.VISIBLE
        } else episodePlayingStatus.visibility = View.GONE
    }

    private fun renderSeasonTabsInDrawer(locate: View, focusSeasons: Boolean) {
        if (!this::episodeSeasonTabs.isInitialized || browseSeasons == null || browseSeasons!!.size <= 1) return
        episodeSeasonTabs.removeAllViews()
        seasonTabViews.clear()
        for (i in browseSeasons!!.indices) {
            val position = i
            val season = browseSeasons!![i]
            val tab = Ui.action(this, "第 ${season.number} 季", -1, false)
            tab.setCompoundDrawables(null, null, null, null)
            tab.compoundDrawablePadding = 0
            val lp = Ui.lp(-2, dp(36))
            lp.rightMargin = dp(8)
            Ui.padding(tab, 14f, 0f, 14f, 0f)
            episodeSeasonTabs.addView(tab, lp)
            seasonTabViews.add(tab)
            val selected = season.id == browseSeriesId
            paintRangeTab(tab, false, selected)
            tab.setOnFocusChangeListener { _, focus ->
                paintRangeTab(tab, focus, season.id == browseSeriesId)
                if (focus) episodeSeasonScroll.smoothScrollTo(max(0, tab.left - dp(12)), 0)
            }
            tab.setOnClickListener { browseSeasonInDrawer(season, locate) }
            tab.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                if (key == KeyEvent.KEYCODE_DPAD_UP) {
                    locate.requestFocus()
                    return@setOnKeyListener true
                }
                if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (rangeTabs.isNotEmpty()) {
                        rangeTabs[min(episodePage, rangeTabs.size - 1)].requestFocus()
                        return@setOnKeyListener true
                    }
                    episodeGrid.requestFocus()
                    return@setOnKeyListener true
                }
                if ((key == KeyEvent.KEYCODE_DPAD_LEFT && position == 0) ||
                    (key == KeyEvent.KEYCODE_DPAD_RIGHT && position == seasonTabViews.size - 1)
                ) return@setOnKeyListener true
                false
            }
        }
        episodeSeasonScroll.visibility = View.VISIBLE
        if (focusSeasons) episodeSeasonScroll.post { focusCurrentSeasonTab() }
    }

    private fun focusCurrentSeasonTab() {
        if (browseSeasons == null || seasonTabViews.isEmpty()) return
        for (i in browseSeasons!!.indices) {
            if (i < seasonTabViews.size && browseSeasons!![i].id == browseSeriesId) {
                seasonTabViews[i].requestFocus()
                return
            }
        }
        seasonTabViews[0].requestFocus()
    }

    private fun paintSeasonTabsInDrawer() {
        if (browseSeasons == null) return
        for (i in browseSeasons!!.indices) {
            if (i < seasonTabViews.size) {
                val tab = seasonTabViews[i]
                paintRangeTab(tab, tab.hasFocus(), browseSeasons!![i].id == browseSeriesId)
            }
        }
    }

    private fun browseSeasonInDrawer(season: Repo.Season, locate: View) {
        if (season.id == browseSeriesId) return
        val request = ++browseSeasonRequest
        browseSeriesId = season.id
        paintSeasonTabsInDrawer()
        if (season.id == seriesId && seriesDetail != null) {
            browseDetail = seriesDetail
            browseEpisodes = episodes
            applyBrowsedSeasonUi(locate, index / 100)
            return
        }
        val memory = Repo.memoryDetail(season.id)
        if (memory != null && memory.episodes.isNotEmpty()) {
            browseDetail = memory
            browseEpisodes = memory.episodes
            applyBrowsedSeasonUi(locate, 0)
            return
        }
        episodeDetailTitle.text = season.title ?: "第 ${season.number} 季"
        episodeDetailMeta.text = "正在加载该季选集…"
        episodeDetailIntro.visibility = View.GONE
        if (!season.cover.isNullOrEmpty()) ImageLoader.load(season.cover, episodeDetailCover, dp(50), dp(68))
        App.io().execute {
            try {
                val loaded = Repo.detail(season.id)
                ui.post {
                    if (!isEpisodeOpen() || request != browseSeasonRequest) return@post
                    browseDetail = loaded
                    browseEpisodes = loaded.episodes
                    applyBrowsedSeasonUi(locate, 0)
                }
            } catch (e: Exception) {
                ui.post {
                    if (!isEpisodeOpen() || request != browseSeasonRequest) return@post
                    toast("该季加载失败，请重试")
                }
            }
        }
    }

    private fun applyBrowsedSeasonUi(locate: View, page: Int) {
        renderBrowseDetailHeader()
        episodeDetailBox.alpha = 0.55f
        episodeDetailBox.animate().cancel()
        episodeDetailBox.animate().alpha(1f).setDuration(160).start()
        episodePage = page
        rebuildRangeTabs(locate)
        selectEpisodePage(page)
    }

    private fun rebuildRangeTabs(locate: View) {
        if (!this::episodeRangeTabsHost.isInitialized) return
        episodeRangeTabsHost.removeAllViews()
        rangeTabs.clear()
        val total = browseEpisodes?.size ?: 0
        val ranges = episodeRanges as HorizontalScrollView
        var page = 0
        while (total > 100 && page * 100 < total) {
            val target = page
            val tab = Ui.action(this, "${page * 100 + 1}~${min(total, page * 100 + 100)}", IconView.EPISODES, false)
            tab.setCompoundDrawables(null, null, null, null)
            tab.compoundDrawablePadding = 0
            val tabLp = Ui.lp(-2, dp(36))
            tabLp.rightMargin = dp(8)
            Ui.padding(tab, 14f, 0f, 14f, 0f)
            episodeRangeTabsHost.addView(tab, tabLp)
            rangeTabs.add(tab)
            tab.setOnFocusChangeListener { _, focus ->
                paintRangeTab(tab, focus, target == episodePage)
                if (focus) ranges.smoothScrollTo(max(0, tab.left - dp(12)), 0)
            }
            val sameSeason = seriesId != null && seriesId == browseSeriesId
            tab.setOnClickListener {
                selectEpisodePage(target)
                episodeGrid.requestFocus()
                episodeGrid.setSelection(if (sameSeason && target == index / 100) index % 100 else 0)
            }
            tab.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
                    selectEpisodePage(target)
                    episodeGrid.requestFocus()
                    episodeGrid.setSelection(if (sameSeason && target == index / 100) index % 100 else 0)
                    return@setOnKeyListener true
                }
                if (key == KeyEvent.KEYCODE_DPAD_UP) {
                    if (seasonTabViews.isNotEmpty()) focusCurrentSeasonTab() else locate.requestFocus()
                    return@setOnKeyListener true
                }
                if ((key == KeyEvent.KEYCODE_DPAD_LEFT && target == 0) ||
                    (key == KeyEvent.KEYCODE_DPAD_RIGHT && target == rangeTabs.size - 1)
                ) return@setOnKeyListener true
                false
            }
            page++
        }
        episodeRanges.visibility = if (total > 100) View.VISIBLE else View.GONE
    }

    private fun switchPlayingSeason(targetSeriesId: String?, targetDetail: Repo.Detail?, targetEpIndex: Int) {
        if (targetSeriesId == null || targetDetail == null || targetDetail.episodes.isEmpty()) return
        savePlaybackPosition()
        LibrarySync.flushProgress()
        closeEpisodes(true, false)
        seriesId = targetSeriesId
        seriesTitle = targetDetail.title
        seriesDetail = targetDetail
        episodes = targetDetail.episodes
        degraded = false
        restorePosition = 0
        restorePaused = false
        playbackIntent().putExtra(EXTRA_SERIES, seriesId)
            .putExtra(EXTRA_TITLE, seriesTitle)
            .putExtra(EXTRA_COVER, targetDetail.cover)
        val prevWatched = Store.watched(seriesId)
        feedHadHistory = prevWatched != null && prevWatched.episodeIndex >= 1
        feedHistoryCommitted = !feedMode || feedHadHistory || targetEpIndex >= 1
        paintFavorite()
        playAt(max(0, min(targetEpIndex, episodes!!.size - 1)))
    }

    private fun typeDigit(d: Int) {
        if (jumpBuffer.length >= 4) jumpBuffer = ""
        jumpBuffer = (jumpBuffer + d).replace(Regex("^0+"), "")
        if (jumpBuffer.isEmpty()) {
            clearJump()
            return
        }
        jumpHint.text = "跳至第 $jumpBuffer 集"
        jumpHint.setTextColor(Ui.PRIMARY)
        ui.removeCallbacks(jumpCommit)
        jumpPending = true
        ui.postDelayed(jumpCommit, 1200)
    }

    private fun clearJump() {
        jumpBuffer = ""
        jumpPending = false
        ui.removeCallbacks(jumpCommit)
        if (this::jumpHint.isInitialized) {
            jumpHint.text = "点集数直接播放 · 输入集数快速跳转"
            jumpHint.setTextColor(0x80FFFFFF.toInt())
        }
    }

    private fun jumpTo(play: Boolean) {
        val list = browseEpisodes ?: episodes
        if (jumpBuffer.isEmpty() || list == null) return
        val number = jumpBuffer.toIntOrNull()
        if (number == null) {
            clearJump()
            return
        }
        var target = -1
        for (i in list.indices) if (list[i].index == number) { target = i; break }
        if (target < 0 && number >= 1 && number <= list.size) target = number - 1
        if (target < 0) {
            jumpHint.text = "没有第 $number 集"
            jumpHint.setTextColor(0xFFFF8A80.toInt())
            jumpBuffer = ""
            return
        }
        selectEpisodePage(target / 100)
        episodeGrid.requestFocus()
        episodeGrid.setSelection(target % 100)
        refreshEpisodeCells()
        if (play) {
            jumpBuffer = ""
            if (seriesId != null && seriesId == browseSeriesId) {
                if (target == index) closeEpisodes()
                else {
                    restorePosition = 0
                    restorePaused = false
                    playAt(target)
                }
            } else if (browseDetail != null) switchPlayingSeason(browseSeriesId, browseDetail, target)
        } else {
            jumpHint.text = "第 $number 集 · 点击播放"
            jumpBuffer = ""
        }
    }

    private fun showKeypad() {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.hint = "输入集数"
        input.setTextSize(18f)
        input.gravity = Gravity.CENTER
        val dialog = AlertDialog.Builder(this)
            .setTitle("跳转到第几集")
            .setView(input)
            .setPositiveButton("跳转", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val raw = input.text.toString().trim()
                if (raw.isEmpty() || !TextUtils.isDigitsOnly(raw)) {
                    toast("请输入数字集数")
                    return@setOnClickListener
                }
                jumpBuffer = raw.replace(Regex("^0+"), "")
                if (jumpBuffer.isEmpty()) {
                    toast("请输入有效集数")
                    return@setOnClickListener
                }
                dialog.dismiss()
                jumpTo(true)
            }
        }
        dialog.show()
        input.post {
            input.requestFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun closeKeypad() {}

    private fun paintRangeTab(tab: TextView, focus: Boolean, selected: Boolean) {
        playbackTile(tab, focus, selected, 100f)
    }

    private fun selectEpisodePage(page: Int) {
        episodePage = page
        (episodeGrid.adapter as BaseAdapter).notifyDataSetChanged()
        for (n in rangeTabs.indices) {
            val tab = rangeTabs[n]
            paintRangeTab(tab, tab.hasFocus(), n == page)
        }
        refreshEpisodeCells()
    }

    private fun paintEpisode(cell: TextView, position: Int, focus: Boolean) {
        val list = browseEpisodes ?: episodes ?: return
        if (position < 0 || position >= list.size) return
        val sameSeason = seriesId != null && seriesId == browseSeriesId
        val current = sameSeason && position == index
        val episode = list[position]
        val label = episode.index.toString()
        val state = if (current) "播放中" else ""
        val value = SpannableString(label + if (state.isEmpty()) "" else "\n$state")
        if (state.isNotEmpty()) {
            value.setSpan(RelativeSizeSpan(0.65f), label.length + 1, value.length, 0)
        }
        cell.text = value
        cell.contentDescription = "第${episode.index}集" + if (state.isEmpty()) "" else "，$state"
        playbackTile(cell, focus, current, 14f)
        cell.setTextSize(17f)
    }

    private fun refreshEpisodeCells() {
        val list = browseEpisodes ?: episodes ?: return
        if (!this::episodeGrid.isInitialized) return
        for (n in 0 until episodeGrid.childCount) {
            val child = episodeGrid.getChildAt(n)
            if (child !is TextView) continue
            val position = child.tag as? Int ?: continue
            if (position < list.size) {
                paintEpisode(child, position, episodeGrid.hasFocus() && position == episodePage * 100 + episodeGrid.selectedItemPosition)
            }
        }
    }

    private fun closeEpisodes() = closeEpisodes(false, true)

    private fun closeEpisodes(immediate: Boolean, restore: Boolean) {
        if (!isEpisodeOpen()) return
        val generation = ++episodeOverlayGen
        browseSeasonRequest++
        stopSeasonSkeletonAnimator()
        if (keypad != null) {
            episodeSheet.removeView(keypad)
            keypad = null
        }
        clearJump()
        if (!immediate) {
            episodeSheet.animate().cancel()
            val sheet = episodeSheet
            sheet.animate().translationY(sheet.height.toFloat()).alpha(0f).setDuration(150)
                .withEndAction {
                    if (generation != episodeOverlayGen) return@withEndAction
                    episodeOverlay.visibility = View.GONE
                    if (restore) restoreChrome(episodeChromeBefore, episodeButton)
                }.start()
        } else {
            episodeSheet.animate().cancel()
            episodeOverlay.visibility = View.GONE
            if (restore) restoreChrome(episodeChromeBefore, episodeButton)
        }
    }

    private fun focusedView(): View? {
        val focus = super.getCurrentFocus()
        return focus ?: window.decorView.findFocus()
    }

    private fun controlFocused(): Boolean {
        val focused = focusedView()
        return focused === centerToggle || (focused != null && controls.contains(focused))
    }

    private fun canSwipe(): Boolean {
        if (overlayOpen()) return false
        if (feedMasked) return false
        if (isEmbeddedPlaybackHost() && !embeddedActive) return false
        return true
    }

    private fun swipeVertical(up: Boolean) {
        if (feedMode) {
            if (up) feedShow(feedIndex + 1, 1) else feedShow(feedIndex - 1, -1)
        } else {
            slideEpisodeSwitch(if (up) index + 1 else index - 1, if (up) 1 else -1)
        }
    }

    private fun slideEpisodeSwitch(target: Int, dir: Int) {
        if (episodes == null || target < 0 || target >= episodes!!.size) {
            pendingSlideDir = 0
            toast(if (target < 0) "已经是第一集" else "已经是最后一集")
            return
        }
        pendingSlideDir = dir
        restorePosition = 0
        restorePaused = false
        playAt(target, false)
    }

    private fun initGesture() {
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (!canSwipe() || e1 == null || e2 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (abs(dy) > abs(dx) * 1.3f && abs(dy) > dp(60)) {
                    swipeVertical(dy < 0)
                    flingHandled = true
                    return true
                }
                return false
            }
        })
    }

    private fun overTimeline(event: MotionEvent): Boolean {
        if (!this::timeline.isInitialized || timeline.visibility != View.VISIBLE) return false
        val location = IntArray(2)
        timeline.getLocationOnScreen(location)
        val x = event.rawX
        val y = event.rawY
        return x >= location[0] - dp(12) && x <= location[0] + timeline.width + dp(12) &&
            y >= location[1] - dp(18) && y <= location[1] + timeline.height + dp(18)
    }

    private fun canScrub(): Boolean {
        if (!canSwipe() || !prepared || player == null) return false
        return try {
            player!!.duration > 2000
        } catch (ignored: IllegalStateException) {
            false
        }
    }

    private fun scrubWidthPx(): Float {
        val metrics = resources.displayMetrics
        val density = if (metrics.density <= 0) 1f else metrics.density
        return max(240f * density, min(900f * density, metrics.widthPixels.toFloat()))
    }

    private fun beginScrub() {
        try {
            val duration = player!!.duration
            if (duration <= 0) {
                dragAxis = DRAG_NONE
                return
            }
            scrubDurationMs = duration
            scrubStartPos = max(0, player!!.currentPosition)
            scrubTargetMs = max(0, min(duration, scrubStartPos))
            ui.removeCallbacks(commitSeek)
            scrubbing = true
            if (!feedMode) showChrome()
            centerToggle.animate().cancel()
            centerToggle.visibility = View.GONE
            paintScrub(scrubTargetMs)
            scrubPill.animate().cancel()
            scrubPill.alpha = 1f
            scrubPill.visibility = View.VISIBLE
            scrubPill.bringToFront()
        } catch (ignored: IllegalStateException) {
            dragAxis = DRAG_NONE
        }
    }

    private fun updateScrub(dx: Float) {
        if (!scrubbing) return
        val spanMs = min(scrubDurationMs, 90000).toDouble()
        val target = (scrubStartPos + (dx / scrubWidthPx()) * spanMs).roundToInt().toLong()
        scrubTargetMs = max(0L, min(scrubDurationMs.toLong(), target)).toInt()
        paintScrub(scrubTargetMs)
    }

    private fun paintScrub(target: Int) {
        seekPreview = max(0, min(max(0, scrubDurationMs - 300), target))
        timeline.progress = (target * 1000L / max(1, scrubDurationMs)).toInt()
        timeline.setActive(true)
        scrubNow.text = formatTime(target)
        scrubTotal.text = " / ${formatTime(scrubDurationMs)}"
        setTimes(target, scrubDurationMs)
    }

    private fun endScrub(commit: Boolean) {
        if (!scrubbing) return
        scrubbing = false
        scrubPill.animate().cancel()
        scrubPill.alpha = 1f
        scrubPill.visibility = View.GONE
        centerToggle.animate().cancel()
        centerToggle.alpha = 1f
        centerToggle.visibility = if (chromeVisible && !loadingRequested) View.VISIBLE else View.GONE
        if (commit && seekPreview >= 0) {
            ui.removeCallbacks(commitSeek)
            commitPendingSeek()
        } else {
            seekPreview = -1
            timeline.setActive(false)
            try {
                timeline.progress = (max(0, player!!.currentPosition) * 1000L / max(1, scrubDurationMs)).toInt()
            } catch (ignored: IllegalStateException) {
            }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            flingHandled = false
            dragAxis = DRAG_NONE
            scrubbing = false
            swipeStartX = event.x
            swipeStartY = event.y
        }
        val onTimeline = overTimeline(event)
        if (action == MotionEvent.ACTION_MOVE && dragAxis == DRAG_NONE && !onTimeline && canSwipe()) {
            val dx = event.x - swipeStartX
            val dy = event.y - swipeStartY
            if (abs(dx) > dp(14) || abs(dy) > dp(14)) {
                if (abs(dx) > abs(dy) * 1.3f) {
                    if (canScrub()) {
                        dragAxis = DRAG_SCRUB
                        beginScrub()
                    }
                } else if (abs(dy) > abs(dx) * 1.3f) dragAxis = DRAG_VERTICAL
            }
        }
        if (dragAxis == DRAG_SCRUB) {
            if (action == MotionEvent.ACTION_MOVE) {
                updateScrub(event.x - swipeStartX)
                return true
            }
            if (action == MotionEvent.ACTION_UP) {
                endScrub(true)
                dragAxis = DRAG_NONE
                return true
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                endScrub(false)
                dragAxis = DRAG_NONE
                return true
            }
        }
        if (gestureDetector != null && canSwipe() && !onTimeline) {
            gestureDetector!!.onTouchEvent(event)
            if (flingHandled && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
                flingHandled = false
                dragAxis = DRAG_NONE
                return true
            }
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) dragAxis = DRAG_NONE
        if (feedMode && !feedMasked && (!isEmbeddedPlaybackHost() || embeddedActive) && action == MotionEvent.ACTION_DOWN) showFeedInfo()
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isEmbeddedPlaybackHost()) return super.dispatchKeyEvent(event)
        return playbackKey(event) || super.dispatchKeyEvent(event)
    }

    protected fun playbackKey(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) handleBack()
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val key = event.keyCode
        if (errorVisible()) return false
        if (feedMode) {
            val handled = feedKey(event, key)
            if (handled != null) return handled
        }
        if (upNextVisible() && !chromeVisible &&
            (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER)
        ) {
            if (event.repeatCount == 0) nextEpisode()
            return true
        }
        if (chromeVisible) scheduleHide()
        if (key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_DPAD_DOWN) lastEpisodeTapKey = KeyEvent.KEYCODE_UNKNOWN
        if (isEpisodeOpen()) {
            if (key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_MENU) {
                closeEpisodes()
                return true
            }
            val digit = if (key in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) key - KeyEvent.KEYCODE_0
            else if (key in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9) key - KeyEvent.KEYCODE_NUMPAD_0 else -1
            if (digit >= 0 && keypad == null) {
                typeDigit(digit)
                return true
            }
            if ((key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER) &&
                keypad == null && jumpPending
            ) {
                ui.removeCallbacks(jumpCommit)
                jumpPending = false
                jumpTo(true)
                return true
            }
            return false
        }
        if (key == KeyEvent.KEYCODE_MENU) {
            revealControls()
            return true
        }
        if (key == KeyEvent.KEYCODE_MEDIA_NEXT) {
            if (event.repeatCount == 0) nextEpisode()
            return true
        }
        if (key == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            playAt(index - 1)
            return true
        }
        if (key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            togglePause()
            return true
        }
        if (key == KeyEvent.KEYCODE_MEDIA_PLAY) {
            if (paused || ended) togglePause()
            return true
        }
        if (key == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            if (!paused) togglePause()
            return true
        }
        if (key == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || key == KeyEvent.KEYCODE_MEDIA_REWIND) {
            seekBy(if (key == KeyEvent.KEYCODE_MEDIA_REWIND) -10000 else 10000)
            return true
        }
        if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (chromeVisible && controlFocused() && focusedView() !== centerToggle && event.repeatCount == 0) {
                scheduleHide()
                return moveControlFocus(if (key == KeyEvent.KEYCODE_DPAD_LEFT) View.FOCUS_LEFT else View.FOCUS_RIGHT)
            }
            val step = if (event.repeatCount > 8) 30000 else 10000
            seekBy(if (key == KeyEvent.KEYCODE_DPAD_LEFT) -step else step)
            return true
        }
        if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (event.repeatCount > 0) return true
            val now = SystemClock.elapsedRealtime()
            if (lastEpisodeTapKey == key && now - lastEpisodeTapAt <= 320) {
                lastEpisodeTapKey = KeyEvent.KEYCODE_UNKNOWN
                if (key == KeyEvent.KEYCODE_DPAD_UP) playAt(index - 1) else nextEpisode()
                return true
            }
            lastEpisodeTapKey = KeyEvent.KEYCODE_UNKNOWN
            if (!chromeVisible) {
                lastEpisodeTapKey = key
                lastEpisodeTapAt = now
                revealControls()
                return true
            }
            val current = focusedView()
            if (current === centerToggle) {
                if (key == KeyEvent.KEYCODE_DPAD_DOWN) playButton.requestFocus()
            } else if (current === timeline) centerToggle.requestFocus()
            else if (controls.contains(current)) {
                if (feedLayer != null) {
                    val next = FocusFinder.getInstance().findNextFocus(deck, current, if (key == KeyEvent.KEYCODE_DPAD_UP) View.FOCUS_UP else View.FOCUS_DOWN)
                    if (next != null && (controls.contains(next) || next === timeline)) next.requestFocus()
                    else if (key == KeyEvent.KEYCODE_DPAD_UP) centerToggle.requestFocus()
                } else if (key == KeyEvent.KEYCODE_DPAD_UP) centerToggle.requestFocus()
            } else centerToggle.requestFocus()
            scheduleHide()
            return true
        }
        if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
            if (focusedView() === timeline) {
                if (event.repeatCount == 0) togglePause()
                return true
            }
            if (!chromeVisible || focusedView() === root) {
                if (event.repeatCount == 0) revealControls()
                return true
            }
        }
        return false
    }

    private fun moveControlFocus(direction: Int): Boolean {
        val current = focusedView()
        if (current === centerToggle) return true
        if (isEmbeddedPlaybackHost() && !feedFullscreen && direction == View.FOCUS_LEFT &&
            (current === previousButton || current === episodeButton)
        ) {
            exitEmbeddedToNavigation()
            return true
        }
        val next = FocusFinder.getInstance().findNextFocus(deck, current, direction)
        if (next != null && controls.contains(next)) next.requestFocus(direction)
        else if (direction == View.FOCUS_LEFT && isEmbeddedPlaybackHost() && !feedFullscreen) exitEmbeddedToNavigation()
        return true
    }

    private fun handleBack() {
        if ((feedMode || feedReturn) && !overlayOpen()) {
            if (isEmbeddedPlaybackHost()) {
                exitEmbeddedToNavigation()
                return
            }
            if (chromeVisible) {
                hideChrome()
                return
            }
            focusPlaybackNavigation()
            return
        }
        if (errorVisible()) {
            exitPlayback()
            return
        }
        if (upNextVisible() && !chromeVisible) {
            upNextCancelled = true
            hideUpNext()
            discardQueuedEpisode()
            notice("本集播完后不再自动连播")
            return
        }
        if (commentsDialog != null && commentsDialog!!.isShowing) {
            CommentsDialog.back(commentsDialog!!)
            return
        }
        if (settingsDialog != null && settingsDialog!!.isShowing) {
            settingsDialog!!.dismiss()
            return
        }
        if (isEpisodeOpen()) {
            if (keypad != null) {
                closeKeypad()
                return
            }
            if (jumpBuffer.isNotEmpty()) {
                clearJump()
                return
            }
            closeEpisodes()
            return
        }
        if (!chromeVisible) {
            revealControls()
            return
        }
        exitPlayback()
    }

    override fun onBackPressed() = handleBack()

    private fun setLoading(show: Boolean, message: String?) {
        PlaybackControl.loading(show)
        if (message != null) loadingText.text = message
        if (show && !loadingRequested) loadingStartedAt = SystemClock.elapsedRealtime()
        loadingRequested = show
        ui.removeCallbacks(delayedLoading)
        ui.removeCallbacks(loadingTick)
        if (!show) loading.visibility = View.GONE
        else if (failed || loading.visibility == View.VISIBLE) delayedLoading.run()
        else if (foreground) ui.postDelayed(delayedLoading, max(0, 1000 - (SystemClock.elapsedRealtime() - loadingStartedAt)))
        centerToggle.animate().cancel()
        centerToggle.visibility = if (!show && chromeVisible) View.VISIBLE else View.INVISIBLE
        if (!show && chromeVisible && !feedMasked) {
            centerToggle.alpha = 1f
            if (!controlFocused()) centerToggle.requestFocus()
        }
    }

    private fun updateLoadingMeter() {
        val source = stream ?: pendingStream
        val now = SystemClock.elapsedRealtime()
        val bytes = if (source == null) openingReceivedBytes else source.receivedBytes()
        if (source !== measuredSource) {
            measuredSource = source
            measuredAt = now
            measuredBytes = bytes
        }
        val elapsed = now - measuredAt
        val rate = if (elapsed > 0) max(0, bytes - measuredBytes) * 1000 / elapsed else 0
        loadingProgress.isIndeterminate = bufferedPercent <= 0
        if (bufferedPercent > 0) loadingProgress.progress = bufferedPercent
        var detail = if (bufferedPercent > 0) "缓冲 $bufferedPercent%" else ""
        if (source != null || bytes > 0) {
            detail += (if (detail.isEmpty()) "" else " · ") + "已接收 ${byteSize(bytes)} · ${byteSize(rate)}/s"
        }
        if (detail.isEmpty()) detail = if (failed) "点击重试" else if (prepared) "正在解码首帧" else "正在获取播放信息"
        loadingDetail.text = detail
        if (elapsed >= 500) {
            measuredAt = now
            measuredBytes = bytes
        }
    }

    private fun buildOverlays() {
        episodeCard = Ui.column(this)
        episodeCard.gravity = Gravity.CENTER
        episodeCard.visibility = View.GONE
        episodeCardNumber = text("", 44f, 0xFFFFFFFF.toInt(), true)
        episodeCardNumber.gravity = Gravity.CENTER
        episodeCardNumber.fontFeatureSettings = "tnum"
        episodeCardSeries = text("", 17f, 0x99FFFFFF.toInt(), false)
        episodeCardSeries.gravity = Gravity.CENTER
        episodeCardSeries.maxLines = 1
        episodeCardSeries.ellipsize = TextUtils.TruncateAt.END
        episodeCardSeries.maxWidth = dp(560)
        episodeCard.addView(episodeCardNumber, Ui.lp(-2, -2))
        val seriesLp = Ui.lp(-2, -2)
        seriesLp.topMargin = dp(10)
        episodeCard.addView(episodeCardSeries, seriesLp)
        root.addView(episodeCard, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        upNext = Ui.column(this)
        upNext.visibility = View.GONE
        upNext.setBackground(Ui.round(this, 0xE61C1C1F.toInt(), 20f))
        Ui.padding(upNext, 22f, 18f, 22f, 18f)
        val eyebrow = text("即将播放", 13f, 0x99FFFFFF.toInt(), false)
        upNext.addView(eyebrow, Ui.lp(-2, -2))
        upNextTitle = text("", 20f, 0xFFFFFFFF.toInt(), true)
        val utl = Ui.lp(-2, -2)
        utl.topMargin = dp(4)
        upNext.addView(upNextTitle, utl)
        val track = FrameLayout(this)
        track.setBackground(Ui.round(this, 0x33FFFFFF, 2f))
        upNextFill = View(this)
        upNextFill.setBackground(Ui.round(this, 0xFFFFFFFF.toInt(), 2f))
        upNextFill.pivotX = 0f
        track.addView(upNextFill, FrameLayout.LayoutParams(-1, -1))
        val tl = Ui.lp(dp(220), dp(4))
        tl.topMargin = dp(14)
        upNext.addView(track, tl)
        val hint = text("点击立即播放 · 点 × 取消连播", 12f, 0x80FFFFFF.toInt(), false)
        val hl = Ui.lp(-2, -2)
        hl.topMargin = dp(10)
        upNext.addView(hint, hl)
        val upLp = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.RIGHT)
        upLp.rightMargin = dp(16)
        upLp.bottomMargin = dp(16)
        root.addView(upNext, upLp)

        errorPanel = FrameLayout(this)
        errorPanel.visibility = View.GONE
        errorPanel.setBackgroundColor(0xE6000000.toInt())
        errorPanel.isClickable = true
        val box = Ui.column(this)
        box.gravity = Gravity.CENTER_HORIZONTAL
        val badge = FrameLayout(this)
        badge.setBackground(Ui.round(this, 0x1FFFFFFF, 48f))
        errorIcon = IconView(this, IconView.ALERT, 44)
        errorIcon.setColor(0xFFFFFFFF.toInt())
        badge.addView(errorIcon, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
        box.addView(badge, Ui.lp(dp(96), dp(96)))
        errorTitle = text("", 30f, 0xFFFFFFFF.toInt(), true)
        errorTitle.gravity = Gravity.CENTER
        val etl = Ui.lp(-2, -2)
        etl.topMargin = dp(26)
        box.addView(errorTitle, etl)
        errorMessage = text("", 17f, 0xB3FFFFFF.toInt(), false)
        errorMessage.gravity = Gravity.CENTER
        errorMessage.maxWidth = dp(600)
        errorMessage.setLineSpacing(dp(4).toFloat(), 1f)
        val eml = Ui.lp(-2, -2)
        eml.topMargin = dp(12)
        box.addView(errorMessage, eml)
        errorActions = Ui.row(this)
        errorActions.gravity = Gravity.CENTER
        errorActions.clipChildren = false
        errorActions.clipToPadding = false
        val eal = Ui.lp(-2, -2)
        eal.topMargin = dp(34)
        box.addView(errorActions, eal)
        errorCode = text("", 13f, 0x66FFFFFF, false)
        errorCode.gravity = Gravity.CENTER
        errorCode.fontFeatureSettings = "tnum"
        val ecl = Ui.lp(-2, -2)
        ecl.topMargin = dp(26)
        box.addView(errorCode, ecl)
        errorPanel.addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        root.addView(errorPanel, FrameLayout.LayoutParams(-1, -1))

        noticeView = text("", 16f, 0xFFFFFFFF.toInt(), false)
        noticeView.gravity = Gravity.CENTER
        noticeView.visibility = View.GONE
        noticeView.setBackground(Ui.round(this, 0xEB1C1C1F.toInt(), 24f))
        Ui.padding(noticeView, 24f, 13f, 24f, 13f)
        noticeView.maxWidth = dp(720)
        val nl = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        nl.topMargin = dp(16)
        root.addView(noticeView, nl)
    }

    private fun notice(message: String) = notice(message, 2400)

    private fun notice(message: String, showMs: Long) {
        if (!destroyed) {
            ui.removeCallbacks(noticeHide)
            noticeView.animate().cancel()
            noticeView.text = message
            if (noticeView.visibility != View.VISIBLE) {
                noticeView.alpha = 0f
                noticeView.translationY = -dp(8).toFloat()
                noticeView.visibility = View.VISIBLE
            }
            noticeView.animate().alpha(1f).translationY(0f).setDuration(200).start()
            ui.postDelayed(noticeHide, showMs)
        }
    }

    private fun isPlayingNow(): Boolean = prepared && player != null && firstFrame && !paused && !ended && !failed

    private fun restPanelVisible(): Boolean = restSeconds != null && restSeconds!!.visibility == View.VISIBLE

    private fun pauseForCare() {
        if (isPlayingNow()) togglePause()
        savePlaybackPosition()
        LibrarySync.flushProgress()
        showChromeForCare()
    }

    private fun showChromeForCare() {
        try {
            showChrome()
        } catch (ignored: RuntimeException) {
        }
    }

    private fun enforceRest() {
        if (restEnforced) return
        restEnforced = true
        savePlaybackPosition()
        LibrarySync.flushProgress()
        try {
            if (prepared && player != null && player!!.isPlaying) player!!.pause()
        } catch (ignored: IllegalStateException) {
        }
        paused = true
        RestMode.enforce(this)
    }

    private fun showRestCountdown(leftMs: Long) {
        val seconds = (leftMs + 999) / 1000
        if (restStage == 0) {
            restStage = 1
            notice("${RestMode.warnLabel(RestMode.warnSeconds())}后进入强制休息", 4000)
        }
        if (restSeconds == null) {
            val parent = noticeView.parent as ViewGroup
            restSeconds = text("", 30f, 0xFFFFFFFF.toInt(), true)
            restSeconds!!.gravity = Gravity.CENTER
            restSeconds!!.fontFeatureSettings = "tnum"
            restSeconds!!.setShadowLayer(dp(5).toFloat(), 0f, dp(1).toFloat(), 0xCC000000.toInt())
            val lp = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START)
            lp.topMargin = dp(12)
            lp.leftMargin = dp(16)
            parent.addView(restSeconds, lp)
        }
        restSeconds!!.text = seconds.toString()
        restSeconds!!.visibility = View.VISIBLE
        restSeconds!!.bringToFront()
    }

    private fun hideRestSeconds() {
        restSeconds?.visibility = View.GONE
    }

    private fun hideRestCountdown() {
        hideRestSeconds()
        restStage = 0
    }

    private fun showClock(time: String) {
        if (clockBadge == null) {
            val parent = noticeView.parent as ViewGroup
            clockBadge = text("", 22f, 0xFFFFFFFF.toInt(), true)
            clockBadge!!.gravity = Gravity.CENTER
            clockBadge!!.setShadowLayer(dp(5).toFloat(), 0f, dp(1).toFloat(), 0xCC000000.toInt())
            val lp = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
            lp.topMargin = dp(12)
            lp.rightMargin = dp(16)
            parent.addView(clockBadge, lp)
        }
        ui.removeCallbacks(clockHide)
        clockBadge!!.animate().cancel()
        clockBadge!!.text = time
        clockBadge!!.visibility = View.VISIBLE
        clockBadge!!.alpha = 0f
        clockBadge!!.animate().alpha(1f).setDuration(240).start()
        clockBadge!!.bringToFront()
        clockShownAt = SystemClock.uptimeMillis()
        ui.postDelayed(clockHide, 20000)
    }

    private fun showEpisodeCard(number: Int) {
        episodeCardNumber.text = "第 $number 集"
        episodeCardSeries.text = seriesTitle ?: ""
        episodeCard.animate().cancel()
        episodeCard.alpha = 0f
        episodeCard.scaleX = 0.96f
        episodeCard.scaleY = 0.96f
        episodeCard.visibility = View.VISIBLE
        episodeCard.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
            .setInterpolator(DecelerateInterpolator()).start()
        val meter = loading.getChildAt(0)
        meter?.translationY = dp(96).toFloat()
    }

    private fun hideEpisodeCard() {
        if (episodeCard.visibility != View.VISIBLE) return
        episodeCard.animate().cancel()
        episodeCard.animate().alpha(0f).setDuration(260).withEndAction {
            episodeCard.visibility = View.GONE
            val meter = loading.getChildAt(0)
            meter?.translationY = 0f
        }.start()
    }

    private fun upNextVisible(): Boolean = this::upNext.isInitialized && upNext.visibility == View.VISIBLE

    private fun updateUpNext(position: Int, duration: Int) {
        val eligible = App.prefs().getBoolean("autoplay_next", true) && !upNextCancelled && !degraded && episodes != null &&
            index + 1 < episodes!!.size && firstFrame && !failed && !ended && duration > 20000 && !isEpisodeOpen()
        val remaining = duration - position
        if (!eligible || remaining > UP_NEXT_MS || remaining < 0) {
            if (upNextVisible()) hideUpNext()
            return
        }
        if (!upNextVisible()) {
            upNextTitle.text = "第 ${episodes!![index + 1].index} 集"
            upNext.alpha = 0f
            upNext.translationX = dp(24).toFloat()
            upNext.visibility = View.VISIBLE
            upNext.animate().alpha(1f).translationX(0f).setDuration(240)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        upNextFill.scaleX = max(0f, min(1f, 1f - remaining / UP_NEXT_MS.toFloat()))
        val lift = if (chromeVisible && deck.height > 0) -(deck.height - dp(30)).toFloat() else 0f
        if (upNext.translationY != lift) upNext.animate().translationY(lift).setDuration(180).start()
    }

    private fun hideUpNext() {
        if (!upNextVisible()) return
        upNext.animate().cancel()
        upNext.animate().alpha(0f).translationX(dp(24).toFloat()).setDuration(180).withEndAction {
            upNext.visibility = View.GONE
        }.start()
    }

    private fun errorVisible(): Boolean = this::errorPanel.isInitialized && errorPanel.visibility == View.VISIBLE

    private fun showError(seq: Int, error: PlaybackError) {
        if (seq != sequence || isFinishing || destroyed) return
        if (feedMode && feedIndex >= 0 && feedIndex + 1 < feedList.size &&
            error.kind != PlaybackError.Kind.OFFLINE && error.kind != PlaybackError.Kind.NETWORK && feedErrors++ < 2
        ) {
            notice("无法播放，已换下一部")
            feedShow(feedIndex + 1, 1)
            return
        }
        waitingForNetwork = false
        profileRefreshInFlight = false
        errorPosition = restartPosition()
        failed = true
        shownError = error
        releasePlayer()
        pendingSlideDir = 0
        cancelSlideTransition()
        clearOutgoingFrame()
        hideIncomingMask(true)
        hideSwitchCover(true)
        hideEpisodeCard()
        hideUpNext()
        closeEpisodes()
        chromeVisible = false
        ui.removeCallbacks(hideTask)
        top.visibility = View.INVISIBLE
        deck.visibility = View.INVISIBLE
        setLoading(false, null)
        centerToggle.visibility = View.INVISIBLE
        PlaybackDiagnostics.event("error_shown", "${error.kind} ${error.detail}")
        PlaybackControl.error(error.title(), error.message())

        val offline = error.kind == PlaybackError.Kind.OFFLINE
        errorIcon.setType(
            if (offline || error.kind == PlaybackError.Kind.NETWORK) IconView.WIFI_OFF else IconView.ALERT
        )
        errorTitle.text = error.title()
        errorMessage.text = error.message()
        val code = buildString {
            append(if (offline) "正在等待网络恢复 · " else "")
            append("错误码 ")
            append(error.code)
            if (episodes != null && index < episodes!!.size) append(" · 第 ").append(episodes!![index].index).append(" 集")
            if (activeGear != null && error.kind == PlaybackError.Kind.DECODE) append(" · ").append(activeGear!!.shortSide()).append("P")
        }
        errorCode.text = code
        errorActions.removeAllViews()
        errorAction("重试", IconView.REFRESH) { retryFromError(error.retryWithSameDecoder()) }
        errorAction("返回", IconView.BACK, this::exitPlayback)
        errorPanel.animate().cancel()
        errorPanel.alpha = 0f
        errorPanel.visibility = View.VISIBLE
        errorPanel.bringToFront()
        noticeView.bringToFront()
        if (feedMasked && feedMask != null) feedMask!!.bringToFront()
        errorPanel.animate().alpha(1f).setDuration(220).start()
        val first = errorActions.getChildAt(0)
        if (first != null && !feedMasked && (!isEmbeddedPlaybackHost() || embeddedActive)) {
            first.requestFocus()
            ui.post {
                if (errorVisible() && !feedMasked && !errorPanel.hasFocus()) first.requestFocus()
            }
        }
        ui.removeCallbacks(waitForNetwork)
    }

    private fun errorAction(label: String, icon: Int, action: Runnable) {
        val button = Ui.action(this, label, icon, errorActions.childCount == 0)
        playbackButtonState(button, false)
        Ui.padding(button, 22f, 0f, 24f, 0f)
        button.setTextSize(16f)
        button.setOnClickListener { action.run() }
        button.setOnFocusChangeListener { _, focus ->
            playbackButtonState(button, focus)
            Ui.icon(button, icon, button.currentTextColor, 20)
        }
        Ui.icon(button, icon, button.currentTextColor, 20)
        val lp = Ui.lp(-2, dp(52))
        if (errorActions.childCount > 0) lp.leftMargin = dp(14)
        errorActions.addView(button, lp)
    }

    private fun hideError() {
        if (!this::errorPanel.isInitialized) return
        ui.removeCallbacks(waitForNetwork)
        waitingForNetwork = false
        val wasVisible = errorVisible()
        shownError = null
        failed = false
        if (wasVisible) {
            errorPanel.animate().cancel()
            errorPanel.visibility = View.GONE
            PlaybackControl.error("", "")
        }
    }

    private fun retryFromError(sameDecoder: Boolean) {
        val position = errorPosition
        hideError()
        if (episodes != null && index >= 0 && index < episodes!!.size) refreshPlaySource(episodes!![index].vid)
        restorePosition = position
        restorePaused = false
        keepRate = true
        retainRung = sameDecoder
        networkRetries = 0
        switchMessage = "正在重新加载…"
        playAt(index)
    }

    private fun lowerQualityFromError() {
        val current = activeGear?.shortSide() ?: 720
        playbackCeiling = PlaybackRecoveryPolicy.nextLowerQuality(current)
        if (playbackCeiling <= 0) return
        notice("已切换到 ${playbackCeiling}P")
        retryFromError(true)
    }

    private fun releasePlayer() {
        startMonitor?.let { ui.removeCallbacks(it) }
        startMonitor = null
        discardQueuedEpisode()
        stream?.close()
        stream = null
        prepared = false
        appliedSpeed = 1f
        ui.removeCallbacks(tick)
        val currentPlayer = player
        if (currentPlayer != null) {
            try {
                currentPlayer.reset()
                currentPlayer.release()
            } catch (ignored: RuntimeException) {
            }
            player = null
            PlaybackDiagnostics.event("player_release", "live=${CompatMediaPlayer.liveCount()}")
        }
    }

    private fun beginEpisodeSwitch() {
        val currentPlayer = player
        if (reusePlayer && currentPlayer is CompatMediaPlayer && !currentPlayer.isReleased()) {
            if (startMonitor != null) {
                startMonitor?.let { ui.removeCallbacks(it) }
                startMonitor = null
            }
            discardQueuedEpisode()
            ui.removeCallbacks(tick)
            prepared = false
            appliedSpeed = 1f
        } else {
            reusePlayer = false
            releasePlayer()
        }
    }

    private fun resumeAfterSurfaceReady() {
        if (!resumeAfterPause || !foreground || !surfaceReady || commentsOpen || ended || failed) return
        paused = false
        restorePaused = false
        if (prepared && player != null) {
            try {
                player!!.start()
                monitorStart(sequence, player!!)
            } catch (error: IllegalStateException) {
                PlaybackDiagnostics.event("surface_resume_failed", error.javaClass.simpleName)
            }
        }
        resumeAfterPause = false
        refreshPauseState()
        scheduleHide()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        PlaybackDiagnostics.event("surface_created", "player=${player != null}")
        if (pendingFile != null || pendingStream != null) attachPending()
        else if (player != null) {
            try {
                player!!.setDisplay(holder)
            } catch (ignored: IllegalStateException) {
            }
        }
        resumeAfterSurfaceReady()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        attachPending()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        PlaybackDiagnostics.event("surface_destroyed", "player=${player != null}")
        val currentPlayer = player
        if (currentPlayer != null) {
            val shouldResume = foreground && !paused && !commentsOpen && !ended && !failed
            if (shouldResume) {
                resumeAfterPause = true
                try {
                    currentPlayer.pause()
                    PlaybackDiagnostics.event("surface_lost_paused", "positionMs=${if (prepared) currentPlayer.currentPosition else -1}")
                } catch (error: RuntimeException) {
                    PlaybackDiagnostics.event("surface_lost_pause_failed", error.javaClass.simpleName)
                }
            }
            try {
                currentPlayer.setDisplay(null)
            } catch (ignored: IllegalStateException) {
            }
        }
    }

    override fun onResume() {
        super.onResume()
        PlaybackDiagnostics.event("lifecycle_resume", "player=${player != null} prepared=$prepared")
        if (this::root.isInitialized && (!isEmbeddedPlaybackHost() || embeddedActive)) {
            PlaybackControl.attach(this)
            resumePlayback()
        }
    }

    private fun resumePlayback() {
        if (RestMode.enforce(this)) return
        foreground = true
        ui.removeCallbacks(careTick)
        ui.post(careTick)
        if (loadingRequested) {
            ui.removeCallbacks(delayedLoading)
            ui.postDelayed(delayedLoading, if (failed) 0 else max(0, 1000 - (SystemClock.elapsedRealtime() - loadingStartedAt)))
        }
        if (this::loading.isInitialized && loading.visibility == View.VISIBLE) {
            ui.removeCallbacks(loadingTick)
            ui.post(loadingTick)
        }
        if (releasedForBackground) {
            releasedForBackground = false
            if (!failed && !destroyed && episodes != null && episodes!!.isNotEmpty()) {
                paused = backgroundWasPaused
                PlaybackDiagnostics.event("player_reinit_background", "positionMs=$backgroundResumePosition paused=$backgroundWasPaused")
                restartEpisode(backgroundResumePosition, null, 0)
                return
            }
        }
        resumeAfterSurfaceReady()
    }

    override fun onPause() {
        if (this::root.isInitialized) pausePlayback()
        super.onPause()
    }

    private fun pausePlayback() {
        if (!foreground) return
        ui.removeCallbacks(careTick)
        savePlaybackPosition()
        LibrarySync.flushProgress()
        foreground = false
        bufferingStartedAt = 0
        lastTickAdvanceAt = 0
        ui.removeCallbacks(delayedLoading)
        ui.removeCallbacks(loadingTick)
        PlaybackDiagnostics.event(
            "lifecycle_pause",
            "player=${player != null} prepared=$prepared live=${CompatMediaPlayer.liveCount()}"
        )
        resumeAfterPause = !paused && !ended && !failed && !commentsOpen
        val currentPlayer = player
        if (currentPlayer != null && !destroyed && !failed && !isEmbeddedPlaybackHost()) {
            backgroundWasPaused = paused || !prepared
            backgroundResumePosition = restartPosition()
            releasedForBackground = true
            releasePlayer()
            prepared = false
            firstFrame = false
            paused = backgroundWasPaused
            PlaybackDiagnostics.event("player_released_background", "positionMs=$backgroundResumePosition paused=$backgroundWasPaused")
            return
        }
        if (prepared && currentPlayer != null) {
            try {
                if (currentPlayer.isPlaying) {
                    currentPlayer.pause()
                    paused = true
                    refreshPauseState()
                }
            } catch (ignored: IllegalStateException) {
            }
        }
    }

    fun releaseForExternalPlayback() {
        if (destroyed || failed || player == null) {
            releasedForBackground = false
            return
        }
        savePlaybackPosition()
        backgroundWasPaused = paused || !prepared
        backgroundResumePosition = restartPosition()
        releasedForBackground = true
        releasePlayer()
        prepared = false
        firstFrame = false
        paused = backgroundWasPaused
        PlaybackDiagnostics.event(
            "player_released_external",
            "positionMs=$backgroundResumePosition embedded=${isEmbeddedPlaybackHost()}"
        )
    }

    override fun onDestroy() {
        PlaybackDiagnostics.event("playback_destroy", "embedded=${isEmbeddedPlaybackHost()}")
        Session.unlisten(sessionWatcher)
        savePlaybackPosition()
        LibrarySync.flushProgress()
        PlaybackControl.detach(this)
        destroyed = true
        sequence++
        pendingFile = null
        preloadTask?.cancel(true)
        feedPreloadTask?.cancel(true)
        closeAllWarmed()
        settingsDialog?.dismiss()
        commentsDialog?.dismiss()
        pendingStream?.close()
        pendingStream = null
        if (this::incomingMask.isInitialized) {
            cancelSlideTransition()
            clearOutgoingFrame()
            hideIncomingMask(true)
        }
        preload.shutdownNow()
        ui.removeCallbacksAndMessages(null)
        releasePlayer()
        super.onDestroy()
    }

    private fun toast(message: String) = notice(message)

    private fun clearOutgoingFrame() {
        if (this::outgoingFrame.isInitialized) {
            outgoingFrame.visibility = View.GONE
            outgoingFrame.translationY = 0f
        }
        if (this::outgoingImage.isInitialized) outgoingImage.setImageDrawable(null)
        outgoingBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        outgoingBitmap = null
    }

    private fun hideIncomingMask(immediate: Boolean) {
        if (!this::incomingMask.isInitialized || incomingMask.visibility != View.VISIBLE) return
        incomingMask.animate().cancel()
        if (immediate) {
            incomingMask.visibility = View.GONE
            incomingMask.alpha = 1f
            incomingMask.translationY = 0f
        } else {
            incomingMask.animate().alpha(0f).setDuration(90).withEndAction {
                incomingMask.visibility = View.GONE
                incomingMask.alpha = 1f
                incomingMask.translationY = 0f
            }.start()
        }
    }

    private fun cancelSlideTransition() {
        switchAnimator?.cancel()
        switchAnimator = null
        if (this::surface.isInitialized) surface.translationY = 0f
        if (this::incomingMask.isInitialized) incomingMask.translationY = 0f
        if (this::switchCover.isInitialized) switchCover.translationY = 0f
    }

    private fun startSlideTransition(incoming: View, dir: Int) {
        if (dir == 0 || !this::root.isInitialized || root.height <= 0) {
            clearOutgoingFrame()
            return
        }
        cancelSlideTransition()
        val height = root.height
        val hasOutgoing = this::outgoingFrame.isInitialized && outgoingFrame.visibility == View.VISIBLE
        val moveMask = incoming === surface && this::incomingMask.isInitialized && incomingMask.visibility == View.VISIBLE
        incoming.translationY = if (dir > 0) height.toFloat() else -height.toFloat()
        if (moveMask) incomingMask.translationY = if (dir > 0) height.toFloat() else -height.toFloat()
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 260
        animator.interpolator = DecelerateInterpolator(1.6f)
        animator.addUpdateListener { animation ->
            val fraction = animation.animatedValue as Float
            val translation = (if (dir > 0) height else -height) * (1f - fraction)
            incoming.translationY = translation
            if (moveMask) incomingMask.translationY = translation
            if (hasOutgoing) outgoingFrame.translationY = translation - (if (dir > 0) height else -height)
        }
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (switchAnimator === animation) switchAnimator = null
                incoming.translationY = 0f
                if (moveMask) incomingMask.translationY = 0f
                if (hasOutgoing) clearOutgoingFrame()
            }

            override fun onAnimationCancel(animation: Animator) {
                if (switchAnimator === animation) switchAnimator = null
            }
        })
        switchAnimator = animator
        animator.start()
    }

    private fun startFeedSwipe(dir: Int) {
        if (dir == 0 || !this::root.isInitialized || root.height <= 0 || !this::switchCover.isInitialized) return
        switchAnimator?.cancel()
        switchAnimator = null
        val height = root.height
        val hasOutgoing = this::outgoingFrame.isInitialized && outgoingFrame.visibility == View.VISIBLE
        val old: View = if (hasOutgoing) outgoingFrame else surface
        old.translationY = 0f
        switchCover.translationY = if (dir > 0) height.toFloat() else -height.toFloat()
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 260
        animator.interpolator = DecelerateInterpolator(1.6f)
        animator.addUpdateListener { animation ->
            val fraction = animation.animatedValue as Float
            old.translationY = (if (dir > 0) -height else height) * fraction
            switchCover.translationY = (if (dir > 0) height else -height) * (1f - fraction)
        }
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (switchAnimator === animation) switchAnimator = null
                old.translationY = 0f
                switchCover.translationY = 0f
                if (hasOutgoing) clearOutgoingFrame()
            }

            override fun onAnimationCancel(animation: Animator) {
                if (switchAnimator === animation) switchAnimator = null
            }
        })
        switchAnimator = animator
        animator.start()
    }

    private fun showSwitchCover(cover: String?) {
        if (!this::switchCover.isInitialized) return
        ui.removeCallbacks(delayedSwitchCover)
        pendingSwitchCover = cover
        if (!cover.isNullOrEmpty()) ImageLoader.preload(cover, 1080)
        if (switchCover.visibility == View.VISIBLE) {
            switchCover.animate().cancel()
            switchCover.translationY = 0f
            switchCover.alpha = 1f
            if (!cover.isNullOrEmpty()) ImageLoader.load(cover, switchCover, 1080, 1080)
            else switchCover.setImageDrawable(null)
            return
        }
        ui.postDelayed(delayedSwitchCover, SWITCH_COVER_DELAY_MS)
    }

    private fun hideSwitchCover(immediate: Boolean) {
        ui.removeCallbacks(delayedSwitchCover)
        pendingSwitchCover = null
        if (!this::switchCover.isInitialized || switchCover.visibility != View.VISIBLE) return
        switchCover.animate().cancel()
        if (immediate) {
            switchCover.visibility = View.GONE
            switchCover.alpha = 1f
        } else {
            switchCover.animate().alpha(0f).setDuration(220).withEndAction {
                switchCover.visibility = View.GONE
            }.start()
        }
    }

    protected open fun onPlaybackFullscreenChanged(fullscreen: Boolean) {}
    protected open fun focusPlaybackNavigation() {}
    protected fun feedIsFullscreen(): Boolean = feedFullscreen
    protected fun isFeedMasked(): Boolean = feedMasked

    private fun setFeedMask(masked: Boolean) {
        if (!isEmbeddedPlaybackHost() || feedMask == null) return
        feedMasked = masked
        val mask = feedMask!!
        if (masked) {
            hideChrome()
            root.isFocusable = false
            root.isFocusableInTouchMode = false
            root.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            mask.animate().cancel()
            mask.alpha = 1f
            mask.visibility = View.VISIBLE
            mask.bringToFront()
        } else {
            root.isFocusable = true
            root.isFocusableInTouchMode = true
            root.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            mask.animate().cancel()
            mask.visibility = View.GONE
        }
    }

    private fun exitEmbeddedToNavigation() {
        setFeedMask(true)
        hideChrome()
        if (feedFullscreen) setFeedFullscreen(false)
        focusPlaybackNavigation()
    }

    private fun setFeedFullscreen(fullscreen: Boolean) {
        if (fullscreen) setFeedMask(false)
        feedFullscreen = fullscreen
        onPlaybackFullscreenChanged(fullscreen)
        if (!feedMasked) {
            root.requestFocus()
            root.post { if (activeGear != null) fitVideoSize(activeGear!!.width, activeGear!!.height) }
            showFeedInfo()
        } else {
            root.post { if (activeGear != null) fitVideoSize(activeGear!!.width, activeGear!!.height) }
        }
    }

    protected fun embeddedFeedView(): View {
        if (!this::root.isInitialized) initializePlayback(Intent().putExtra(EXTRA_FEED, true), true)
        return root
    }

    protected fun showEmbeddedPlayback() {
        embeddedActive = true
        PlaybackDiagnostics.event("feed_show", "player=${player != null} live=${CompatMediaPlayer.liveCount()}")
        PlaybackControl.attach(this)
        setFeedMask(true)
        resumePlayback()
    }

    protected fun hideEmbeddedPlayback() {
        if (feedFullscreen) setFeedFullscreen(false)
        embeddedActive = false
        PlaybackDiagnostics.event("feed_hide", "player=${player != null} live=${CompatMediaPlayer.liveCount()}")
        pausePlayback()
        setFeedMask(true)
        pendingSlideDir = 0
        cancelSlideTransition()
        clearOutgoingFrame()
        hideIncomingMask(true)
        hideSwitchCover(true)
        PlaybackControl.detach(this)
        ui.removeCallbacks(hideFeedInfo)
        ui.removeCallbacks(hideTask)
        settingsDialog?.dismiss()
        commentsDialog?.dismiss()
        closeEpisodes()
    }

    protected fun focusEmbeddedPlayback() {
        if (!this::root.isInitialized) return
        setFeedMask(false)
        if (feedFullscreen) setFeedFullscreen(false)
        if (errorVisible()) {
            val first = errorActions.getChildAt(0)
            if (first != null) {
                first.requestFocus()
                return
            }
        }
        root.requestFocus()
        showFeedInfo()
    }

    protected fun embeddedPlaybackBack(): Boolean {
        if (!this::root.isInitialized || !embeddedActive) return false
        handleBack()
        return true
    }

    private fun exitPlayback() {
        if (isEmbeddedPlaybackHost()) exitEmbeddedToNavigation() else finish()
    }

    private fun buildFeedUi() {
        feedLayer = FrameLayout(this)
        time.visibility = View.GONE

        val channelScroll = HorizontalScrollView(this)
        channelScroll.isHorizontalScrollBarEnabled = false
        feedChannelRow = Ui.row(this)
        feedChannelRow.gravity = Gravity.CENTER
        channelScroll.addView(feedChannelRow, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        val channelLp = FrameLayout.LayoutParams(-2, dp(42), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        channelLp.topMargin = dp(38)
        feedLayer!!.addView(channelScroll, channelLp)

        val rail = Ui.column(this)
        rail.gravity = Gravity.CENTER_HORIZONTAL
        rail.addView(feedRailButton("追剧", IconView.STAR, this::toggleFavorite))
        rail.addView(feedRailButton("评论", IconView.COMMENT) { showComments(true) })
        rail.addView(feedRailButton("更多", IconView.MORE, this::openPlaybackSettings))
        val railLp = FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.BOTTOM)
        railLp.rightMargin = dp(10)
        railLp.bottomMargin = dp(98)
        feedLayer!!.addView(rail, railLp)

        val info = Ui.column(this)
        feedInfo = info
        feedTitle = text("", 17f, 0xFFFFFFFF.toInt(), true)
        feedTitle.maxLines = 1
        feedTitle.ellipsize = TextUtils.TruncateAt.END
        feedTitle.includeFontPadding = false
        feedTitle.setShadowLayer(dp(6).toFloat(), 0f, dp(1).toFloat(), 0x80000000.toInt())
        info.addView(feedTitle, Ui.lp(-1, -2))
        feedIntro = text("", 12f, 0xD2FFFFFF.toInt(), false)
        feedIntro.includeFontPadding = false
        feedIntro.maxLines = 2
        feedIntro.ellipsize = TextUtils.TruncateAt.END
        feedIntro.setLineSpacing(dp(3).toFloat(), 1f)
        feedIntro.setShadowLayer(dp(5).toFloat(), 0f, dp(1).toFloat(), 0x80000000.toInt())
        val introLp = Ui.lp(-1, -2)
        introLp.topMargin = dp(5)
        info.addView(feedIntro, introLp)
        feedFullButton = text("看完整版", 13f, 0xFFFFFFFF.toInt(), true)
        feedFullButton.setBackground(Ui.roundStroke(this, 0x2EFFFFFF, 14f, 0x47FFFFFF, 1f))
        feedFullButton.gravity = Gravity.CENTER_VERTICAL
        feedFullButton.setPadding(dp(14), dp(9), dp(14), dp(9))
        val playIcon = IconDrawable(IconView.PLAY, Ui.PRIMARY)
        val playPx = dp(14)
        playIcon.setBounds(0, 0, playPx, playPx)
        val arrowIcon = IconDrawable(IconView.CHEVRON_RIGHT, 0xB3FFFFFF.toInt())
        val arrowPx = dp(14)
        arrowIcon.setBounds(0, 0, arrowPx, arrowPx)
        feedFullButton.setCompoundDrawables(playIcon, null, arrowIcon, null)
        feedFullButton.compoundDrawablePadding = dp(7)
        feedFullButton.setOnClickListener { openEpisodes() }
        val fullLp = Ui.lp(-1, -2)
        fullLp.topMargin = dp(10)
        info.addView(feedFullButton, fullLp)
        val detailsLp = Ui.lp(-1, -2)
        detailsLp.bottomMargin = dp(8)
        var index = 0
        for (i in 0 until deck.childCount) if (deck.getChildAt(i) === feedTitle) index = i + 1
        deck.addView(info, min(index, deck.childCount), detailsLp)
        root.addView(feedLayer!!, root.indexOfChild(danmaku) + 1, FrameLayout.LayoutParams(-1, -1))
        timeline.setEdgeToEdge(true)
        root.addView(timeline, root.indexOfChild(deck) + 1, FrameLayout.LayoutParams(-1, dp(3), Gravity.BOTTOM))
        feedCoverShape(true)
        if (isEmbeddedPlaybackHost()) {
            feedMask = FrameLayout(this)
            feedMask!!.setBackgroundColor(0x99000000.toInt())
            feedMask!!.isClickable = true
            feedMask!!.isFocusable = false
            feedMask!!.isFocusableInTouchMode = false
            feedMask!!.setOnClickListener { focusEmbeddedPlayback() }
            val prompt = Ui.column(this)
            prompt.gravity = Gravity.CENTER_HORIZONTAL
            val badge = FrameLayout(this)
            badge.setBackground(Ui.roundStroke(this, 0x2EFFFFFF, 18f, 0x55FFFFFF, 1f))
            val discover = IconView(this, IconView.DISCOVER, 28)
            discover.setColor(0xFFFFFFFF.toInt())
            badge.addView(discover, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
            prompt.addView(badge, Ui.lp(dp(60), dp(60)))
            val enter = text("正在播放 · 点击进入刷剧", 18f, 0xFFFFFFFF.toInt(), true)
            enter.setShadowLayer(dp(6).toFloat(), 0f, dp(1).toFloat(), 0x80000000.toInt())
            val enterLp = Ui.lp(-2, -2)
            enterLp.topMargin = dp(16)
            prompt.addView(enter, enterLp)
            val sub = text("点击画面显示控制 · 返回回到菜单", 13f, 0xCCFFFFFF.toInt(), false)
            val subLp = Ui.lp(-2, -2)
            subLp.topMargin = dp(6)
            prompt.addView(sub, subLp)
            feedMask!!.addView(prompt, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            feedMask!!.visibility = View.GONE
            root.addView(feedMask!!, FrameLayout.LayoutParams(-1, -1))
            setFeedMask(true)
        } else {
            root.requestFocus()
            showFeedInfo()
        }
    }

    private fun feedRailButton(label: String, icon: Int, action: Runnable): TextView {
        val button = text(label, 10f, 0xFFFFFFFF.toInt(), false)
        button.gravity = Gravity.CENTER
        button.minWidth = dp(46)
        button.setShadowLayer(dp(6).toFloat(), 0f, dp(1).toFloat(), 0x80000000.toInt())
        val drawable = IconDrawable(icon, 0xFFFFFFFF.toInt())
        val px = dp(23)
        drawable.setBounds(0, 0, px, px)
        button.setCompoundDrawables(null, drawable, null, null)
        button.compoundDrawablePadding = dp(3)
        button.setOnClickListener { action.run(); scheduleHide() }
        return button
    }

    private fun buildFeedChannelTabs(channels: List<Array<String>>) {
        if (!this::feedChannelRow.isInitialized) return
        feedChannelRow.removeAllViews()
        for (pair in channels) {
            val id = pair[0]
            val label = pair[1]
            val tab = Ui.column(this)
            tab.gravity = Gravity.CENTER_HORIZONTAL
            tab.tag = id
            tab.setPadding(dp(11), dp(4), dp(11), dp(4))
            val tv = text(label, 14f, 0xB3FFFFFF.toInt(), false)
            tv.gravity = Gravity.CENTER
            tv.includeFontPadding = false
            tv.setShadowLayer(dp(8).toFloat(), 0f, dp(1).toFloat(), 0x8A000000.toInt())
            tab.addView(tv, Ui.lp(-2, -2))
            val bar = View(this)
            bar.setBackground(Ui.round(this, 0xFFFFFFFF.toInt(), 2f))
            val barLp = LinearLayout.LayoutParams(dp(16), dp(3))
            barLp.topMargin = dp(3)
            tab.addView(bar, barLp)
            tab.setOnClickListener {
                val next = it.tag as String
                if (next == feedChannelId) return@setOnClickListener
                feedChannelId = next
                paintFeedChannelTabs()
                feedCursor = 0
                feedList.clear()
                feedSeen.clear()
                feedIndex = -1
                feedWant = -1
                feedMore = true
                feedLoading = false
                loadFeed()
            }
            feedChannelRow.addView(tab, Ui.lp(-2, -2))
        }
        paintFeedChannelTabs()
    }

    private fun paintFeedChannelTabs() {
        if (!this::feedChannelRow.isInitialized) return
        for (i in 0 until feedChannelRow.childCount) {
            val tab = feedChannelRow.getChildAt(i) as LinearLayout
            if (tab.childCount < 2) continue
            val tv = tab.getChildAt(0) as TextView
            val bar = tab.getChildAt(1)
            val on = feedChannelId == tab.tag
            tv.setTextSize(if (on) 15.5f else 14.5f)
            tv.setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xA6FFFFFF.toInt())
            tv.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            bar.visibility = if (on) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun feedCoverShape(feed: Boolean) {
        if (!this::switchCover.isInitialized) return
        val lp = switchCover.layoutParams as FrameLayout.LayoutParams
        lp.width = -1
        lp.height = -1
        lp.gravity = Gravity.CENTER
        switchCover.layoutParams = lp
        switchCover.scaleType = if (feed) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
    }

    private fun paintFeedActions() {}

    private fun loadFeed() {
        if (feedLoading || !feedMore) return
        feedLoading = true
        val offset = feedCursor
        val first = feedList.isEmpty()
        if (first) setLoading(true, "正在准备刷剧…")
        if (!feedChannelsBuilt) {
            feedChannelsBuilt = true
            App.io().execute {
                val channels = Browse.feedChannels()
                ui.post { if (!destroyed && feedMode) buildFeedChannelTabs(channels) }
            }
        }
        App.io().execute {
            var page: Browse.Result? = null
            var failure: Exception? = null
            try {
                page = Browse.forYou(feedChannelId, offset, first)
            } catch (error: Exception) {
                failure = error
            }
            val result = page
            val error = failure
            ui.post {
                if (destroyed) return@post
                feedLoading = false
                if (result == null) {
                    if (feedList.isEmpty()) {
                        showError(
                            sequence,
                            PlaybackError.of(
                                if (PlaybackError.online(this)) PlaybackError.Kind.SERIES else PlaybackError.Kind.OFFLINE,
                                error
                            )
                        )
                    } else if (feedWant >= 0) {
                        feedWant = -1
                        notice("推荐加载失败")
                    }
                    return@post
                }
                val before = feedList.size
                val addedIds = ArrayList<String>()
                for (item in result.items) {
                    val itemId = item.seriesId
                    if (itemId != null && feedSeen.add(itemId)) {
                        feedList.add(item)
                        if (!first || feedList.size > 1) addedIds.add(itemId)
                    }
                }
                feedCursor = result.next
                feedMore = result.more && feedList.size > before
                if (addedIds.isNotEmpty()) App.io().execute { Repo.prefetch(addedIds) }
                if (feedIndex < 0 && feedList.isNotEmpty()) feedShow(0, 0)
                else if (feedWant >= 0) {
                    val want = feedWant
                    val dir = feedWantDir
                    feedWant = -1
                    if (want < feedList.size) feedShow(want, dir) else notice("没有更多了")
                } else refreshFeedInfo()
                if (feedIndex >= 0) {
                    if (feedIndex + 1 < feedList.size) ImageLoader.preload(feedList[feedIndex + 1].cover, 1080)
                    if (feedIndex + 2 < feedList.size) ImageLoader.preload(feedList[feedIndex + 2].cover, 1080)
                    if (prepared && !ended && foreground && !paused && !buffering) warmFeedNext(sequence, feedIndex)
                }
            }
        }
    }

    private fun feedShow(target: Int, dir: Int) {
        if (!feedMode) return
        if (dir != 0) hideChrome()
        if (target < 0) {
            notice("已经是第一部")
            return
        }
        if (target >= feedList.size) {
            if (!feedMore && !feedLoading) {
                notice("没有更多了")
                return
            }
            feedWant = target
            feedWantDir = dir
            loadFeed()
            return
        }
        feedIndex = target
        feedSwitchedAt = SystemClock.elapsedRealtime()
        if (feedList.size - target < 5) loadFeed()
        val next = feedList[target]
        if (target + 1 < feedList.size) ImageLoader.preload(feedList[target + 1].cover, 1080)
        if (target + 2 < feedList.size) ImageLoader.preload(feedList[target + 2].cover, 1080)
        if (target - 1 >= 0) ImageLoader.preload(feedList[target - 1].cover, 1080)
        val nextIntent = Intent(this, PlayerActivity::class.java)
        nextIntent.putExtra(EXTRA_SERIES, next.seriesId)
            .putExtra(EXTRA_TITLE, next.title)
            .putExtra(EXTRA_COVER, next.cover)
            .putExtra(EXTRA_INDEX, 0)
        val seen = Store.watched(next.seriesId)
        if (seen != null) {
            nextIntent.putExtra(EXTRA_INDEX, seen.episodeIndex).putExtra("position_ms", seen.positionMs.toInt())
            if (!seen.vid.isNullOrEmpty()) nextIntent.putExtra(EXTRA_VID, seen.vid).putExtra(EXTRA_EPISODE_NO, seen.lastEpisode)
        }
        val token = ++feedSwitchToken
        cancelSlideTransition()
        val canCopy = dir != 0 && android.os.Build.VERSION.SDK_INT >= 24 && firstFrame && surfaceReady &&
            surface.width > 0 && surface.height > 0 &&
            (switchCover.visibility != View.VISIBLE)
        if (canCopy) {
            val width = surface.width
            val height = surface.height
            Api24.copySurface(surface, ui) { bitmap ->
                if (destroyed || token != feedSwitchToken) {
                    bitmap?.recycle()
                    return@copySurface
                }
                if (bitmap != null) {
                    outgoingBitmap?.let {
                        if (!it.isRecycled) it.recycle()
                    }
                    outgoingBitmap = bitmap
                    outgoingImage.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER)
                    outgoingImage.setImageBitmap(bitmap)
                    outgoingFrame.translationY = 0f
                    outgoingFrame.visibility = View.VISIBLE
                }
                beginFeedPlayback(nextIntent, next.cover, dir)
            }
        } else {
            if (dir == 0 || switchCover.visibility != View.VISIBLE) clearOutgoingFrame()
            beginFeedPlayback(nextIntent, next.cover, dir)
        }
    }

    private fun beginFeedPlayback(intent: Intent, cover: String?, dir: Int) {
        pendingSlideDir = dir
        if (dir != 0) {
            ui.removeCallbacks(delayedSwitchCover)
            pendingSwitchCover = cover
            if (!cover.isNullOrEmpty()) {
                ImageLoader.preload(cover, 1080)
                ImageLoader.load(cover, switchCover, 1080, 1080)
            } else switchCover.setImageDrawable(null)
            switchCover.animate().cancel()
            switchCover.alpha = 1f
            switchCover.translationY = 0f
            switchCover.visibility = View.VISIBLE
            startFeedSwipe(dir)
        } else showSwitchCover(cover)
        feedSwitching = true
        changePlaybackIntent(intent)
        feedShownKey = ""
        refreshFeedInfo()
    }

    private fun showFeedInfo() {
        showChrome()
    }

    private fun refreshFeedInfo() {
        if (!feedMode || feedLayer == null) return
        val item = if (feedIndex >= 0 && feedIndex < feedList.size) feedList[feedIndex] else null
        val count = if (episodes != null && !degraded) episodes!!.size else item?.episodeCount ?: 0
        val number = if (episodes != null && index >= 0 && index < episodes!!.size) episodes!![index].index else 0
        val key = "$seriesId#$number#$count#$feedIndex#${feedList.size}#${seriesDetail != null}"
        if (key == feedShownKey) return
        feedShownKey = key
        feedTitle.text = if (!seriesTitle.isNullOrEmpty()) seriesTitle else item?.title ?: ""
        val meta = if (number > 0 && count > 0) "第 $number 集 / 全 $count 集" else if (count > 0) "全 $count 集" else ""
        val parts = ArrayList<String>()
        val heat = item?.playText() ?: ""
        if (heat.isNotEmpty()) parts.add(heat)
        val category = if (item == null || item.category == null) "" else Browse.categoryNames(item.category)
        var tags = 0
        for (tag in category.split(Regex("[,，|/]"))) {
            val trimmed = tag.trim()
            if (trimmed.isNotEmpty() && tags++ < 3) parts.add(trimmed)
        }
        val tagsText = TextUtils.join("  ·  ", parts)
        val intro = if (seriesDetail != null && !seriesDetail!!.intro.isNullOrEmpty()) seriesDetail!!.intro.trim()
        else item?.intro?.trim() ?: ""
        val description = if (intro.isEmpty()) {
            if (meta.isNotEmpty() && tagsText.isNotEmpty()) "$meta  ·  $tagsText"
            else if (meta.isNotEmpty()) meta else tagsText
        } else intro
        feedIntro.text = description
        feedIntro.visibility = if (description.isEmpty()) View.GONE else View.VISIBLE
        feedFullButton.text = if (number > 0 && count > 0) "看完整版 · 第${number}集 / 全${count}集"
        else if (count > 0) "看完整版 · 全${count}集" else "看完整版"
        paintFeedActions()
    }

    private fun feedProgress(position: Int, duration: Int) {}

    private fun feedKey(event: KeyEvent, key: Int): Boolean? {
        if (overlayOpen()) return null
        if (!chromeVisible || focusedView() === root) {
            if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (event.repeatCount > 0 || SystemClock.elapsedRealtime() - feedSwitchedAt < 350) return true
                feedErrors = 0
                feedShow(feedIndex + if (key == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1, if (key == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1)
                return true
            }
        }
        return null
    }

    private fun loadDanmaku(seq: Int, episode: Episode?) {
        if (episode == null || episode.vid == null || episode.vid == bulletVid) return
        bullets.clear()
        bulletsTimed = false
        bulletNext = 0
        bulletLastPosition = 0
        bulletVid = episode.vid
        danmaku.clear()
        if (!DanmakuView.enabled()) return
        val sid = seriesId
        val vid = episode.vid!!
        val durationSec = episode.durationSec
        App.io().execute {
            val found = ArrayList<Bullet>()
            var timed = false
            try {
                val dm = Browse.danmaku(sid, vid, durationSec)
                val array = dm?.optJSONArray("items")
                if (array != null && array.length() > 0) {
                    for (n in 0 until array.length()) {
                        val item = array.optJSONObject(n) ?: continue
                        val text = item.optString("text", "").trim()
                        if (text.isEmpty()) continue
                        val offset = max(0L, item.optLong("offsetMs", -1L)).toInt()
                        val likes = max(0L, item.optLong("likes", 0L))
                        found.add(Bullet(text, offset, likes))
                    }
                    if (found.isNotEmpty()) {
                        found.sortWith(Comparator { a, b -> a.offsetMs.compareTo(b.offsetMs) })
                        timed = true
                    }
                }
            } catch (error: Exception) {
                android.util.Log.w("Danmaku", "native danmaku failed", error)
            }
            if (found.size < 18) {
                try {
                    val cm = Browse.comments(sid, vid, 0)
                    val array = cm?.optJSONArray("comment")
                    if (array != null && array.length() > 0) {
                        val seen = HashSet<String>()
                        for (bullet in found) seen.add(bullet.text.lowercase(Locale.US))
                        val spanMs = max(30000, min(if (durationSec > 0) durationSec * 1000 else 120000, 120000))
                        val extra = ArrayList<Bullet>()
                        for (n in 0 until array.length()) {
                            val row = array.optJSONObject(n)
                            val text = Browse.commentText(row).trim()
                            if (text.length < 2 || text.length > 42) continue
                            if (!seen.add(text.lowercase(Locale.US))) continue
                            val likes = if (row != null) max(0L, row.optLong("digg_count", 0L)) else 0L
                            extra.add(Bullet(text, 0, likes))
                        }
                        val totalExtra = extra.size
                        for (n in 0 until totalExtra) {
                            val offset = ((n + 0.35f) * (spanMs / max(1, totalExtra).toFloat())).roundToInt()
                            val bullet = extra[n]
                            found.add(Bullet(bullet.text, offset, bullet.likes))
                        }
                        if (found.isNotEmpty()) {
                            found.sortWith(Comparator { a, b -> a.offsetMs.compareTo(b.offsetMs) })
                            timed = true
                        }
                    }
                } catch (error: Exception) {
                    android.util.Log.w("Danmaku", "comment pad failed", error)
                }
            }
            val isTimed = timed
            ui.post {
                if (destroyed || vid != bulletVid) return@post
                bullets.clear()
                bullets.addAll(found)
                bulletsTimed = isTimed
                bulletNext = 0
                var position = 0
                if (prepared && player != null) {
                    try {
                        position = if (firstFrame) player!!.currentPosition else startupPosition
                    } catch (ignored: Exception) {
                    }
                }
                bulletLastPosition = position
                if (isTimed) {
                    val target = max(0, position - 2000)
                    while (bulletNext < bullets.size && bullets[bulletNext].offsetMs < target) bulletNext++
                } else if (bullets.isNotEmpty() && lastKnownDuration > 0 && position > 3000) {
                    val spacing = max(900, (lastKnownDuration - 6000) / max(1, bullets.size))
                    bulletNext = max(0, min(bullets.size, (position - 2000) / spacing))
                }
            }
        }
    }

    private fun feedDanmaku(position: Int, duration: Int) {
        if (bullets.isEmpty() || duration <= 0 || !DanmakuView.enabled()) return
        val jumped = position + 3000 < bulletLastPosition || position - bulletLastPosition > 5000
        if (bulletsTimed) {
            if (jumped) {
                bulletNext = 0
                val target = max(0, position - 2000)
                while (bulletNext < bullets.size && bullets[bulletNext].offsetMs < target) bulletNext++
                danmaku.clear()
            }
            bulletLastPosition = position
            while (bulletNext < bullets.size && bullets[bulletNext].offsetMs <= position) {
                val bullet = bullets[bulletNext]
                if (position - bullet.offsetMs < 10000) danmaku.add(bullet.text, bullet.likes, false)
                bulletNext++
            }
            return
        }
        val spacing = max(900, (duration - 6000) / max(1, bullets.size))
        if (jumped) {
            bulletNext = max(0, min(bullets.size, (position - 2000) / spacing))
            danmaku.clear()
        }
        bulletLastPosition = position
        while (bulletNext < bullets.size && 2000 + bulletNext * spacing <= position) {
            val recent = position - (2000 + bulletNext * spacing) < 10000
            if (recent) {
                val bullet = bullets[bulletNext]
                danmaku.add(bullet.text, bullet.likes, false)
            }
            bulletNext++
        }
    }

    private fun openDanmaku() = openDanmaku(0)

    private fun openDanmaku(focus: Int) {
        val prefs = App.prefs()
        val on = DanmakuView.enabled()
        val labels = arrayListOf(
            "弹幕\t" + if (on) "开启" else "关闭",
            "弹幕密度\t" + DanmakuView.DENSITY_LABELS[DanmakuView.densityIndex()],
            "显示区域\t" + DanmakuView.AREA_LABELS[DanmakuView.areaIndex()],
            "滚动速度\t" + DanmakuView.SPEED_LABELS[DanmakuView.speedIndex()],
            "文字大小\t" + DanmakuView.SIZE_LABELS[DanmakuView.sizeIndex()],
            "不透明度\t" + DanmakuView.ALPHAS[DanmakuView.alphaIndex()] + "%"
        )
        options("弹幕设置", labels, -1, focus, ChoiceAction { n ->
            when (n) {
                0 -> options("弹幕开关", listOf("开启", "关闭"), if (on) 0 else 1, ChoiceAction { k ->
                    prefs.edit().putBoolean("dm_on", k == 0).apply()
                    if (k == 0) {
                        bulletVid = null
                        if (episodes != null) loadDanmaku(sequence, episodes!![index])
                    }
                    afterDanmakuChange(0)
                })
                1 -> options("弹幕密度", DanmakuView.DENSITY_LABELS.toList(), DanmakuView.densityIndex(), ChoiceAction { k ->
                    prefs.edit().putInt("dm_density", k).apply()
                    afterDanmakuChange(1)
                })
                2 -> options("显示区域", DanmakuView.AREA_LABELS.toList(), DanmakuView.areaIndex(), ChoiceAction { k ->
                    prefs.edit().putInt("dm_area", k).apply()
                    afterDanmakuChange(2)
                })
                3 -> options("滚动速度", DanmakuView.SPEED_LABELS.toList(), DanmakuView.speedIndex(), ChoiceAction { k ->
                    prefs.edit().putInt("dm_speed", k).apply()
                    afterDanmakuChange(3)
                })
                4 -> options("文字大小", DanmakuView.SIZE_LABELS.toList(), DanmakuView.sizeIndex(), ChoiceAction { k ->
                    prefs.edit().putInt("dm_size", k).apply()
                    afterDanmakuChange(4)
                })
                else -> {
                    val alphas = ArrayList<String>()
                    for (value in DanmakuView.ALPHAS) alphas.add("$value%")
                    options("不透明度", alphas, DanmakuView.alphaIndex(), ChoiceAction { k ->
                        prefs.edit().putInt("dm_alpha", k).apply()
                        afterDanmakuChange(5)
                    })
                }
            }
        })
    }

    fun danmakuSettingsChanged() {
        ui.post {
            if (destroyed) return@post
            danmaku.applySettings()
            if (DanmakuView.enabled()) {
                bulletVid = null
                if (episodes != null && index >= 0 && index < episodes!!.size) loadDanmaku(sequence, episodes!![index])
            }
            danmakuButton.text = if (DanmakuView.enabled()) "弹幕" else "弹幕关"
        }
    }

    private fun afterDanmakuChange(item: Int) {
        danmaku.applySettings()
        danmakuButton.text = if (DanmakuView.enabled()) "弹幕" else "弹幕关"
        openDanmaku(item)
    }

    private fun dp(value: Float): Int = Ui.dp(this, value)
    private fun dp(value: Int): Int = dp(value.toFloat())

    fun remoteSpeedLocked(): Boolean = speedLocked

    fun remoteQualityKey(): String? = if (prepared && activeGear != null) activeGear!!.definition else prefer

    fun remoteQualities(): JSONArray {
        val result = JSONArray()
        val current = episodes
        val at = index
        if (current == null || at < 0 || at >= current.size) return result
        val choices: List<Gear>?
        synchronized(qualityChoices) { choices = qualityChoices[current[at].vid] }
        if (choices == null) return result
        try {
            val sizes = TreeMap<Int, String>()
            for (gear in VideoDecoderSupport.compatible(choices)) {
                if (gear.definition != null && gear.shortSide() > 0 && gear.shortSide() <= effectiveCeiling()) {
                    sizes[gear.shortSide()] = gear.definition!!
                }
            }
            for (entry in sizes.entries) {
                result.put(JSONObject().put("id", entry.value).put("label", "${entry.key}P"))
            }
        } catch (ignored: Exception) {
        }
        return result
    }

    fun remoteSetting(action: String, body: JSONObject) {
        if (action == "autoplay") {
            setAutoNext(body.optBoolean("enabled"))
            return
        }
        if (action == "speedLock") {
            speedLocked = body.optBoolean("enabled")
            App.prefs().edit().putBoolean("speed_lock", speedLocked).putFloat("play_speed", playbackSpeed).apply()
            updateSettingsLabels()
            return
        }
        if (action == "speed") {
            val speed = body.optDouble("speed", 1.0).toFloat()
            var valid = false
            for (rate in floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)) if (speed == rate) valid = true
            if (!valid) throw IllegalArgumentException("不支持的倍速")
            playbackSpeed = speed
            if (speedLocked) App.prefs().edit().putFloat("play_speed", speed).apply()
            applyPlaybackSpeed(false)
            return
        }
        val quality = body.optString("quality")
        val choices = remoteQualities()
        var valid = false
        for (n in 0 until choices.length()) {
            if (quality == choices.optJSONObject(n)?.optString("id")) valid = true
        }
        if (!valid) throw IllegalArgumentException("此清晰度暂不可用")
        if (quality == prefer) return
        restorePosition = 0
        restorePaused = paused
        if (prepared && player != null) restorePosition = player!!.currentPosition
        prefer = quality
        App.prefs().edit().putString("quality", prefer).apply()
        keepRate = true
        playAt(index)
    }

    private fun setAutoNext(enabled: Boolean) {
        App.prefs().edit().putBoolean("autoplay_next", enabled).apply()
        upNextCancelled = !enabled
        if (!enabled) {
            hideUpNext()
            discardQueuedEpisode()
        }
    }

    fun remoteCommand(action: String, position: Int) {
        if (errorVisible() && shownError != null && (action == "retry" || action == "play" || action == "toggle")) {
            retryFromError(shownError!!.retryWithSameDecoder())
            return
        }
        when (action) {
            "retry" -> playAt(index)
            "play" -> if (paused || ended) togglePause()
            "pause" -> if (!paused) togglePause()
            "seek" -> {
                if (!prepared || player == null) throw IllegalStateException("画面准备中")
                seekPreview = max(0, min(max(0, player!!.duration - 300), position))
                commitPendingSeek()
                showChrome()
            }
            "episodes" -> openEpisodes()
            "comments" -> openComments()
            "menu" -> openPlaybackSettings()
            "toggle" -> togglePause()
            "next" -> nextEpisode()
            "previous" -> playAt(index - 1)
            "forward" -> seekBy(10000)
            "rewind" -> seekBy(-10000)
            "back" -> handleBack()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (isEmbeddedPlaybackHost()) return
        changePlaybackIntent(intent)
    }

    private fun changePlaybackIntent(intent: Intent) {
        val fromFeed = feedSwitching
        if (feedSwitching) feedSwitching = false
        else if (feedMode || feedReturn) {
            feedMode = false
            feedReturn = false
            pendingSlideDir = 0
            cancelSlideTransition()
            clearOutgoingFrame()
            hideIncomingMask(true)
            feedCoverShape(false)
            hideSwitchCover(true)
            if (feedLayer != null) feedLayer!!.visibility = View.GONE
        }
        savePlaybackPosition()
        if (isEmbeddedPlaybackHost()) embeddedIntent = intent else setIntent(intent)
        sequence++
        pendingStream?.close()
        pendingStream = null
        pendingFile = null
        commentsDialog?.dismiss()
        commentsDialog = null
        val nextSeries = intent.getStringExtra(EXTRA_SERIES)
        preloadTask?.cancel(true)
        preloadTask = null
        preloadEpisodeVid = null
        if (feedPreloadTask != null && (nextSeries == null || nextSeries != feedPreloadSeriesId)) {
            feedPreloadTask!!.cancel(true)
            feedPreloadTask = null
            feedPreloadSeriesId = null
            feedPreloadVid = null
        }
        settingsDialog?.dismiss()
        closeEpisodes()
        restorePosition = 0
        restorePaused = false
        val currentPlayer = player
        val keepPlayer = fromFeed && !failed && surfaceReady &&
            currentPlayer is CompatMediaPlayer && !currentPlayer.isReleased()
        reuseFeedPlayer = keepPlayer
        if (keepPlayer) {
            try {
                if (currentPlayer!!.isPlaying) currentPlayer!!.pause()
                currentPlayer!!.setVolume(0f, 0f)
            } catch (ignored: IllegalStateException) {
            }
            if (startMonitor != null) {
                startMonitor?.let { ui.removeCallbacks(it) }
                startMonitor = null
            }
            discardQueuedEpisode()
            ui.removeCallbacks(tick)
            prepared = false
            appliedSpeed = 1f
            stream?.close()
            stream = null
        } else releasePlayer()
        episodes = null
        clips.clear()
        seriesId = nextSeries
        seriesTitle = intent.getStringExtra(EXTRA_TITLE)
        feedHadHistory = false
        feedHistoryCommitted = !feedMode
        paintFavorite()
        index = intent.getIntExtra(EXTRA_INDEX, 0)
        pendingResumePosition = intent.getIntExtra("position_ms", 0)
        seriesDetail = null
        degraded = false
        loadSeries()
    }
}
