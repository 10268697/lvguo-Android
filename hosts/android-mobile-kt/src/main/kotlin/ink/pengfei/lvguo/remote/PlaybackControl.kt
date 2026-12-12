package ink.pengfei.lvguo.remote

import ink.pengfei.lvguo.PlaybackHostActivity
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * 本机播放协调器（手机版）。
 * 手机版已删除整套遥控功能，这里只保留两个本机真正需要的能力：
 *  1) 打开独立播放器前让当前播放器释放硬解器；
 *  2) 弹幕设置变更后让正在播放的画面立即生效。
 * 其余方法保留为空实现，避免改动播放器里的大量调用点。
 */
object PlaybackControl {
    private var activity = WeakReference<PlaybackHostActivity>(null)

    /** 打开独立播放器前释放当前播放器（单实例硬解设备必须让出解码器）。 */
    @JvmStatic
    fun releaseForExternalPlayback() {
        activity.get()?.releaseForExternalPlayback()
    }

    /** 弹幕设置变了：通知正在播放的画面立即生效。 */
    @JvmStatic
    fun danmakuChanged() {
        activity.get()?.danmakuSettingsChanged()
    }

    @JvmStatic
    @Synchronized
    fun attach(player: PlaybackHostActivity) { activity = WeakReference(player) }

    @JvmStatic
    @Synchronized
    fun detach(player: PlaybackHostActivity) { if (activity.get() === player) activity.clear() }

    @JvmStatic @Synchronized fun starting(id: String?, name: String?, ep: Int, image: String?) {}
    @JvmStatic @Synchronized fun paused(value: Boolean) {}
    @JvmStatic @Synchronized fun loading(value: Boolean) {}
    @JvmStatic @Synchronized fun ended(value: Boolean) {}
    @JvmStatic @Synchronized fun error(title: String?, message: String?) {}
    @JvmStatic @Synchronized fun buffered(percent: Int) {}
    @JvmStatic @Synchronized fun settings(rate: Float, definition: String?) {}
    @JvmStatic @Synchronized fun update(name: String?, ep: Int, pos: Int, dur: Int, pause: Boolean) {}
    @JvmStatic fun command(action: String?, body: JSONObject?): JSONObject = JSONObject()
    @JvmStatic fun status(): JSONObject = JSONObject()
}
