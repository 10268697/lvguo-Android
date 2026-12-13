package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.View
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.R
import ink.pengfei.lvguo.ui.Ui
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 弹幕层：多轨道从右向左滚动，只占画面上半部分，不挡字幕和控制条。
 * 文字带深色描边，亮画面上也清晰。暂停时停住，继续播放后接着走。
 */
class DanmakuView : View {
    companion object {
        @JvmField val SPEEDS = floatArrayOf(0.7f, 1f, 1.4f)
        @JvmField val SPEED_LABELS = arrayOf("慢", "标准", "快")
        @JvmField val SIZES = intArrayOf(18, 22, 28)
        @JvmField val SIZE_LABELS = arrayOf("小", "中", "大")
        @JvmField val ALPHAS = intArrayOf(25, 50, 75, 100)
        @JvmField val DENSITY_LABELS = arrayOf("少", "正常", "多", "不限")
        // 显示区域：前两档为精确行数（1/2 行），其余为占整屏比例；旧「3 行」档已删除。
        @JvmField val LANE_COUNTS = intArrayOf(1, 2, 3)
        @JvmField val AREA_LANES = LANE_COUNTS.size - 1
        @JvmField val AREAS = floatArrayOf(0.25f, 0.5f, 0.75f, 1f)
        @JvmField val AREA_LABELS = arrayOf("1 行", "2 行", "1/4 屏", "半屏", "3/4 屏", "全屏")

        private const val DM_AREA_V2 = "dm_area_v2"
        private const val DM_AREA_V3 = "dm_area_v3"
        private var areaMigrated = false
        private val DENSITY_CAPS = intArrayOf(12, 32, 64, 180)
        private val DENSITY_COOLDOWN_MS = longArrayOf(520L, 170L, 65L, 0L)

        private class Segment(val text: String?, val emoji: Drawable?, val width: Float)

        private class Item {
            val segments = ArrayList<Segment>()
            var x = 0f
            var width = 0f
            var textWidth = 0f
            var iconSize = 0f
            var speedFactor = 1f
            var lane = 0
            var mine = false
            var likes = 0L
            var likesText = ""
        }

        private fun clamp(v: Int, n: Int): Int = max(0, min(n - 1, v))

        private fun formatLikes(n: Long): String {
            if (n >= 10000) return String.format(Locale.US, "%.1fw", n / 10000.0)
            return n.toString()
        }

        @JvmStatic fun enabled(): Boolean = App.prefs().getBoolean("dm_on", true)
        @JvmStatic fun speedIndex(): Int = clamp(App.prefs().getInt("dm_speed", 1), SPEEDS.size)
        @JvmStatic fun sizeIndex(): Int = clamp(App.prefs().getInt("dm_size", 1), SIZES.size)
        @JvmStatic fun alphaIndex(): Int = clamp(App.prefs().getInt("dm_alpha", 2), ALPHAS.size)
        @JvmStatic fun densityIndex(): Int = clamp(App.prefs().getInt("dm_density", 1), DENSITY_LABELS.size)

        @JvmStatic
        fun areaIndex(): Int {
            // 旧版本只有 4 档比例（0=1/4,1=半屏,2=3/4,3=全屏），一次性迁移到带行数的新档位（+2）
            if (!areaMigrated) {
                areaMigrated = true
                val p = App.prefs()
                val e = p.edit()
                var dirty = false
                if (!p.getBoolean(DM_AREA_V2, false)) {
                    e.putInt("dm_area", clamp(p.getInt("dm_area", 1) + LANE_COUNTS.size, AREA_LABELS.size))
                        .putBoolean(DM_AREA_V2, true)
                    dirty = true
                }
                // v3：删除「3 行」档——原 2=3行 → 1=2行，原 3..6 的比例档整体前移一位
                if (!p.getBoolean(DM_AREA_V3, false)) {
                    val cur = p.getInt("dm_area", AREA_LANES + 1)
                    e.putInt("dm_area", if (cur <= 1) cur else cur - 1).putBoolean(DM_AREA_V3, true)
                    dirty = true
                }
                if (dirty) e.apply()
            }
            // 新档默认 3 = 半屏，与旧版默认值一致
            return clamp(App.prefs().getInt("dm_area", 3), AREA_LABELS.size)
        }
    }

