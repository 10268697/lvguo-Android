package ink.pengfei.lvguo.media

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log
import ink.pengfei.lvguo.model.Gear
import java.util.Locale

/** 按本机实际解码器筛选服务端档位：H.264 优先，其次硬件 H.265。 */
object VideoDecoderSupport {
    private const val TAG = "VideoDecoderSupport"
    private const val MIME_HEVC = MediaFormat.MIMETYPE_VIDEO_HEVC
    @Volatile private var cachedCodecs: Array<MediaCodecInfo>? = null

    @JvmStatic
    fun compatible(gears: List<Gear>?): MutableList<Gear> {
        val out = mutableListOf<Gear>()
        if (gears.isNullOrEmpty()) return out
        val supported = gears.filter { supportedCodec(it) }.toMutableList()
        if (supported.isEmpty()) return out
        val h264 = supported.filter { it.isH264() }.toMutableList()
        if (h264.isNotEmpty()) return h264

        val codecs: Array<MediaCodecInfo> = try {
            cachedCodecs ?: MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.also { cachedCodecs = it }
        } catch (e: Throwable) {
            Log.w(TAG, "Could not inspect decoders; trying the smallest quality", e)
            return smallestQuality(supported)
        }

        val hardware = mutableListOf<MediaCodecInfo>()
        var software = false
        for (codec in codecs) {
            if (codec.isEncoder) continue
            var supportsHevc = false
            for (type in codec.supportedTypes) {
                if (MIME_HEVC.equals(type, ignoreCase = true)) { supportsHevc = true; break }
            }
            if (!supportsHevc) continue
            if (PlaybackCompatibility.isHardware(codec)) hardware.add(codec) else software = true
        }
        if (hardware.isEmpty()) {
            Log.w(TAG, if (software) "No hardware H.265 decoder; trying system software decoder at the smallest quality"
            else "No H.265 decoder advertised; trying the smallest quality")
            return smallestQuality(supported)
        }

        for (gear in supported) {
            if (gear.mainUrl.isNullOrEmpty()) continue
            if (gear.isH265() || gear.codec.isNullOrEmpty()) {
                if (supportsSize(hardware, gear.width, gear.height, gear.fps)) out.add(gear)
                else Log.i(TAG, String.format(Locale.US, "Skipping unsupported H.265 quality %s (%dx%d)",
                    gear.definition, gear.width, gear.height))
            } else out.add(gear)
        }
        if (out.isEmpty()) {
            Log.w(TAG, "No advertised H.265 size matched; trying the smallest quality")
            return smallestQuality(supported)
        }
        return out
    }

    private fun smallestQuality(gears: List<Gear>?): MutableList<Gear> {
        val out = mutableListOf<Gear>()
        var smallest: Gear? = null
        if (gears != null) {
            for (gear in gears) {
                if (!supportedCodec(gear) || gear.mainUrl.isNullOrEmpty()) continue
                val side = gear.shortSide()
                if (smallest == null || (side > 0 && (smallest!!.shortSide() <= 0 || side < smallest!!.shortSide()))) smallest = gear
            }
        }
        if (smallest != null) out.add(smallest)
        return out
    }

    private fun supportedCodec(gear: Gear): Boolean = !gear.isProprietary()

    private fun supportsSize(decoders: List<MediaCodecInfo>, width: Int, height: Int, fps: Float): Boolean {
        if (width <= 0 || height <= 0) return true
        for (codec in decoders) {
            try {
                val video = codec.getCapabilitiesForType(MIME_HEVC).videoCapabilities
                if (video != null && (if (fps > 0) video.areSizeAndRateSupported(width, height, fps.toDouble())
                    else video.isSizeSupported(width, height))) return true
            } catch (e: Throwable) {
                Log.d(TAG, "Incomplete H.265 capabilities for ${codec.name}", e)
            }
        }
        return false
    }
}
