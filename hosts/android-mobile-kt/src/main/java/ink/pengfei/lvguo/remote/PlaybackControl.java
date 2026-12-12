package ink.pengfei.lvguo.remote;

import ink.pengfei.lvguo.PlaybackHostActivity;
import java.lang.ref.WeakReference;
import org.json.JSONObject;

/**
 * 本机播放协调器（手机版）。
 * 原 TV 版用它向「被遥控的电视」同步播放状态并接受手机遥控指令。
 * 手机版已删除整套遥控功能，这里只保留两个本机真正需要的能力：
 *  1) 打开独立播放器前让当前播放器释放硬解器；
 *  2) 弹幕设置变更后让正在播放的画面立即生效。
 * 其余方法保留为空实现，避免改动播放器里的大量调用点。
 */
public final class PlaybackControl {
    private static WeakReference<PlaybackHostActivity> activity = new WeakReference<>(null);

    /** 打开独立播放器前释放当前播放器（单实例硬解设备必须让出解码器）。 */
    public static void releaseForExternalPlayback() {
        PlaybackHostActivity p = activity.get();
        if (p != null) p.releaseForExternalPlayback();
    }

    /** 弹幕设置变了：通知正在播放的画面立即生效。 */
    public static void danmakuChanged() {
        PlaybackHostActivity p = activity.get();
        if (p != null) p.danmakuSettingsChanged();
    }

    public static synchronized void attach(PlaybackHostActivity player) { activity = new WeakReference<>(player); }
    public static synchronized void detach(PlaybackHostActivity player) { if (activity.get() == player) activity.clear(); }
    public static synchronized void starting(String id, String name, int ep, String image) { }
    public static synchronized void paused(boolean value) { }
    public static synchronized void loading(boolean value) { }
    public static synchronized void ended(boolean value) { }
    public static synchronized void error(String title, String message) { }
    public static synchronized void buffered(int percent) { }
    public static synchronized void settings(float rate, String definition) { }
    public static synchronized void update(String name, int ep, int pos, int dur, boolean pause) { }
    public static JSONObject command(String action, JSONObject body) { return new JSONObject(); }
    public static JSONObject status() { return new JSONObject(); }
}
