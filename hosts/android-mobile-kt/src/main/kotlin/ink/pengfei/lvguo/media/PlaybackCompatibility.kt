package ink.pengfei.lvguo.media

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import ink.pengfei.lvguo.App
import java.util.Locale

/** 每台设备的解码策略：先按能力表筛一遍，再用真实播放结果确认。 */
object PlaybackCompatibility {
    const val RUNG_MEDIA3 = 0
    const val RUNG_MEDIA3_720 = 1
    const val RUNG_LAST = RUNG_MEDIA3_720

    private const val FAIL_TTL_MS = 30L * 60 * 1000
    private const val RUNG_TTL_MS = 30L * 60 * 1000

    private fun profile(): String = Build.FINGERPRINT + ":media3-1.5.1-v23-hevc-hw-sw-fallback"

    @JvmStatic
    fun initialize() {
        if ("1080p-default-v2" != App.prefs().getString("quality_default_profile", "")) {
            App.prefs().edit().putString("quality", "1080p")
                .putString("quality_default_profile", "1080p-default-v2").apply()
        }
        val current = profile()
        if (current == App.prefs().getString("decode_profile", "")) {
            if (!App.prefs().contains("decode_rung")) {
                App.prefs().edit().putInt("decode_rung", RUNG_MEDIA3).apply()
            }
            return
        }
        var supported = false
        var hardware = false
        var software = false
        var hardwareName = ""
        try {
            for (codec in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (codec.isEncoder) continue
                var hevc = false
                for (type in codec.supportedTypes) {
                    if ("video/hevc".equals(type, ignoreCase = true)) { hevc = true; break }
                }
                if (!hevc) continue
                if (!isHardware(codec)) { software = true; continue }
                hardware = true
                hardwareName = codec.name
                try {
                    val video = codec.getCapabilitiesForType("video/hevc").videoCapabilities
                    if (video != null && video.areSizeAndRateSupported(1080, 1920, 30.0)) supported = true
                } catch (ignored: Exception) {
                }
            }
        } catch (ignored: Exception) {
        }
        App.prefs().edit().putString("decode_profile", current).putInt("decode_1080", 0)
            .putInt("decode_rung", RUNG_MEDIA3).apply()
        PlaybackDiagnostics.event(
            "capability_screen",
            (if (hardware) "hardware HEVC advertised" else if (software) "software HEVC advertised" else "no HEVC decoder advertised") +
                "; " + (if (supported) "1080P candidate" else "default 720P") +
                (if (hardwareName.isEmpty()) "" else " ($hardwareName)") +
                "; Media3 HEVC hardware-first with software fallback"
        )
    }

    /** 软解码器的名字特征（API 29 以前没有 isSoftwareOnly）。 */
    @JvmStatic
    fun isSoftware(name: String?): Boolean {
        if (name == null) return false
        val n = name.lowercase(Locale.US)
        return n.startsWith("omx.google.") || n.startsWith("c2.android.") ||
            n.startsWith("omx.ffmpeg.") || n.startsWith("c2.ffmpeg.") ||
            n.contains(".sw.") || n.endsWith(".sw")
    }

    @JvmStatic
    fun isSoftware(codec: MediaCodecInfo?): Boolean {
        if (codec == null) return true
        if (Build.VERSION.SDK_INT >= 29) try { return codec.isSoftwareOnly } catch (ignored: RuntimeException) {}
        return isSoftware(codec.name)
    }

    @JvmStatic
    fun isHardware(codec: MediaCodecInfo?): Boolean {
        if (codec == null || isSoftware(codec)) return false
        if (Build.VERSION.SDK_INT >= 29) try { return codec.isHardwareAccelerated } catch (ignored: RuntimeException) {}
        return true
    }

    /** 真实出画确认：清掉所有临时降级。 */
    @JvmStatic
    fun confirmed() {
        val degraded = App.prefs().getInt("decode_1080", 0) != 0 || App.prefs().getInt("decode_rung", RUNG_MEDIA3) != RUNG_MEDIA3
        if (degraded) {
            App.prefs().edit().putInt("decode_1080", 1).putInt("decode_rung", RUNG_MEDIA3)
                .remove("decode_rung_at").remove("decode_1080_at").apply()
            PlaybackDiagnostics.event("1080_confirmed", "decoding succeeded at 1080P")
        }
    }

    @JvmStatic
    fun maxShortSide(): Int {
        if (App.prefs().getInt("decode_1080", 0) >= 0) return 1080
        if (System.currentTimeMillis() - App.prefs().getLong("decode_1080_at", 0) > FAIL_TTL_MS) {
            App.prefs().edit().putInt("decode_1080", 0).remove("decode_1080_at").apply()
            return 1080
        }
        return 720
    }

    @JvmStatic
    fun failed() {
        App.prefs().edit().putInt("decode_1080", -1).putLong("decode_1080_at", System.currentTimeMillis()).apply()
        PlaybackDiagnostics.event("1080_unavailable", "compatibility playback failed; capped at 720P temporarily")
    }

    @JvmStatic
    fun startRung(): Int {
        val rung = Math.max(0, Math.min(RUNG_LAST, App.prefs().getInt("decode_rung", RUNG_MEDIA3)))
        if (rung > RUNG_MEDIA3 && System.currentTimeMillis() - App.prefs().getLong("decode_rung_at", 0) > RUNG_TTL_MS) {
            App.prefs().edit().putInt("decode_rung", RUNG_MEDIA3).apply()
            PlaybackDiagnostics.event("decode_rung_expired", label(rung))
            return RUNG_MEDIA3
        }
        return rung
    }

    @JvmStatic
    fun rungWorked(rung: Int) {
        if (rung > startRung()) {
            App.prefs().edit().putInt("decode_rung", rung).putLong("decode_rung_at", System.currentTimeMillis()).apply()
            PlaybackDiagnostics.event("decode_rung_saved", label(rung))
        }
    }

    @JvmStatic
    fun reset() {
        App.prefs().edit().putInt("decode_rung", RUNG_MEDIA3).putInt("decode_1080", 0).apply()
        PlaybackDiagnostics.event("decode_reset", label(startRung()))
    }

    @JvmStatic
    fun ceiling(rung: Int): Int = if (rung >= RUNG_MEDIA3_720) 720 else 1080

    @JvmStatic
    fun label(rung: Int): String = if (rung == RUNG_MEDIA3_720) "Media3 解码 · 最高 720P" else "Media3 解码"
}
