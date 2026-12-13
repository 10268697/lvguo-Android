package ink.pengfei.lvguo.care

import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.RootActivity
import ink.pengfei.lvguo.ui.Ui
import java.util.Calendar
import java.util.Locale
import java.util.Random
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 强制休息页：背景随当前时段变化（清晨 / 白天 / 黄昏 / 夜晚），不跟随应用主题，
 * 安静、没有任何按钮和内容入口。到了结束时间自动回到首页，不续播。
 * 返回键只是把应用退到后台；再打开应用会被入口拦截重新回到这里。
 */
class RestActivity : Activity() {

    companion object {
        const val EXTRA_AFTER_REST = "after_rest"
        private val TEXT = 0xFFFFFFFF.toInt()
        private val TEXT_2 = 0xCCFFFFFF.toInt()
        private val TEXT_3 = 0xB3FFFFFF.toInt()

        /** 四个时段的配色：渐变上 / 下色、强调色。 */
        private val PALETTE = arrayOf(
            intArrayOf(0xFF0B1022.toInt(), 0xFF05070D.toInt(), 0xFFF4E6BE.toInt()),   // 0 夜晚
            intArrayOf(0xFF2A3560.toInt(), 0xFFC1735F.toInt(), 0xFFFFE2B8.toInt()),   // 1 清晨
            intArrayOf(0xFF1D4F8F.toInt(), 0xFF62A7D8.toInt(), 0xFFFFF0C4.toInt()),   // 2 白天
            intArrayOf(0xFF2B2557.toInt(), 0xFFC95B4B.toInt(), 0xFFFFD8A6.toInt())    // 3 黄昏
        )

        private val TITLES = arrayOf("晚安", "早安", "歇一歇", "傍晚好")
        private val SUBS = arrayOf("明天再继续吧", "先放松一会儿", "让眼睛放松一下", "先休息一会儿")

        /** 当前所处时段：5–8 清晨，8–17 白天，17–20 黄昏，其余夜晚。 */
        fun period(now: Long): Int {
            val h = RestMode.minuteOfDay(now) / 60
            return if (h >= 5 && h < 8) 1 else if (h >= 8 && h < 17) 2 else if (h >= 17 && h < 20) 3 else 0
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private var title: TextView? = null
    private var sub: TextView? = null
    private var countdown: TextView? = null
    private var until: TextView? = null
    private var range: TextView? = null
    private var icon: IconView? = null
    private var glow: View? = null
    private var track: View? = null
    private var fill: View? = null
    private var backdrop: Backdrop? = null
    private var periodShown = -1

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.adaptScreen(this)
        window.setBackgroundDrawable(ColorDrawable(0xFF080B14.toInt()))
        // 手机版：透明沉浸状态栏 + 正常虚拟导航栏（深色底用浅色系统栏图标）
        Ui.applyEdgeToEdge(this, false)

        val root = FrameLayout(this)
        backdrop = Backdrop(this)
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.gravity = Gravity.CENTER_HORIZONTAL

        val badge = FrameLayout(this)
        glow = View(this)
        badge.addView(glow, FrameLayout.LayoutParams(dp(170f), dp(170f), Gravity.CENTER))
        icon = IconView(this, IconView.SUN, 72)
        badge.addView(icon, FrameLayout.LayoutParams(dp(72f), dp(72f), Gravity.CENTER))
        body.addView(badge, LinearLayout.LayoutParams(dp(170f), dp(170f)))

        title = text("", 32f, TEXT, true)
        val tl = lp()
        tl.topMargin = dp(-8f)
        body.addView(title, tl)

        sub = text("", 18f, TEXT_2, false)
        val sbl = lp()
        sbl.topMargin = dp(10f)
        body.addView(sub, sbl)

        countdown = text("", 68f, TEXT, true)
        countdown!!.setFontFeatureSettings("tnum")
        val cl = lp()
        cl.topMargin = dp(24f)
        body.addView(countdown, cl)

        val bar = FrameLayout(this)
        track = View(this)
        track!!.background = pill(0x33FFFFFF.toInt())
        bar.addView(track, FrameLayout.LayoutParams(-1, -1))
        fill = View(this)
        bar.addView(fill, FrameLayout.LayoutParams(0, -1))
        val bl = LinearLayout.LayoutParams(dp(360f), dp(5f))
        bl.topMargin = dp(22f)
        body.addView(bar, bl)

        until = text("", 20f, TEXT_2, false)
        val ul = lp()
        ul.topMargin = dp(22f)
        body.addView(until, ul)

        range = text("", 15f, TEXT_3, false)
        val rl = lp()
        rl.topMargin = dp(10f)
        body.addView(range, rl)

        // 状态栏/导航栏透明后，内容上下留出系统栏空间，避免被盖住
        body.setPadding(body.paddingLeft, Ui.statusBarHeight(this), body.paddingRight, Ui.navBarHeight(this))
        root.addView(body, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        setContentView(root)
    }

    private fun pill(color: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = 1000f
        return g
    }

    override fun onResume() {
        super.onResume()
        Ui.enforceLandscape(this)
        ui.removeCallbacks(check)
        ui.post(check)
    }

    override fun onPause() {
        ui.removeCallbacks(check)
        super.onPause()
    }

    private fun applyPeriod(p: Int) {
        periodShown = p
        val c = PALETTE[p]
        backdrop!!.set(c[0], c[1], p == 0)
        icon!!.setType(if (p == 0) IconView.MOON else IconView.SUN)
        icon!!.setFilled(p == 0)
        icon!!.setColor(c[2])
        countdown!!.setTextColor(c[2])
        title!!.setText(TITLES[p])
        sub!!.setText(SUBS[p])
        val g = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0))
        g.gradientType = GradientDrawable.RADIAL_GRADIENT
        g.setGradientRadius(dp(85f).toFloat())
        g.colors = intArrayOf((c[2] and 0x00FFFFFF) or 0x40000000.toInt(), c[2] and 0x00FFFFFF)
        glow!!.background = g
        fill!!.background = pill(c[2])
    }

