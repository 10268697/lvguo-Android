package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.ui.Ui

/**
 * 页面背后的封面画布：两层交替淡入，焦点停稳后才换图。
 *
 * 封面贴在右上角，向左、向下渐隐进背景色——首页把它当「看板」主视觉（hero 模式，不透明），
 * 其它页面只留一层很淡的氛围色（ambient 模式）。
 */
class CoverBackdrop(context: Context) : FrameLayout(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val layers = arrayOfNulls<Layer>(2)
    private val art = FrameLayout(context)
    private lateinit var leftFade: View
    private lateinit var bottomFade: View
    private lateinit var topFade: View
    private var wanted = ""
    private var shown = ""
    private var generation = 0
    private var front = 0
    private var pending: Runnable? = null
    private var target = 0.2f

    private inner class Layer(context: Context) : ImageView(context) {
        var requestGeneration = 0
        var requestUrl = ""

        init {
            scaleType = ScaleType.CENTER_CROP
            alpha = 0f
            isFocusable = false
        }

        override fun setImageBitmap(bitmap: Bitmap?) {
            if (bitmap == null || bitmap.width < 96 || requestGeneration != generation || requestUrl != wanted) return
            super.setImageBitmap(bitmap)
            val next = if (this === layers[0]) 0 else 1
            if (next == front && requestUrl == shown) return
            for (layer in layers) layer?.animate()?.cancel()
            layers[1 - next]?.animate()?.alpha(0f)?.setDuration(420)?.start()
            animate().alpha(target).setDuration(420).start()
            front = next
            shown = requestUrl
        }
    }

    init {
        isFocusable = false
        clipChildren = true
        art.clipChildren = true
        for (i in 0 until 2) {
            layers[i] = Layer(context)
            art.addView(layers[i], FrameLayout.LayoutParams(-1, -1))
        }
        leftFade = View(context)
        leftFade.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Ui.alpha(Ui.BG, 0xFF), Ui.alpha(Ui.BG, 0xE8), Ui.alpha(Ui.BG, 0x90),
                Ui.alpha(Ui.BG, 0x40), Ui.alpha(Ui.BG, 0x00)
            )
        )
        art.addView(leftFade, FrameLayout.LayoutParams(0, -1, Gravity.LEFT))
        bottomFade = View(context)
        bottomFade.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Ui.alpha(Ui.BG, 0x00), Ui.alpha(Ui.BG, 0xA8), Ui.alpha(Ui.BG, 0xF2), Ui.alpha(Ui.BG, 0xFF))
        )
        art.addView(bottomFade, FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM))
        topFade = View(context)
        topFade.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Ui.alpha(Ui.BG, 0xC0), Ui.alpha(Ui.BG, 0x55), Ui.alpha(Ui.BG, 0x00))
        )
        art.addView(topFade, FrameLayout.LayoutParams(-1, 0, Gravity.TOP))
        addView(art, FrameLayout.LayoutParams(-1, -1, Gravity.TOP or Gravity.RIGHT))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        val aw = (w * 0.70f).toInt()
        val ah = (h * 0.84f).toInt()
        post {
            val a = art.layoutParams as FrameLayout.LayoutParams
            a.width = aw
            a.height = ah
            art.layoutParams = a
            val l = leftFade.layoutParams as FrameLayout.LayoutParams
            l.width = (aw * 0.58f).toInt()
            leftFade.layoutParams = l
            val b = bottomFade.layoutParams as FrameLayout.LayoutParams
            b.height = (ah * 0.62f).toInt()
            bottomFade.layoutParams = b
            val t = topFade.layoutParams as FrameLayout.LayoutParams
            t.height = (ah * 0.30f).toInt()
            topFade.layoutParams = t
        }
    }

    /** hero：首页看板主视觉；否则只做淡淡的氛围底。 */
    fun setHero(hero: Boolean) {
        val next = if (hero) 0.55f else 0.18f
        if (next == target) return
        target = next
        if (shown.isNotEmpty()) {
            layers[front]?.animate()?.cancel()
            layers[front]?.animate()?.alpha(target)?.setDuration(260)?.start()
        }
    }

    fun seed(url: String) { if (wanted.isEmpty()) showCover(url, true) }

    fun showCover(url: String?, immediate: Boolean) {
        if (url.isNullOrEmpty() || url == wanted) return
        wanted = url
        generation++
        pending?.let { handler.removeCallbacks(it) }
        if (url == shown) return
        val version = generation
        val task = Runnable {
            if (version != generation) return@Runnable
            val t = layers[1 - front] ?: return@Runnable
            t.animate().cancel()
            t.alpha = 0f
            t.requestGeneration = version
            t.requestUrl = url
            ImageLoader.load(url, t, 720, 960)
        }
        pending = task
        handler.postDelayed(task, if (immediate) 0L else 300L)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (shown.isNotEmpty()) {
            layers[front]?.alpha = target
            layers[1 - front]?.alpha = 0f
        }
        if (wanted.isNotEmpty() && wanted != shown) {
            val url = wanted
            wanted = ""
            showCover(url, true)
        }
    }

    override fun onDetachedFromWindow() {
        generation++
        pending?.let { handler.removeCallbacks(it) }
        for (layer in layers) layer?.animate()?.cancel()
        super.onDetachedFromWindow()
    }
}
