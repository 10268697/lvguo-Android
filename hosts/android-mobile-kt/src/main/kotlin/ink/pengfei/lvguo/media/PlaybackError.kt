package ink.pengfei.lvguo.media

import android.content.Context
import android.net.ConnectivityManager
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.UnknownHostException
import java.util.Locale
import javax.net.ssl.SSLException

/** 把底层异常归成用户能理解的问题，并决定恢复策略。 */
class PlaybackError private constructor(
    @JvmField val kind: Kind,
    @JvmField val code: String,
    @JvmField val detail: String,
) {
    enum class Kind { OFFLINE, NETWORK, DECODE, UNAVAILABLE, LICENSE, SERIES }

    /** A player/codec callback identified a decoder failure explicitly. */
    class DecoderFailure(message: String) : IOException(message)

    companion object {
        @JvmStatic
        fun of(kind: Kind, cause: Throwable?): PlaybackError =
            PlaybackError(kind, codeFor(kind), cause?.message ?: "")

        /** @param networkSuspect 播放器侧旁证：最近数据流读失败过，或几乎没收到数据。 */
        @JvmStatic
        fun classify(context: Context, cause: Throwable, networkSuspect: Boolean): PlaybackError {
            if (!online(context)) return of(Kind.OFFLINE, cause)
            var kind: Kind? = null
            var t: Throwable? = cause
            while (t != null && kind == null) {
                if (t is DecoderFailure) { kind = Kind.DECODE; break }
                if (t is UnknownHostException || t is ConnectException || t is SocketException ||
                    t is SSLException || t is EOFException ||
                    (t is InterruptedIOException && !(t.message?.contains("取消") == true))
                ) { kind = Kind.NETWORK; break }
                val m = t.message ?: ""
                kind = when {
                    m.contains("HTTP 401") || m.contains("HTTP 403") || m.contains("HTTP 404") ||
                        m.contains("HTTP 410") || m.contains("没有可用播放源") ||
                        m.contains("播放节点为空") || m.contains("没有可播放的剧集") -> Kind.UNAVAILABLE
                    m.contains("密钥") || m.contains("解密") -> Kind.LICENSE
                    m.contains("解码器") || m.contains("解码失败") || m.contains("解码停滞") ||
                        m.lowercase(Locale.US).contains("decoder") -> Kind.DECODE
                    m.contains("HTTP") || m.contains("接口无响应") || m.contains("取播放信息失败") ||
                        m.contains("读取失败") || m.contains("分段") || m.contains("下载") ||
                        m.contains("加载播放源失败") -> Kind.NETWORK
                    else -> kind
                }
                t = t.cause
            }
            return of(kind ?: if (networkSuspect) Kind.NETWORK else Kind.DECODE, cause)
        }

        @JvmStatic
        fun online(context: Context): Boolean = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            val info = cm.activeNetworkInfo
            info != null && info.isConnected
        } catch (ignored: RuntimeException) {
            true
        }

        private fun codeFor(kind: Kind): String = when (kind) {
            Kind.OFFLINE -> "NET-00"
            Kind.NETWORK -> "NET-01"
            Kind.DECODE -> "DEC-01"
            Kind.UNAVAILABLE -> "SRC-01"
            Kind.LICENSE -> "DRM-01"
            Kind.SERIES -> "API-01"
        }
    }

    fun retryWithSameDecoder(): Boolean =
        kind == Kind.NETWORK || kind == Kind.OFFLINE || kind == Kind.LICENSE

    fun title(): String = when (kind) {
        Kind.OFFLINE -> "网络已断开"
        Kind.NETWORK -> "网络不太稳定"
        Kind.DECODE -> "这台设备暂时播放不了本集"
        Kind.UNAVAILABLE -> "本集暂时无法播放"
        Kind.LICENSE -> "播放授权没有通过"
        Kind.SERIES -> "剧集加载失败"
    }

    fun message(): String = when (kind) {
        Kind.OFFLINE -> "网络已断开，恢复后自动继续播放。"
        Kind.NETWORK -> "视频无法连接，请稍后重试。"
        Kind.DECODE -> "多种解码方式与清晰度均无法播放本集。"
        Kind.UNAVAILABLE -> "暂无可用片源。"
        Kind.LICENSE -> "播放授权未通过。"
        Kind.SERIES -> "剧集信息加载失败，请检查网络。"
    }
}
