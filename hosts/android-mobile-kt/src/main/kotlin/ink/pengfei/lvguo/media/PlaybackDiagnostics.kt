package ink.pengfei.lvguo.media

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.StatFs
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.model.Gear
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Local-only bounded diagnostic snapshot. No media URLs, keys or device IDs. */
object PlaybackDiagnostics {
    @JvmStatic
    @Synchronized
    fun event(stage: String, message: String?) {
        try {
            val events = JSONArray(App.prefs().getString("playback_diagnostics", "[]"))
            events.put(
                JSONObject()
                    .put("time", System.currentTimeMillis())
                    .put("stage", stage)
                    .put("detail", if (message == null) "" else message.replace(Regex("https?://\\S+"), "[media-url]"))
            )
            val bounded = JSONArray()
            for (i in Math.max(0, events.length() - 200) until events.length()) bounded.put(events.get(i))
            App.prefs().edit().putString("playback_diagnostics", bounded.toString()).apply()
        } catch (ignored: Exception) {
        }
    }

    @JvmStatic
    fun source(gear: Gear?, engine: String) {
        if (gear != null) event(
            "source",
            "$engine ${gear.definition} ${gear.width}x${gear.height} codec=${gear.codec} fps=${gear.fps}"
        )
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun snapshot(): JSONObject {
        var appVersionCode = 0
        var appVersionName = ""
        try {
            val pi = App.ctx().packageManager.getPackageInfo(App.ctx().packageName, 0)
            appVersionCode = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
            appVersionName = pi.versionName ?: ""
        } catch (ignored: Exception) {
        }
        val coreVersion = try { ink.pengfei.lvguo.core.CoreBridge.version() } catch (ignored: Throwable) { "" }
        val result = JSONObject()
            .put("appVersionCode", appVersionCode).put("appVersionName", appVersionName)
            .put("coreVersion", coreVersion).put("manufacturer", Build.MANUFACTURER)
            .put("model", Build.MODEL).put("brand", Build.BRAND).put("device", Build.DEVICE)
            .put("product", Build.PRODUCT).put("board", Build.BOARD)
            .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
            .put("livePlayers", CompatMediaPlayer.liveCount())
        val codecs = JSONArray()
        try {
            for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (info.isEncoder) continue
                for (type in info.supportedTypes) {
                    if (!type.equals("video/hevc", ignoreCase = true)) continue
                    val codec = JSONObject().put("name", info.name)
                    try {
                        val cap = info.getCapabilitiesForType(type)
                        val video = cap.videoCapabilities
                        if (video != null) codec.put("landscape1080", video.isSizeSupported(1920, 1080))
                            .put("portrait1080", video.isSizeSupported(1080, 1920))
                        val profiles = JSONArray()
                        for (profile in cap.profileLevels) profiles.put(
                            JSONObject().put("profile", profile.profile).put("level", profile.level)
                        )
                        codec.put("profiles", profiles)
                    } catch (error: Exception) {
                        codec.put("capabilityError", error.javaClass.simpleName)
                    }
                    codecs.put(codec)
                }
            }
        } catch (error: Exception) {
            result.put("codecRegistryError", error.javaClass.simpleName)
        }
        result.put("hevcDecoders", codecs)
            .put("confirmed1080", App.prefs().getInt("decode_1080", 0))
            .put("maximumQuality", PlaybackCompatibility.maxShortSide())
            .put("events", JSONArray(App.prefs().getString("playback_diagnostics", "[]")))
        return result
    }

    private fun probeEndpoint(target: String): JSONObject {
        val out = JSONObject()
        val t0 = android.os.SystemClock.elapsedRealtime()
        var conn: HttpURLConnection? = null
        try {
            conn = URL(target).openConnection() as HttpURLConnection
            conn.requestMethod = "HEAD"
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            val code = conn.responseCode
            out.put("ok", code > 0 && code < 500).put("status", code)
                .put("ms", Math.max(1L, android.os.SystemClock.elapsedRealtime() - t0))
        } catch (e: Exception) {
            try {
                out.put("ok", false).put("error", e.javaClass.simpleName)
            } catch (ignored: Exception) {
            }
        } finally {
            conn?.disconnect()
        }
        return out
    }

    private fun networkKind(ctx: Context): String = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "未知"
        if (Build.VERSION.SDK_INT >= 23) {
            val nw = cm.activeNetwork ?: return "无网络连接"
            val nc = cm.getNetworkCapabilities(nw) ?: return "无网络连接"
            when {
                nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线网络"
                nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络"
                else -> "已连接"
            }
        } else {
            val ni = cm.activeNetworkInfo ?: return "无网络连接"
            if (!ni.isConnected) "无网络连接"
            else when (ni.type) {
                ConnectivityManager.TYPE_ETHERNET -> "有线网络"
                ConnectivityManager.TYPE_WIFI -> "Wi-Fi"
                else -> ni.typeName
            }
        }
    } catch (ignored: Exception) {
        "未知"
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun fullDiagnostics(probeNetwork: Boolean): JSONObject {
        val ctx = App.ctx()
        val pb = snapshot()
        val net = JSONObject().put("type", networkKind(ctx)).put("localService", "")
        if (probeNetwork) {
            net.put("probed", true)
                .put("upstream", probeEndpoint("https://api5-normal-sinfonlinea.fqnovel.com/"))
                .put("update", probeEndpoint("https://update.pengfei.ink/api/v1/core/check"))
        } else net.put("probed", false)

        val mem = JSONObject()
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mi = ActivityManager.MemoryInfo()
            if (am != null) {
                am.getMemoryInfo(mi)
                mem.put("sysAvailMb", mi.availMem / 1048576.0)
                    .put("sysTotalMb", mi.totalMem / 1048576.0)
                    .put("lowMemory", mi.lowMemory)
            }
        } catch (ignored: Exception) {
        }
        val rt = Runtime.getRuntime()
        mem.put("heapUsedMb", (rt.totalMemory() - rt.freeMemory()) / 1048576.0)
            .put("heapMaxMb", rt.maxMemory() / 1048576.0)
        try {
            val sf = StatFs(ctx.filesDir.absolutePath)
            mem.put("diskAvailMb", sf.availableBytes / 1048576L)
        } catch (ignored: Exception) {
        }
        mem.put("videoCacheMb", VideoCache.usedBytes(ctx) / 1048576.0)
        mem.put("imageCacheMb", ImageLoader.diskBytes() / 1048576.0)

        val perf = JSONObject()
        perf.put("cpuCores", rt.availableProcessors())
            .put("abi", if (Build.SUPPORTED_ABIS.isNotEmpty()) Build.SUPPORTED_ABIS[0] else "unknown")
        try {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            val display: Display? = wm?.defaultDisplay
            if (display != null) {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION")
                display.getRealMetrics(dm)
                perf.put("screen", "${dm.widthPixels}x${dm.heightPixels}")
                    .put("refreshHz", Math.round(display.refreshRate * 10f) / 10.0)
            }
        } catch (ignored: Exception) {
        }
        perf.put("model", Build.MANUFACTURER + " " + Build.MODEL)
        perf.put("android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")

        return JSONObject()
            .put("network", net).put("memory", mem).put("performance", perf).put("playback", pb)
    }
}
