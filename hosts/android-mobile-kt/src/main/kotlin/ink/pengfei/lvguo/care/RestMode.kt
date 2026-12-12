package ink.pengfei.lvguo.care

import android.app.Activity
import android.content.Intent
import ink.pengfei.lvguo.App
import java.util.Calendar
import java.util.Locale

/** 强制休息：在用户设定的时间段内整个应用不可用。只按「当前本地时间是否落在时间段内」判断。 */
object RestMode {
    const val K_ON = "rest_on"
    const val K_START = "rest_start"
    const val K_END = "rest_end"
    const val K_WARN = "rest_warn_s"

    /** 默认 23:30 至次日 07:00。 */
    const val DEFAULT_START = 23 * 60 + 30
    const val DEFAULT_END = 7 * 60
    const val DEFAULT_WARN = 60

    /** 休息前提示时长（秒）。 */
    @JvmField val WARN_OPTIONS = intArrayOf(60, 30, 15)

    @JvmStatic fun enabled(): Boolean = App.prefs().getBoolean(K_ON, false)
    @JvmStatic fun startMinute(): Int = App.prefs().getInt(K_START, DEFAULT_START)
    @JvmStatic fun endMinute(): Int = App.prefs().getInt(K_END, DEFAULT_END)
    @JvmStatic fun warnSeconds(): Int = App.prefs().getInt(K_WARN, DEFAULT_WARN)
    @JvmStatic fun warnLabel(seconds: Int): String = if (seconds % 60 == 0) "${seconds / 60} 分钟" else "$seconds 秒"
    @JvmStatic fun setWarn(seconds: Int) { App.prefs().edit().putInt(K_WARN, seconds).commit() }

    @JvmStatic fun setEnabled(on: Boolean) { App.prefs().edit().putBoolean(K_ON, on).commit() }
    @JvmStatic fun setStart(minute: Int) { App.prefs().edit().putInt(K_START, wrap(minute)).commit() }
    @JvmStatic fun setEnd(minute: Int) { App.prefs().edit().putInt(K_END, wrap(minute)).commit() }
    private fun wrap(minute: Int): Int = ((minute % 1440) + 1440) % 1440

    /** 「23:30」这样的显示。 */
    @JvmStatic
    fun label(minute_: Int): String {
        val minute = ((minute_ % 1440) + 1440) % 1440
        return String.format(Locale.US, "%02d:%02d", minute / 60, minute % 60)
    }

    /** 时间段说明，例如「23:30 至次日 07:00」。 */
    @JvmStatic
    fun windowLabel(): String {
        val s = startMinute()
        val e = endMinute()
        return label(s) + " ~ " + (if (e <= s) "次日 " else "") + label(e)
    }

    /** 设置页一行显示：「23:30 – 次日 07:00 · 共 7 小时 30 分」。 */
    @JvmStatic
    fun rangeLabel(): String {
        val s = startMinute()
        val e = endMinute()
        val len = ((e - s) % 1440 + 1440) % 1440
        val dur = (if (len / 60 > 0) "${len / 60} 小时" else "") +
                (if (len % 60 > 0) (if (len / 60 > 0) " " else "") + "${len % 60} 分" else "")
        return windowLabel() + " · 共 $dur"
    }

    // ------------------------------------------------------------ 纯计算

    /** 一天中的第几分钟落在 [start, end) 内吗？start > end 表示跨午夜；start == end 视为不生效。 */
    @JvmStatic
    fun inWindow(minute: Int, start: Int, end: Int): Boolean {
        if (start == end) return false
        return if (start < end) minute >= start && minute < end else minute >= start || minute < end
    }

    /** 从 now 起，下一次到达「一天中的第 target 分钟」的时间戳。 */
    @JvmStatic
    fun nextAt(now: Long, target: Int): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = now
        c[Calendar.HOUR_OF_DAY] = target / 60
        c[Calendar.MINUTE] = target % 60
        c[Calendar.SECOND] = 0
        c[Calendar.MILLISECOND] = 0
        if (c.timeInMillis <= now - 60_000L) c.add(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis
    }

    @JvmStatic
    fun minuteOfDay(now: Long): Int {
        val c = Calendar.getInstance()
        c.timeInMillis = now
        return c[Calendar.HOUR_OF_DAY] * 60 + c[Calendar.MINUTE]
    }

    @JvmStatic
    fun isResting(now: Long, on: Boolean, start: Int, end: Int): Boolean = on && inWindow(minuteOfDay(now), start, end)

    /**
     * 距离进入休息还有多少毫秒：只在预警窗口内返回剩余毫秒，
     * 已经在休息中返回 0，其它情况返回 -1。
     */
    @JvmStatic
    fun msUntilRest(now: Long, on: Boolean, start: Int, end: Int, warnSeconds: Int): Long {
        if (!on || start == end) return -1
        if (isResting(now, true, start, end)) return 0
        var at = nextAt(now, start)
        if (at <= now) at += 24L * 3600_000L
        val left = at - now
        return if (left <= warnSeconds * 1000L) left else -1
    }

    /** 本次休息结束的时间戳（不在休息中时返回 -1）。 */
    @JvmStatic
    fun restEndsAt(now: Long, on: Boolean, start: Int, end: Int): Long {
        if (!isResting(now, on, start, end)) return -1
        var at = nextAt(now, end)
        if (at <= now) at += 24L * 3600_000L
        return at
    }

    // ------------------------------------------------------------ 按当前设置

    @JvmStatic
    fun inWindowNow(start: Int, end: Int): Boolean = inWindow(minuteOfDay(System.currentTimeMillis()), start, end)

    @JvmStatic
    fun isResting(): Boolean = isResting(System.currentTimeMillis(), enabled(), startMinute(), endMinute())

    @JvmStatic
    fun msUntilRest(): Long = msUntilRest(System.currentTimeMillis(), enabled(), startMinute(), endMinute(), warnSeconds())

    @JvmStatic
    fun restEndsAt(): Long = restEndsAt(System.currentTimeMillis(), enabled(), startMinute(), endMinute())

    /** 休息设置是否锁定：休息进行中不能修改或关闭规则。 */
    @JvmStatic
    fun locked(): Boolean = msUntilRest() == 0L

    /** 统一入口：正在休息就把这个界面换成休息页并返回 true（调用方应立即 return）。 */
    @JvmStatic
    fun enforce(a: Activity): Boolean {
        if (!isResting() || a is RestActivity) return false
        val i = Intent(a, RestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        a.startActivity(i)
        a.finish()
        a.overridePendingTransition(0, 0)
        return true
    }
}
