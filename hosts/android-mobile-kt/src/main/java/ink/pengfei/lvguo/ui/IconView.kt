package ink.pengfei.lvguo.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import kotlin.math.max
import kotlin.math.min

open class IconView(c: Context, type: Int, sizeDp: Int) : View(c) {
    companion object {
        const val HOME = 0
        const val SEARCH = 1
        const val FILTER = 2
        const val USER = 3
        const val PLAY = 4
        const val PLUS = 5
        const val HEART = 6
        const val STAR = 7
        const val BACK = 8
        const val NEXT = 9
        const val HISTORY = 10
        const val SETTING = 11
        const val PAUSE = 12
        const val EPISODES = 13
        const val PREVIOUS = 14
        const val CLOSE = 15
        const val CHECK = 16
        const val DOWNLOAD = 17
        const val PHONE = 18
        const val REFRESH = 19
        const val COMMENT = 20
        const val SPEED = 21
        const val QUALITY = 22
        const val LOCATE = 23
        const val CHEVRON_RIGHT = 24
        const val REWIND = 25
        const val FAST_FORWARD = 26
        const val TRASH = 27
        const val HIDE_CONTROLS = 28
        const val WIFI_OFF = 29
        const val ALERT = 30
        const val DANMAKU = 31
        const val RANK = 32
        const val DISCOVER = 33
        const val LOGOUT = 34
        const val MORE = 35
        const val SLIDERS = 36
        const val APPEARANCE = 37
        const val STORAGE = 38
        const val INFO = 39
        const val PLAY_CIRCLE = 40
        const val LOCK = 41
        const val MOON = 42
        const val SUN = 43
        const val EXPAND = 44
        const val KEYBOARD = 45

        @JvmStatic
        fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00ffffff) or ((alpha and 255) shl 24)

        @JvmStatic
        fun blend(c1: Int, c2: Int, tInput: Float): Int {
            val t = max(0f, min(1f, tInput))
            return Color.argb(
                (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * t).toInt(),
                (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t).toInt(),
                (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t).toInt(),
                (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t).toInt()
            )
        }
    }

    private val icon = IconDrawable(type, Ui.TEXT_2)

    init {
        val size = Ui.dp(c, sizeDp.toFloat())
        layoutParams = LinearLayout.LayoutParams(size, size)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setColor(color: Int) { icon.setColor(color); invalidate() }
    fun setType(type: Int) { icon.setType(type); invalidate() }
    fun setFilled(filled: Boolean) { icon.setFilled(filled); invalidate() }

    override fun onDraw(canvas: Canvas) {
        icon.setBounds(0, 0, width, height)
        icon.draw(canvas)
    }
}
