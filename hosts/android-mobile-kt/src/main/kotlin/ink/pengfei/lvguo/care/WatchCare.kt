package ink.pengfei.lvguo.care

import ink.pengfei.lvguo.App
import java.util.Calendar
import java.util.Locale

/** 定时提醒的两项设置与计时（强制休息见 RestMode）。 */
object WatchCare {
    const val K_REMIND = "care_remind"
    const val K_CLOCK = "care_clock"
    const val K_WATCH_MS = "care_watch_ms"
    const val K_WATCH_TICK = "care_watch_tick"
    const val K_WATCH_SHOWN = "care_watch_shown"

    /** 累计观看提醒的固定间隔（分钟）。 */
    const val REMIND_STEP = 60
    /** 整点提示：0 关闭 / 30 每半小时 / 60 每小时。 */
    @JvmField val CLOCK_OPTIONS = intArrayOf(0, 30, 60)

    /** 暂停超过这么久就算「休息过了」，连续观看重新计时。 */
    const val BREAK_MS = 10 * 60_000L

    /** 累计提醒默认开启；旧版存过的间隔统一按 60 分钟处理，0 = 用户关闭。 */
    @JvmStatic
    fun remindMinutes(): Int = if (App.prefs().getInt(K_REMIND, REMIND_STEP) > 0) REMIND_STEP else 0

    @JvmStatic
    fun remindOn(): Boolean = remindMinutes() > 0

    @JvmStatic
    fun setRemindOn(on: Boolean) { App.prefs().edit().putInt(K_REMIND, if (on) REMIND_STEP else 0).apply() }

    @JvmStatic
    fun clockStep(): Int = App.prefs().getInt(K_CLOCK, 30)

    @JvmStatic
    fun setClock(step: Int) { App.prefs().edit().putInt(K_CLOCK, step).apply() }

    @JvmStatic
    fun minutesLabel(minutes: Int): String {
        if (minutes <= 0) return "关闭"
        return if (minutes % 60 == 0) "${minutes / 60} 小时" else "$minutes 分钟"
    }

    @JvmStatic
    fun clockLabel(step: Int): String = if (step <= 0) "关闭" else if (step == 30) "每 30 分钟" else "每 60 分钟"

    /** 播放器每次心跳调用。返回值 > 0 表示刚好跨过一个提醒点，值为已连续观看的分钟数；否则返回 0。 */
    @JvmStatic
    @Synchronized
    fun onWatching(now: Long): Int {
        val p = App.prefs()
        val last = p.getLong(K_WATCH_TICK, 0)
        val acc = p.getLong(K_WATCH_MS, 0)
        val shown = p.getInt(K_WATCH_SHOWN, 0)
        val r = advance(now, last, acc, shown, remindMinutes())
        p.edit().putLong(K_WATCH_TICK, now).putLong(K_WATCH_MS, r[0]).putInt(K_WATCH_SHOWN, r[1].toInt()).apply()
        return r[2].toInt()
    }

    /** 纯计算：返回 {新的累计毫秒, 新的已提醒次数, 本次要提醒的分钟数(0=不提醒)}。 */
    @JvmStatic
    fun advance(now: Long, lastTick: Long, accMs_: Long, shown_: Int, intervalMin: Int): LongArray {
        var accMs = accMs_
        var shown = shown_
        var delta = if (lastTick <= 0) 0 else now - lastTick
        if (delta < 0 || delta > BREAK_MS) { accMs = 0; shown = 0; delta = 0 }
        delta = Math.min(delta, 5_000L)
        accMs += delta
        if (intervalMin <= 0) return longArrayOf(accMs, shown.toLong(), 0)
        val step = intervalMin * 60_000L
        val reached = (accMs / step).toInt()
        if (reached > shown) return longArrayOf(accMs, reached.toLong(), reached.toLong() * intervalMin)
        return longArrayOf(accMs, shown.toLong(), 0)
    }

    /** 「1 小时 30 分钟」这样的连续观看时长。 */
    @JvmStatic
    fun durationLabel(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        if (h == 0) return "$m 分钟"
        return if (m == 0) "$h 小时" else "$h 小时 $m 分钟"
    }

    /**
     * 整点提示：现在是否处在一个新的提示点（本地时间 HH:00 / HH:30），返回该提示点的
     * 「一天中第几分钟」+ 日期作为唯一键；不是提示点返回 -1。
     */
    @JvmStatic
    fun clockSlot(now: Long, step: Int, lastKey: Long): Long {
        if (step <= 0) return -1
        val c = Calendar.getInstance()
        c.timeInMillis = now
        val minute = c[Calendar.MINUTE]
        if (minute % step != 0) return -1
        val key = c[Calendar.YEAR] * 100_000L + c[Calendar.DAY_OF_YEAR] * 10_000L +
                c[Calendar.HOUR_OF_DAY] * 100L + minute
        return if (key == lastKey) -1 else key
    }

    @Volatile private var lastClockKey = 0L

    /** 播放器心跳调用：该显示整点时间时返回「22:30」，否则返回 null。 */
    @JvmStatic
    @Synchronized
    fun clockDue(now: Long): String? {
        val key = clockSlot(now, clockStep(), lastClockKey)
        if (key < 0) return null
        lastClockKey = key
        val c = Calendar.getInstance()
        c.timeInMillis = now
        return String.format(Locale.US, "%02d:%02d", c[Calendar.HOUR_OF_DAY], c[Calendar.MINUTE])
    }
}