    /** 每秒刷新：休息结束就回首页（不续播），否则更新倒计时、进度与时段配色。 */
    private val check = object : Runnable {
        override fun run() {
            if (isFinishing) return
            val now = System.currentTimeMillis()
            if (!RestMode.isResting()) {
                leave()
                return
            }
            val p = period(now)
            if (p != periodShown) applyPeriod(p)
            range!!.text = "休息时段 " + RestMode.windowLabel()
            val end = RestMode.restEndsAt()
            if (end > 0) {
                val left = max(0L, end - now)
                val s = (left + 999) / 1000
                countdown!!.text = String.format(Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                val e = Calendar.getInstance()
                val n = Calendar.getInstance()
                e.timeInMillis = end
                n.timeInMillis = now
                val nextDay = e.get(Calendar.DAY_OF_YEAR) != n.get(Calendar.DAY_OF_YEAR)
                until!!.text = (if (nextDay) "次日 " else "") + RestMode.label(RestMode.minuteOfDay(end)) + " 恢复观看"
                val a = RestMode.startMinute()
                val b = RestMode.endMinute()
                val total = (((b - a) % 1440 + 1440) % 1440) * 60_000L
                val done = if (total <= 0) 0f else max(0f, min(1f, 1f - left.toFloat() / total))
                val fp = fill!!.layoutParams as FrameLayout.LayoutParams
                val w = (dp(360f) * done).roundToInt()
                if (fp.width != w) {
                    fp.width = w
                    fill!!.layoutParams = fp
                }
            }
            ui.postDelayed(this, 1000L)
        }
    }

    private fun leave() {
        val home = Intent(this, RootActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(EXTRA_AFTER_REST, true)
        startActivity(home)
        finish()
        overridePendingTransition(0, 0)
    }

    /** 方向键 / 确定键等都不做任何事；返回键把应用退到后台（再打开仍会回到这里）。 */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            moveTaskToBack(true)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_HOME || keyCode == KeyEvent.KEYCODE_POWER ||
            keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
        ) return super.onKeyDown(keyCode, event)
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        moveTaskToBack(true)
    }

    private fun text(s: String, sp: Float, color: Int, bold: Boolean): TextView {
        val t = TextView(this)
        t.setText(s)
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        t.setTextColor(color)
        t.gravity = Gravity.CENTER
        if (bold) t.typeface = Typeface.defaultFromStyle(Typeface.BOLD)
        return t
    }

    private fun lp(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(-2, -2)

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).roundToInt()

    /** 背景：时段渐变；夜晚额外铺稀疏星点（固定随机种子，不闪）。 */
    private class Backdrop(a: Activity) : View(a) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var top = 0xFF0B1022.toInt()
        private var bottom = 0xFF05070D.toInt()
        private var stars = true

        fun set(top: Int, bottom: Int, stars: Boolean) {
            this.top = top
            this.bottom = bottom
            this.stars = stars
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val w = width
            val h = height
            paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), top, bottom, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null
            if (!stars) return
            val r = Random(20261103L)
            val d = resources.displayMetrics.density
            for (i in 0 until 70) {
                val x = r.nextFloat() * w
                val y = r.nextFloat() * h * 0.85f
                val rad = (0.6f + r.nextFloat() * 1.1f) * d
                paint.color = Color.argb(40 + r.nextInt(90), 230, 235, 255)
                c.drawCircle(x, y, rad, paint)
            }
        }
    }
}
