package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.View.MeasureSpec
import ink.pengfei.lvguo.ui.Ui
import kotlin.math.ceil
import kotlin.math.max

/** Static placeholders: one canvas, no timers, layers or per-card view trees. */
class SkeletonView(
    c: Context,
    private val mode: Int,
    private val columns: Int,
    private val posterHeight: Int,
    private val rows: Int
) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cardWidth = 0
    private var cardGap = 0
    private var leftAligned = false

    companion object {
        const val GRID = 0
        const val INFO = 1
        const val EPISODES = 2
        const val FILTERS = 3
        const val SEASONS = 4
    }

    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Share the real grid geometry so loading never changes the column slots. */
    fun gridGeometry(widthDp: Int, gapPx: Int, left: Boolean): SkeletonView {
        leftAligned = left
        cardWidth = Ui.dp(context, widthDp.toFloat())
        cardGap = gapPx
        return this
    }

    override fun onMeasure(w: Int, h: Int) {
        val height = if (mode == FILTERS) rows * 36 else if (mode == INFO) 100 else if (mode == EPISODES) rows * 64 + 2 else if (mode == SEASONS) 46 else rows * (posterHeight + 48)
        val measuredH = if (mode == GRID && cardWidth > 0) {
            rows * (Ui.dp(context, (posterHeight + 35).toFloat()) + cardGap)
        } else {
            resolveSize(Ui.dp(context, height.toFloat()), h)
        }
        setMeasuredDimension(MeasureSpec.getSize(w), measuredH)
    }

    private fun block(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        paint.color = color
        val r = Ui.dp(context, 6f).toFloat()
        c.drawRoundRect(x, y, x + w, y + h, r, r, paint)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val d = resources.displayMetrics.density
        val width = width.toFloat()
        var gap = 16 * d
        if (mode == FILTERS) {
            for (row in 0 until rows) {
                val y = (row * 36 + 13) * d
                block(c, 0f, y, 54 * d, 8 * d, Ui.SURFACE_2)
                for (col in 0 until 4) block(c, (80 + col * 95) * d, y, 62 * d, 9 * d, Ui.SURFACE_2)
            }
            return
        }
        if (mode == SEASONS) {
            val seasonGap = 10 * d
            val count = max(1, ceil(width / (100 * d)).toInt())
            val cell = (width - seasonGap * (count - 1)) / count
            for (col in 0 until count) block(c, col * (cell + seasonGap), 6 * d, cell, 34 * d, Ui.SKELETON)
            return
        }
        if (mode == INFO) {
            block(c, 0f, 12 * d, width * 0.55f, 12 * d, Ui.SKELETON)
            block(c, 0f, 44 * d, width * 0.94f, 10 * d, Ui.SKELETON)
            block(c, 0f, 66 * d, width * 0.78f, 10 * d, Ui.SKELETON)
            return
        }
        if (cardWidth > 0) gap = cardGap.toFloat()
        val cell = if (cardWidth > 0) cardWidth.toFloat() else (width - gap * (columns - 1)) / columns
        val inset = if (cardWidth > 0) {
            (if (leftAligned) 0f else max(0f, (width - columns * (cell + 4 * d) - (columns - 1) * gap) / 2)) + 2 * d
        } else 0f
        for (row in 0 until rows) for (col in 0 until columns) {
            val x = inset + col * (cell + gap + (if (cardWidth > 0) 4 * d else 0f))
            val y = if (cardWidth > 0) row * ((posterHeight + 35) * d + gap) + 2 * d else row * (posterHeight + 48) * d
            if (mode == EPISODES) {
                block(c, x, row * 64 * d, cell, 52 * d, Ui.SKELETON)
            } else {
                block(c, x, y, cell, posterHeight * d, Ui.SKELETON)
                block(c, x, y + (posterHeight + 10) * d, cell * 0.82f, 11 * d, Ui.SKELETON)
                block(c, x, y + (posterHeight + 28) * d, cell * 0.48f, 7 * d, Ui.SKELETON)
            }
        }
    }
}
