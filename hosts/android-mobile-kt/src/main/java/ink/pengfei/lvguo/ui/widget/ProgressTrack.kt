package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.max
import kotlin.math.min

/**
 * 播放进度条：两端圆角的轨道 / 缓冲 / 已播放，外加一个小圆点。
 * 系统 SeekBar 的 ClipDrawable 会把已播放段的右端裁成直角，这里全部自己画。
 * 拖动（快进快退预览）时进度条加粗、圆点放大，平时保持纤细。
 */
class ProgressTrack(c: Context) : View(c) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val buffer = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var maxValue = 1000
    private var progressValue = 0
    private var secondaryValue = 0
    private var active = false
    private var edgeToEdge = false

    var max: Int
        get() = maxValue
        set(value) { maxValue = max(1, value); invalidate() }

    var progress: Int
        get() = progressValue
        set(value) { progressValue = max(0, min(maxValue, value)); invalidate() }

    var secondaryProgress: Int
        get() = secondaryValue
        set(value) { secondaryValue = max(0, min(maxValue, value)); invalidate() }

    init {
        track.color = 0x40FFFFFF.toInt()
        buffer.color = 0x4DFFFFFF.toInt()
        fill.color = 0xFFFFFFFF.toInt()
        knob.color = 0xFFFFFFFF.toInt()
        knob.setShadowLayer(Ui.dp(c, 3f).toFloat(), 0f, Ui.dp(c, 1f).toFloat(), 0x66000000.toInt())
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    /** 正在拖动/预览：加粗并放大圆点。 */
    fun setActive(a: Boolean) { if (active != a) { active = a; invalidate() } }

    /** A persistent thin line at the video edge, without inset or a thumb. */
    fun setEdgeToEdge(value: Boolean) {
        edgeToEdge = value
        fill.color = if (value) Ui.PRIMARY else 0xFFFFFFFF.toInt()
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (edgeToEdge) {
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), track)
            c.drawRect(0f, 0f, width.toFloat() * secondaryValue / maxValue.toFloat(), height.toFloat(), buffer)
            c.drawRect(0f, 0f, width.toFloat() * progressValue / maxValue.toFloat(), height.toFloat(), fill)
            return
        }
        val knobR = Ui.dp(context, if (active) 8f else 6f).toFloat()
        val h = Ui.dp(context, if (active) 6f else 4f).toFloat()
        val left = knobR
        val right = width.toFloat() - knobR
        val cy = height / 2f
        val w = max(0f, right - left)
        val rad = h / 2f
        r.set(left, cy - rad, right, cy + rad)
        c.drawRoundRect(r, rad, rad, track)
        val sx = left + w * secondaryValue / maxValue
        if (sx > left) {
            r.set(left, cy - rad, max(sx, left + h), cy + rad)
            c.drawRoundRect(r, rad, rad, buffer)
        }
        val px = left + w * progressValue / maxValue
        if (px > left) {
            r.set(left, cy - rad, max(px, left + h), cy + rad)
            c.drawRoundRect(r, rad, rad, fill)
        }
        c.drawCircle(px, cy, knobR, knob)
    }
}
