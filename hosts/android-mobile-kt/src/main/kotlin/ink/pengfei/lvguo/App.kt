package ink.pengfei.lvguo

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import ink.pengfei.lvguo.core.CoreBridge
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** 全局：设备身份、线程池、偏好设置。 */
class App : Application() {

    override fun onCreate() {
        super.onCreate()
        sInst = this
        sPool = Executors.newFixedThreadPool(4)
        // IO 线程池：接口/播放源/预热与图片并发执行，8 条线程避免封面下载把播放接口堵死。
        sIo = Executors.newFixedThreadPool(8)
        mPrefs = getSharedPreferences("lvguo", Context.MODE_PRIVATE)
        ink.pengfei.lvguo.ui.Ui.loadCardTitleLines(this)
        try {
            val packageInfo = packageManager.getPackageInfo(packageName, 0)
            val version = packageInfo.longVersionCode.toInt()
            if (mPrefs.getInt("last_seen_app_version", 0) != version) {
                mPrefs.edit().putInt("last_seen_app_version", version).remove("update_last_check").commit()
            }
        } catch (ignored: Exception) {
        }

        // 0.2.4 and older caches trusted any MP4 over 1 KiB. Drop only media/temp files once;
        // Store/library history and progress remain intact and continue to sync as before.
        if (mPrefs.getInt("playback_cache_epoch", 0) < 1) {
            ink.pengfei.lvguo.media.VideoCache.clearLegacyForUpgrade(this)
            mPrefs.edit().putInt("playback_cache_epoch", 1).commit()
        }

        // 旧版兼容身份先用于启动；DeviceIdentity 随后恢复独立 cdid 和已注册 DID/IID 对。
        val savedId = mPrefs.getString("device_id", "") ?: ""
        val did = if (savedId.isEmpty()) {
            val generated = (1000000000000000L + (Math.random() * 8999999999999999L).toLong()).toString()
            mPrefs.edit().putString("device_id", generated).apply()
            generated
        } else savedId
        App.deviceId = did
        App.iid = did
        App.cdid = did
        ink.pengfei.lvguo.media.PlaybackCompatibility.initialize()
        CoreBridge.init(this)
        ink.pengfei.lvguo.net.LibrarySync.init()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        ink.pengfei.lvguo.img.ImageLoader.trimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        ink.pengfei.lvguo.img.ImageLoader.clearMemory()
    }

    companion object {
        @JvmField var deviceId: String? = null
        @JvmField var iid: String? = null
        @JvmField var cdid: String? = null

        const val UA = "com.phoenix.read/74132 (Linux; U; Android 13; zh_CN; 22041211AC; " +
                "Build/TKQ1.220807.001;tt-ok/3.12.13.20)"

        private lateinit var sInst: App
        private lateinit var sPool: ExecutorService
        private lateinit var sIo: ExecutorService
        private lateinit var mPrefs: SharedPreferences

        @JvmStatic fun ctx(): Context = sInst
        @JvmStatic fun pool(): ExecutorService = sPool
        /** IO 密集任务（网络、磁盘）。与 pool 分开，避免下载把接口请求饿死。 */
        @JvmStatic fun io(): ExecutorService = sIo
        @JvmStatic fun prefs(): SharedPreferences = mPrefs
    }
}
