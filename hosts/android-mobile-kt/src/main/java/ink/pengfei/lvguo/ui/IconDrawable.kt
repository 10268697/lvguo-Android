package ink.pengfei.lvguo.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 统一的 24 网格图标（重绘版）。
 *
 * 规则：内容落在 3–21 的安全框内；描边 1.8、圆头圆角；
 * 实心图标（播放/暂停/上下集/星）用 CornerPathEffect 做圆角，避免尖角；
 * 每个图标是一条连续的轮廓或几条完整笔画，不再有断开的拼接段。
 */
class IconDrawable(private var type: Int, private var color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val soft = CornerPathEffect(1.6f)
    private val softer = CornerPathEffect(1.1f)
    private var filled = false

    fun setColor(value: Int) { color = value; invalidateSelf() }
    fun setType(value: Int) { type = value; invalidateSelf() }
    fun setFilled(value: Boolean) { filled = value; invalidateSelf() }

    private fun stroke() { paint.style = Paint.Style.STROKE; paint.pathEffect = null }
    private fun fill(round: CornerPathEffect?) { paint.style = Paint.Style.FILL; paint.pathEffect = round }
    private fun flush(c: Canvas) { c.drawPath(path, paint); path.reset() }

    /** 快进快退专用：弧线 + 实心三角箭头（尖端沿转动方向，底边骑在弧线上），小尺寸下也清楚。 */
    private fun arcArrowAt(c: Canvas, cx: Float, cy: Float, r: Float, start: Float, sweep: Float, size: Float) {
        path.addArc(RectF(cx - r, cy - r, cx + r, cy + r), start, sweep)
        flush(c)
        val end = Math.toRadians((start + sweep).toDouble())
        val ex = cx + r * cos(end).toFloat()
        val ey = cy + r * sin(end).toFloat()
        val fwd = end + (if (sweep > 0) PI / 2 else -PI / 2)
        val fx = cos(fwd).toFloat()
        val fy = sin(fwd).toFloat()
        val nx = -fy
        val ny = fx
        path.moveTo(ex + fx * size, ey + fy * size)
        path.lineTo(ex - fx * size * 0.35f + nx * size, ey - fy * size * 0.35f + ny * size)
        path.lineTo(ex - fx * size * 0.35f - nx * size, ey - fy * size * 0.35f - ny * size)
        path.close()
        fill(CornerPathEffect(0.8f)); c.drawPath(path, paint); path.reset(); stroke()
    }

    /** 圆弧 + 顺着弧走向的箭头（刷新、快进快退共用）。 */
    private fun arcArrow(c: Canvas, cx: Float, cy: Float, r: Float, start: Float, sweep: Float) {
        path.addArc(RectF(cx - r, cy - r, cx + r, cy + r), start, sweep)
        val end = Math.toRadians((start + sweep).toDouble())
        val ex = cx + r * cos(end).toFloat()
        val ey = cy + r * sin(end).toFloat()
        val dir = end + (if (sweep > 0) PI / 2 else -PI / 2)
        val wing = 3.6f
        for (off in doubleArrayOf(Math.toRadians(150.0), Math.toRadians(-150.0))) {
            path.moveTo(ex, ey)
            path.lineTo(ex + wing * cos(dir + off).toFloat(), ey + wing * sin(dir + off).toFloat())
        }
        flush(c)
    }

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        val b = bounds
        val size = min(b.width(), b.height()).toFloat()
        canvas.translate(b.left + (b.width() - size) / 2f, b.top + (b.height() - size) / 2f)
        canvas.scale(size / 24f, size / 24f)
        // 视觉居中校正：按实测的墨迹包围框/重心偏移逐个修正（单位：24 网格）
        val off = optical(type)
        canvas.translate(off[0], off[1])
        paint.color = color
        paint.strokeWidth = STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        stroke()
        path.reset()
        when (type) {
            IconView.HOME -> {   // 一笔闭合的房子：斜屋顶 + 圆角墙脚 + 门洞
                path.moveTo(3.5f, 10.4f); path.lineTo(12f, 3.6f); path.lineTo(20.5f, 10.4f)
                path.lineTo(20.5f, 18.6f); path.quadTo(20.5f, 20.5f, 18.6f, 20.5f)
                path.lineTo(14.6f, 20.5f); path.lineTo(14.6f, 15f); path.quadTo(14.6f, 14.2f, 13.8f, 14.2f)
                path.lineTo(10.2f, 14.2f); path.quadTo(9.4f, 14.2f, 9.4f, 15f); path.lineTo(9.4f, 20.5f)
                path.lineTo(5.4f, 20.5f); path.quadTo(3.5f, 20.5f, 3.5f, 18.6f); path.close()
                if (filled) fill(null)
            }
            IconView.SEARCH -> {
                path.addCircle(10.8f, 10.8f, 6.8f, Path.Direction.CW)
                path.moveTo(15.9f, 15.9f); path.lineTo(20.5f, 20.5f)
            }
            IconView.FILTER -> {   // 分类：2×2 圆角方块
                for (r in 0..1) for (col in 0..1)
                    path.addRoundRect(RectF(3.5f + col * 10, 3.5f + r * 10, 10.5f + col * 10, 10.5f + r * 10), 2.2f, 2.2f, Path.Direction.CW)
            }
            IconView.EPISODES -> {  // 选集：列表
                for (r in 0..2) { val y = 6.5f + r * 5.5f; path.moveTo(9f, y); path.lineTo(20.5f, y) }
                flush(canvas); fill(null)
                for (r in 0..2) path.addCircle(4.8f, 6.5f + r * 5.5f, 1.3f, Path.Direction.CW)
            }
            IconView.HISTORY -> {   // 历史：表盘 + 指针
                path.addCircle(12f, 12f, 8.8f, Path.Direction.CW)
                path.moveTo(12f, 7.4f); path.lineTo(12f, 12f); path.lineTo(15.2f, 14f)
            }
            IconView.STAR -> {     // 追剧：圆角五角星
                for (i in 0..9) {
                    val a = -PI / 2 + i * PI / 5
                    val r = if (i % 2 == 0) 9.2f else 4.4f
                    val x = 12f + r * cos(a).toFloat()
                    val y = 12.6f + r * sin(a).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                if (filled) fill(softer) else paint.pathEffect = softer
            }
            IconView.SETTING -> {  // 设置：8 齿圆角齿轮 + 轴孔
                for (k in 0..7) {
                    val a = Math.toRadians((k * 45).toDouble())
                    val pts = arrayOf(
                        floatArrayOf(-17f, 7.1f), floatArrayOf(-10f, 9.6f),
                        floatArrayOf(10f, 9.6f), floatArrayOf(17f, 7.1f)
                    )
                    for (j in 0..3) {
                        val t = a + Math.toRadians(pts[j][0].toDouble())
                        val x = 12f + pts[j][1] * cos(t).toFloat()
                        val y = 12f + pts[j][1] * sin(t).toFloat()
                        if (k == 0 && j == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                }
                path.close(); paint.pathEffect = softer; flush(canvas); stroke()
                path.addCircle(12f, 12f, 3f, Path.Direction.CW)
            }
            IconView.USER -> {
                path.addCircle(12f, 8.2f, 3.9f, Path.Direction.CW)
                path.moveTo(4.6f, 20.4f); path.cubicTo(4.6f, 16.4f, 7.9f, 13.8f, 12f, 13.8f); path.cubicTo(16.1f, 13.8f, 19.4f, 16.4f, 19.4f, 20.4f)
            }
            IconView.PHONE -> {
                path.addRoundRect(RectF(6.4f, 2.8f, 17.6f, 21.2f), 3f, 3f, Path.Direction.CW)
                path.moveTo(10.6f, 18.2f); path.lineTo(13.4f, 18.2f)
            }
            IconView.REFRESH -> {   // 换一批：顺时针箭头圆
                arcArrow(canvas, 12f, 12f, 8.3f, 18f, 300f)
            }
            IconView.COMMENT -> {   // 评论：一笔闭合的圆角气泡
                path.moveTo(7.2f, 4f); path.lineTo(16.8f, 4f); path.quadTo(20.5f, 4f, 20.5f, 7.7f)
                path.lineTo(20.5f, 12.8f); path.quadTo(20.5f, 16.5f, 16.8f, 16.5f)
                path.lineTo(11.2f, 16.5f); path.lineTo(7.2f, 20f); path.lineTo(7.2f, 16.5f)
                path.quadTo(3.5f, 16.5f, 3.5f, 12.8f); path.lineTo(3.5f, 7.7f); path.quadTo(3.5f, 4f, 7.2f, 4f); path.close()
            }
            IconView.PLAY -> {
                path.moveTo(7.5f, 4.6f); path.lineTo(19.6f, 12f); path.lineTo(7.5f, 19.4f); path.close()
                fill(soft)
            }
            IconView.PAUSE -> {
                fill(null)
                path.addRoundRect(RectF(6.4f, 4.8f, 10.1f, 19.2f), 1.6f, 1.6f, Path.Direction.CW)
                path.addRoundRect(RectF(13.9f, 4.8f, 17.6f, 19.2f), 1.6f, 1.6f, Path.Direction.CW)
            }
            IconView.NEXT -> {
                path.moveTo(5.2f, 5.6f); path.lineTo(15.2f, 12f); path.lineTo(5.2f, 18.4f); path.close()
                fill(soft); flush(canvas); fill(null)
                path.addRoundRect(RectF(16.4f, 5.4f, 18.8f, 18.6f), 1.2f, 1.2f, Path.Direction.CW)
            }
            IconView.PREVIOUS -> {
                path.moveTo(18.8f, 5.6f); path.lineTo(8.8f, 12f); path.lineTo(18.8f, 18.4f); path.close()
                fill(soft); flush(canvas); fill(null)
                path.addRoundRect(RectF(5.2f, 5.4f, 7.6f, 18.6f), 1.2f, 1.2f, Path.Direction.CW)
            }
            IconView.REWIND, IconView.FAST_FORWARD -> {  // 快退/快进 10 秒：开口圆弧箭头 + 居中数字
                val back = type == IconView.REWIND
                arcArrowAt(canvas, 12f, 13.2f, 7.4f, if (back) -150f else -30f, if (back) -296f else 296f, 2.6f)
                fill(null)
                paint.textSize = 7.4f
                paint.typeface = Typeface.defaultFromStyle(Typeface.BOLD)
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText("10", 12f, 15.85f, paint)
            }
            IconView.SPEED -> {   // 倍速：仪表盘
                path.addArc(RectF(3.6f, 4.6f, 20.4f, 21.4f), 150f, 240f)
                path.moveTo(12f, 13f); path.lineTo(15.6f, 9.4f); flush(canvas); fill(null)
                path.addCircle(12f, 13f, 1.6f, Path.Direction.CW)
            }
            IconView.QUALITY -> {  // 清晰度：HD 徽标
                path.addRoundRect(RectF(2.8f, 5.2f, 21.2f, 18.8f), 3.4f, 3.4f, Path.Direction.CW)
                path.moveTo(7f, 9.2f); path.lineTo(7f, 14.8f); path.moveTo(10.6f, 9.2f); path.lineTo(10.6f, 14.8f)
                path.moveTo(7f, 12f); path.lineTo(10.6f, 12f)
                path.moveTo(13.6f, 9.2f); path.lineTo(13.6f, 14.8f); path.lineTo(15.2f, 14.8f)
                path.quadTo(17.8f, 14.8f, 17.8f, 12f); path.quadTo(17.8f, 9.2f, 15.2f, 9.2f); path.close()
            }
            IconView.LOCATE -> {   // 定位：准星
                path.addCircle(12f, 12f, 6.4f, Path.Direction.CW)
                path.moveTo(12f, 2.8f); path.lineTo(12f, 5.6f); path.moveTo(12f, 18.4f); path.lineTo(12f, 21.2f)
                path.moveTo(2.8f, 12f); path.lineTo(5.6f, 12f); path.moveTo(18.4f, 12f); path.lineTo(21.2f, 12f)
                flush(canvas); fill(null); path.addCircle(12f, 12f, 1.9f, Path.Direction.CW)
            }
            IconView.WIFI_OFF -> {  // 网络断开
                val layer = canvas.saveLayer(0f, 0f, 24f, 24f, null)
                val cy = 18.2f
                for (r in floatArrayOf(4.2f, 8.3f, 12.4f))
                    path.addArc(RectF(12f - r, cy - r, 12f + r, cy + r), 226f, 88f)
                flush(canvas)
                fill(null); path.addCircle(12f, cy, 1.35f, Path.Direction.CW); flush(canvas)
                stroke()
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR); paint.strokeWidth = STROKE + 1.9f
                path.moveTo(3.6f, 3.6f); path.lineTo(20.4f, 20.4f); flush(canvas)
                paint.xfermode = null; paint.strokeWidth = STROKE
                path.moveTo(3.6f, 3.6f); path.lineTo(20.4f, 20.4f); flush(canvas)
                canvas.restoreToCount(layer)
            }
            IconView.MORE -> {   // 更多：圆内三个点
                path.addCircle(12f, 12f, 8.6f, Path.Direction.CW); flush(canvas)
                fill(null)
                for (k in -1..1) path.addCircle(12f + k * 3.6f, 12f, 1.25f, Path.Direction.CW)
                flush(canvas); stroke()
            }
            IconView.LOGOUT -> {   // 退出登录
                path.moveTo(10.5f, 4f); path.lineTo(6.2f, 4f); path.quadTo(4f, 4f, 4f, 6.2f)
                path.lineTo(4f, 17.8f); path.quadTo(4f, 20f, 6.2f, 20f); path.lineTo(10.5f, 20f)
                path.moveTo(10f, 12f); path.lineTo(20f, 12f)
                path.moveTo(16.2f, 8.2f); path.lineTo(20f, 12f); path.lineTo(16.2f, 15.8f)
            }
            IconView.DISCOVER -> {   // 找剧：圆角竖屏 + 播放三角
                path.addRoundRect(RectF(5.4f, 2.8f, 18.6f, 21.2f), 3.2f, 3.2f, Path.Direction.CW)
                flush(canvas); fill(soft)
                path.moveTo(10.2f, 8.6f); path.lineTo(15.4f, 12f); path.lineTo(10.2f, 15.4f); path.close()
            }
            IconView.RANK -> {       // 榜单：三根高低不同的圆角柱
                path.addRoundRect(RectF(3.6f, 11.6f, 8.4f, 20.2f), 1.6f, 1.6f, Path.Direction.CW)
                path.addRoundRect(RectF(9.6f, 4.2f, 14.4f, 20.2f), 1.6f, 1.6f, Path.Direction.CW)
                path.addRoundRect(RectF(15.6f, 8.2f, 20.4f, 20.2f), 1.6f, 1.6f, Path.Direction.CW)
            }
            IconView.DANMAKU -> {    // 弹幕：圆角屏幕 + 三行错落的字幕条
                path.addRoundRect(RectF(2.8f, 4.6f, 21.2f, 19.4f), 3.4f, 3.4f, Path.Direction.CW)
                path.moveTo(6.6f, 9.2f); path.lineTo(13.4f, 9.2f)
                path.moveTo(10.6f, 12.4f); path.lineTo(17.4f, 12.4f)
                path.moveTo(6.6f, 15.6f); path.lineTo(11.4f, 15.6f)
            }
            IconView.SLIDERS -> {    // 通用：三条横向滑杆，各带一个圆形旋钮
                path.moveTo(4f, 7f); path.lineTo(20f, 7f); path.moveTo(4f, 12f); path.lineTo(20f, 12f); path.moveTo(4f, 17f); path.lineTo(20f, 17f)
                flush(canvas)
                fill(null); path.addCircle(9f, 7f, 2.3f, Path.Direction.CW); path.addCircle(15.5f, 12f, 2.3f, Path.Direction.CW); path.addCircle(7.5f, 17f, 2.3f, Path.Direction.CW)
            }
            IconView.APPEARANCE -> { // 外观：圆形，右半边实心
                path.addCircle(12f, 12f, 8.6f, Path.Direction.CW)
                flush(canvas)
                fill(null); path.moveTo(12f, 3.4f); path.arcTo(RectF(3.4f, 3.4f, 20.6f, 20.6f), -90f, 180f); path.close()
            }
            IconView.STORAGE -> {    // 数据：叠起来的圆柱
                path.addOval(RectF(5f, 3.8f, 19f, 8.2f), Path.Direction.CW)
                path.moveTo(5f, 6f); path.lineTo(5f, 18f); path.quadTo(5f, 20.2f, 12f, 20.2f); path.quadTo(19f, 20.2f, 19f, 18f); path.lineTo(19f, 6f)
                path.moveTo(5f, 12f); path.quadTo(5f, 14.2f, 12f, 14.2f); path.quadTo(19f, 14.2f, 19f, 12f)
            }
            IconView.PLAY_CIRCLE -> { // 播放设置：圆 + 小三角
                path.addCircle(12f, 12f, 9f, Path.Direction.CW)
                flush(canvas)
                fill(CornerPathEffect(1.2f)); path.moveTo(10.2f, 8.4f); path.lineTo(15.8f, 12f); path.lineTo(10.2f, 15.6f); path.close()
            }
            IconView.INFO -> {       // 关于：圆 + 小写 i
                path.addCircle(12f, 12f, 9f, Path.Direction.CW)
                path.moveTo(12f, 11f); path.lineTo(12f, 16.8f)
                flush(canvas); fill(null); path.addCircle(12f, 7.6f, 1.2f, Path.Direction.CW)
            }
            IconView.ALERT -> {      // 提示：圆 + 感叹号
                path.addCircle(12f, 12f, 9f, Path.Direction.CW)
                path.moveTo(12f, 7.2f); path.lineTo(12f, 13.2f)
                flush(canvas); fill(null); path.addCircle(12f, 16.6f, 1.2f, Path.Direction.CW)
            }
            IconView.CHEVRON_RIGHT -> {
                path.moveTo(9.4f, 5.6f); path.lineTo(15.8f, 12f); path.lineTo(9.4f, 18.4f)
            }
            IconView.BACK -> {
                path.moveTo(14.6f, 5.6f); path.lineTo(8.2f, 12f); path.lineTo(14.6f, 18.4f)
            }
            IconView.CLOSE -> {
                path.moveTo(6.2f, 6.2f); path.lineTo(17.8f, 17.8f); path.moveTo(17.8f, 6.2f); path.lineTo(6.2f, 17.8f)
            }
            IconView.CHECK -> {
                path.moveTo(5f, 12.6f); path.lineTo(9.6f, 17.2f); path.lineTo(19f, 7.4f)
            }
            IconView.PLUS -> {
                path.moveTo(12f, 5f); path.lineTo(12f, 19f); path.moveTo(5f, 12f); path.lineTo(19f, 12f)
            }
            IconView.HEART -> {
                path.moveTo(12f, 20.2f)
                path.cubicTo(12f, 20.2f, 3.6f, 15.3f, 3.6f, 9.3f); path.cubicTo(3.6f, 6.6f, 5.6f, 4.6f, 8.1f, 4.6f)
                path.cubicTo(9.8f, 4.6f, 11.2f, 5.5f, 12f, 6.9f); path.cubicTo(12.8f, 5.5f, 14.2f, 4.6f, 15.9f, 4.6f)
                path.cubicTo(18.4f, 4.6f, 20.4f, 6.6f, 20.4f, 9.3f); path.cubicTo(20.4f, 15.3f, 12f, 20.2f, 12f, 20.2f); path.close()
                if (filled) fill(null)
            }
            IconView.TRASH -> {
                path.moveTo(4f, 6.8f); path.lineTo(20f, 6.8f)
                path.moveTo(9.4f, 6.8f); path.lineTo(9.4f, 4.9f); path.quadTo(9.4f, 4f, 10.3f, 4f); path.lineTo(13.7f, 4f); path.quadTo(14.6f, 4f, 14.6f, 4.9f); path.lineTo(14.6f, 6.8f)
                path.moveTo(6.1f, 6.8f); path.lineTo(7f, 19f); path.quadTo(7.1f, 20.4f, 8.5f, 20.4f); path.lineTo(15.5f, 20.4f); path.quadTo(16.9f, 20.4f, 17f, 19f); path.lineTo(17.9f, 6.8f)
                path.moveTo(10.2f, 10.6f); path.lineTo(10.2f, 16.4f); path.moveTo(13.8f, 10.6f); path.lineTo(13.8f, 16.4f)
            }
            IconView.DOWNLOAD -> {
                path.moveTo(12f, 3.8f); path.lineTo(12f, 14.6f); path.moveTo(7.6f, 10.4f); path.lineTo(12f, 14.8f); path.lineTo(16.4f, 10.4f)
                path.moveTo(4.4f, 15.8f); path.lineTo(4.4f, 18.4f); path.quadTo(4.4f, 20.2f, 6.2f, 20.2f); path.lineTo(17.8f, 20.2f); path.quadTo(19.6f, 20.2f, 19.6f, 18.4f); path.lineTo(19.6f, 15.8f)
            }
            IconView.LOCK -> {       // 遥控安全：挂锁
                path.moveTo(8f, 10.6f); path.lineTo(8f, 7.8f); path.cubicTo(8f, 5.4f, 9.8f, 3.8f, 12f, 3.8f); path.cubicTo(14.2f, 3.8f, 16f, 5.4f, 16f, 7.8f); path.lineTo(16f, 10.6f)
                path.addRoundRect(RectF(5f, 10.6f, 19f, 20.4f), 2.4f, 2.4f, Path.Direction.CW)
                path.moveTo(12f, 14.4f); path.lineTo(12f, 16.6f)
            }
            IconView.MOON -> {     // 强制休息：弯月
                val cut = Path()
                cut.addCircle(16.2f, 7.6f, 7.4f, Path.Direction.CW)
                path.addCircle(11.6f, 12.4f, 8.6f, Path.Direction.CW)
                path.op(cut, Path.Op.DIFFERENCE)
                if (filled) fill(null)
            }
            IconView.SUN -> {      // 休息页（白天）：圆 + 八道光线
                path.addCircle(12f, 12f, 4.4f, Path.Direction.CW)
                for (i in 0..7) {
                    val a = PI / 4 * i
                    path.moveTo(12f + cos(a).toFloat() * 7.6f, 12f + sin(a).toFloat() * 7.6f)
                    path.lineTo(12f + cos(a).toFloat() * 10f, 12f + sin(a).toFloat() * 10f)
                }
            }
            IconView.EXPAND -> {
                path.moveTo(4f, 9f); path.lineTo(4f, 4f); path.lineTo(9f, 4f)
                path.moveTo(15f, 4f); path.lineTo(20f, 4f); path.lineTo(20f, 9f)
                path.moveTo(20f, 15f); path.lineTo(20f, 20f); path.lineTo(15f, 20f)
                path.moveTo(9f, 20f); path.lineTo(4f, 20f); path.lineTo(4f, 15f)
            }
            IconView.KEYBOARD -> {   // 键盘：外框 + 两排按键点 + 空格条
                path.addRoundRect(RectF(2.9f, 6.3f, 21.1f, 17.7f), 2.4f, 2.4f, Path.Direction.CW)
                for (x in floatArrayOf(6.0f, 9.3f, 12.6f, 15.9f)) {
                    path.moveTo(x, 9.7f); path.lineTo(x + 1.7f, 9.7f)
                    path.moveTo(x, 12.3f); path.lineTo(x + 1.7f, 12.3f)
                }
                path.moveTo(8.6f, 14.9f); path.lineTo(15.4f, 14.9f)
            }
            IconView.HIDE_CONTROLS -> {
                path.addRoundRect(RectF(3.5f, 3.5f, 20.5f, 20.5f), 3.5f, 3.5f, Path.Direction.CW)
                path.moveTo(8.4f, 10f); path.lineTo(12f, 13.6f); path.lineTo(15.6f, 10f)
            }
        }
        canvas.drawPath(path, paint)
        paint.pathEffect = null
        canvas.restoreToCount(save)
    }

    private fun optical(type: Int): FloatArray = when (type) {
        IconView.PLAY -> floatArrayOf(-0.5f, 0f)
        IconView.BACK -> floatArrayOf(0.6f, 0f)
        IconView.CHEVRON_RIGHT -> floatArrayOf(-0.6f, 0f)
        IconView.EPISODES -> floatArrayOf(-0.6f, 0f)
        IconView.REFRESH -> floatArrayOf(0.35f, 0.4f)
        IconView.SPEED -> floatArrayOf(0f, 1.1f)
        IconView.CHECK -> floatArrayOf(0f, -0.4f)
        IconView.USER -> floatArrayOf(0f, -0.3f)
        else -> floatArrayOf(0f, 0f)
    }

    override fun setAlpha(alpha: Int) { color = (color and 0x00ffffff) or (alpha shl 24); invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        private const val STROKE = 1.8f
    }
}
