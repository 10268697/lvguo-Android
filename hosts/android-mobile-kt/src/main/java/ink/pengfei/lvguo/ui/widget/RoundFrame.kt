package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.max

/**
 * 圆角裁切容器：子视图（海报图、渐变、角标）全部裁成圆角。
 *
 * 硬件加速时用 Outline 裁切（抗锯齿、开销低）；部分电视盒子会走软件渲染，
 * Outline 在那种情况下不生效，于是再用 clipPath 兜底，保证任何设备上海报都是圆角。
 */
open class RoundFrame(c: Context, radiusDp: Float) : FrameLayout(c) {
    private val radius = Ui.dp(c, radiusDp).toFloat()
    private val clip = Path()
    private val ring = Path()
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var ringOn = false
    private var ringWidth = 0f

    /** 聚焦环：与圆角裁切严格同心（外轮廓 − 内轮廓），不会出现四角对不齐。 */
    fun setRing(on: Boolean, color: Int, widthDp: Float) {
        ringOn = on
        ringPaint.color = color
        ringWidth = Ui.dp(context, widthDp).toFloat()
        invalidate()
    }

    init {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, radius)
            }
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (canvas.isHardwareAccelerated) {
            super.dispatchDraw(canvas)
            drawRing(canvas)
            return
        }
        val save = canvas.save()
        clip.reset()
        clip.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, Path.Direction.CW)
        canvas.clipPath(clip)
        super.dispatchDraw(canvas)
        drawRing(canvas)
        canvas.restoreToCount(save)
    }

    private fun drawRing(canvas: Canvas) {
        if (!ringOn || ringWidth <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val s = ringWidth
        ring.reset()
        ring.fillType = Path.FillType.EVEN_ODD
        ring.addRoundRect(0f, 0f, w, h, radius, radius, Path.Direction.CW)
        ring.addRoundRect(s, s, w - s, h - s, max(0f, radius - s), max(0f, radius - s), Path.Direction.CW)
        canvas.drawPath(ring, ringPaint)
    }
}