    private val items = ArrayList<Item>()
    private val pending = ArrayList<Item>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG)
    private val likeIcon: Drawable?
    private var lastFrame = 0L
    private var lastSpawnMs = 0L
    private var laneCursor = 0
    private var paused = false

    constructor(c: Context) : super(c) {
        setWillNotDraw(false)
        stroke.style = Paint.Style.STROKE
        stroke.strokeJoin = Paint.Join.ROUND
        stroke.color = 0xCC000000.toInt()
        fill.color = 0xFFFFFFFF.toInt()
        likeIcon = c.getDrawable(R.drawable.ic_dm_like)
        applySettings()
    }

    // ------------------------------------------------------------ 设置（持久化）

    fun applySettings() {
        val px = Ui.dp(context, SIZES[sizeIndex()].toFloat()).toFloat()
        fill.textSize = px
        stroke.textSize = px
        stroke.strokeWidth = max(2f, px / 9f)
        fill.setFakeBoldText(true)
        alpha = ALPHAS[alphaIndex()] / 100f
        visibility = if (enabled()) VISIBLE else GONE
        if (!enabled()) clear()
        else if (height > 0) {
            val maxLanes = lanes()
            val i = items.iterator()
            while (i.hasNext()) {
                if (i.next().lane >= maxLanes) i.remove()
            }
            laneCursor %= maxLanes
        }
        invalidate()
    }

    // ------------------------------------------------------------ 控制

    fun clear() {
        items.clear()
        pending.clear()
        invalidate()
    }

    fun setPaused(value: Boolean) {
        paused = value
        lastFrame = 0
        if (!paused) postInvalidateOnAnimation()
    }

    fun active(): Int = items.size

    private fun lineHeight(): Float = fill.textSize * 1.55f
    private fun topOffset(): Float = Ui.dp(context, 28f).toFloat()

    private fun lanes(): Int {
        val idx = areaIndex()
        if (idx < AREA_LANES) return LANE_COUNTS[idx] // 1/2 行：精确控制
        // 比例档：以整屏高度为基准，弹幕底边严格落在 top + 屏幕高度×比例 之内，
        // 不再用 (屏高-top)×比例，避免 1/4 档实际占到 1/4 屏 + 21dp。
        val bottom = height * AREAS[idx - AREA_LANES]
        return max(1, ((bottom - topOffset()) / lineHeight()).toInt())
    }

    /** 发一条弹幕。支持站内表情并尽量避免与同轨道弹幕重叠；轨道占满时进入等待队列。 */
    fun add(text: String?, likes: Long, mine: Boolean): Boolean {
        if (!enabled() || width <= 0 || text == null) return false
        val clean = text.replace("[\\r\\n]+".toRegex(), " ").trim()
        if (clean.isEmpty()) return false

        val it = Item()
        it.likes = max(0L, likes)
        it.mine = mine

        val emojiSize = (fill.textSize * 1.15f).roundToInt()
        val emojiPad = Ui.dp(context, 2f).toFloat()
        val m = CommentEmoji.TOKEN.matcher(clean)
        var cursor = 0
        var charBudget = 36
        var totalW = 0f
        while (m.find() && charBudget > 0) {
            if (m.start() > cursor) {
                var part = clean.substring(cursor, m.start()).replace("\\s+".toRegex(), " ")
                if (part.isNotEmpty()) {
                    if (part.length > charBudget) {
                        part = part.substring(0, max(1, charBudget - 1)) + "…"
                        charBudget = 0
                    } else {
                        charBudget -= part.length
                    }
                    val w = fill.measureText(part)
                    it.segments.add(Segment(part, null, w))
                    totalW += w
                }
            }
            if (charBudget <= 0) {
                cursor = clean.length
                break
            }
            val token = m.group()
            val emo = CommentEmoji.drawable(context, token, emojiSize)
            if (emo != null) {
                val w = emojiSize + emojiPad * 2
                it.segments.add(Segment(null, emo, w))
                totalW += w
                charBudget = max(0, charBudget - 2)
            } else {
                val fallback = if (token.length > charBudget) token.substring(0, max(1, charBudget - 1)) + "…" else token
                val w = fill.measureText(fallback)
                it.segments.add(Segment(fallback, null, w))
                totalW += w
                charBudget = max(0, charBudget - fallback.length)
            }
            cursor = m.end()
        }
        if (cursor < clean.length && charBudget > 0) {
            var tail = clean.substring(cursor).replace("\\s+".toRegex(), " ")
            if (tail.isNotEmpty()) {
                if (tail.length > charBudget) tail = tail.substring(0, max(1, charBudget - 1)) + "…"
                val w = fill.measureText(tail)
                it.segments.add(Segment(tail, null, w))
                totalW += w
            }
        }
        if (it.segments.isEmpty() || totalW <= 0f) return false

        it.textWidth = totalW
        it.likesText = if (it.likes > 0) formatLikes(it.likes) else ""
        it.iconSize = if (it.likes > 0) fill.textSize * 0.9f else 0f
        val extra = if (it.likes > 0)
            Ui.dp(context, 4f) + it.iconSize + (if (it.likesText.isEmpty()) 0f else Ui.dp(context, 2f) + fill.measureText(it.likesText))
        else 0f
        it.width = it.textWidth + extra
        val widthFactor = min(0.10f, it.width / max(600f, width.toFloat()) * 0.22f)
        val microVar = ((clean.hashCode() and 7) - 3) * 0.014f
        it.speedFactor = max(0.90f, min(1.12f, 0.96f + widthFactor + microVar))

        val di = densityIndex()
        val cap = DENSITY_CAPS[di]
        if (!mine && items.size >= cap) {
            if (pending.size < cap) pending.add(it)
            return false
        }
        val now = android.os.SystemClock.uptimeMillis()
        val cooldown = DENSITY_COOLDOWN_MS[di]
        if (!mine && cooldown > 0 && lastSpawnMs > 0 && now - lastSpawnMs < cooldown) {
            if (pending.size < cap) pending.add(it)
            postInvalidateOnAnimation()
            return false
        }

        if (place(it, di, mine)) {
            lastSpawnMs = now
            postInvalidateOnAnimation()
            return true
        }
        if (pending.size < cap) pending.add(it)
        return false
    }

    /** 把一条弹幕尽量均衡错落放到空闲度最高的轨道；不限模式下允许适度叠轨。 */
    private fun place(it: Item, di: Int, force: Boolean): Boolean {
        val lanes = lanes()
        val w0 = width
        if (lanes <= 0 || w0 <= 0) return false
        val cap = DENSITY_CAPS[di]
        if (!force && items.size >= cap) return false

        val tail = FloatArray(lanes)
        for (cur in items) if (cur.lane < lanes) tail[cur.lane] = max(tail[cur.lane], cur.x + cur.width)
        val gapDp = if (di == 0) 52 else if (di == 1) 28 else if (di == 2) 18 else 10
        val gap = Ui.dp(context, gapDp.toFloat()).toFloat()

        // 优先挑选右侧最空闲、且不堆在顶部的轨道，避免全部挤在第 0 轨
        var chosen = -1
        var bestTail = Float.MAX_VALUE
        for (offset in 0 until lanes) {
            val lane = (laneCursor + offset) % lanes
            if (tail[lane] + gap < w0 && tail[lane] < bestTail) {
                bestTail = tail[lane]
                chosen = lane
                if (bestTail <= 0f) break
            }
        }
        var stagger = 0f
        if (chosen < 0) {
            if (!force && di != 3) return false
            chosen = laneCursor % lanes
            bestTail = tail[chosen]
            for (offset in 1 until lanes) {
                val lane = (laneCursor + offset) % lanes
                if (tail[lane] < bestTail) {
                    bestTail = tail[lane]
                    chosen = lane
                }
            }
        } else if (tail[chosen] > w0 * 0.55f) {
            stagger = Ui.dp(context, (((items.size + chosen) % 4) * 14).toFloat()).toFloat()
        }

        val wasEmpty = items.isEmpty()
        it.lane = chosen
        it.x = w0 + stagger
        items.add(it)
        laneCursor = (chosen + 1) % lanes
        if (wasEmpty) lastFrame = 0
        return true
    }

    override fun onDraw(canvas: Canvas) {
        if (items.isEmpty() && pending.isEmpty()) {
            lastFrame = 0
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L || paused) 0f else min(64L, now - lastFrame).toFloat()
        lastFrame = now
        // 一条弹幕约 9 秒横穿屏幕（标准速度），每条带微调流速保持自然感
        val pxPerMs = (width + Ui.dp(context, 200f)) / 9000f * SPEEDS[speedIndex()]
        val line = lineHeight()
        val top = topOffset()
        val fm = fill.fontMetrics
        val emojiPad = Ui.dp(context, 2f).toFloat()
        val i = items.iterator()
        while (i.hasNext()) {
            val it = i.next()
            it.x -= dt * pxPerMs * it.speedFactor
            if (it.x + it.width < 0) {
                i.remove()
                continue
            }
            val y = top + it.lane * line + (line - (fm.descent - fm.ascent)) / 2 - fm.ascent
            fill.setColor(if (it.mine) 0xFF7CF29C.toInt() else 0xFFFFFFFF.toInt())
            var cursorX = it.x
            for (seg in it.segments) {
                if (seg.emoji != null) {
                    val size = seg.emoji.bounds.width()
                    val et = (y + (fm.ascent + fm.descent - size) / 2f).roundToInt()
                    val el = (cursorX + emojiPad).roundToInt()
                    seg.emoji.setBounds(el, et, el + size, et + size)
                    seg.emoji.draw(canvas)
                } else if (seg.text != null) {
                    canvas.drawText(seg.text, cursorX, y, stroke)
                    canvas.drawText(seg.text, cursorX, y, fill)
                }
                cursorX += seg.width
            }
            if (it.likes > 0) drawLikes(canvas, it, y)
        }
        // 按密度间隔从等待队列平稳释放，避免突发性排成一竖墙
        if (pending.isNotEmpty() && !paused) {
            val di = densityIndex()
            val cooldown = DENSITY_COOLDOWN_MS[di]
            if (cooldown == 0L || lastSpawnMs == 0L || now - lastSpawnMs >= cooldown) {
                val budget = if (di == 3) 6 else 1
                var drained = 0
                val pi = pending.iterator()
                while (pi.hasNext() && drained < budget) {
                    val it = pi.next()
                    if (place(it, di, it.mine)) {
                        pi.remove()
                        lastSpawnMs = now
                        drained++
                    } else {
                        break
                    }
                }
            }
        }
        if (items.isNotEmpty() && !paused) postInvalidateOnAnimation()
    }

    private fun drawLikes(canvas: Canvas, it: Item, baselineY: Float) {
        if (likeIcon == null || it.iconSize <= 0) return
        val x = it.x + it.textWidth + Ui.dp(context, 4f)
        val top = baselineY - fill.textSize * 0.92f
        val l = x.toInt()
        val t = top.toInt()
        val r = (x + it.iconSize).toInt()
        val b = (top + it.iconSize).toInt()
        likeIcon.setBounds(l, t, r, b)
        likeIcon.setTint(if (it.mine) 0xFF7CF29C.toInt() else 0xFFFFFFFF.toInt())
        likeIcon.draw(canvas)
        if (it.likesText.isNotEmpty()) {
            val tx = r + Ui.dp(context, 2f)
            canvas.drawText(it.likesText, tx.toFloat(), baselineY, stroke)
            canvas.drawText(it.likesText, tx.toFloat(), baselineY, fill)
        }
    }
}
