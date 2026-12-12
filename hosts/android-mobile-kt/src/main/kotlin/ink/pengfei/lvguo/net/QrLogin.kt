package ink.pengfei.lvguo.net

import android.util.Base64
import ink.pengfei.lvguo.core.CoreBridge
import org.json.JSONObject
import java.util.Locale

/** 红果扫码登录外观类（委托给 CoreBridge）。 */
class QrLogin {
    enum class State { WAITING, SCANNED, CONFIRMED, EXPIRED, CANCELED }

    private var token = ""
    @JvmField var image: ByteArray? = null
    @JvmField var expiresAt = 0L
    /** 与本次二维码同一会话的「确认登录」授权页地址（带 token，红果 App 内打开即可确认）。 */
    @JvmField var open = ""

    @Throws(Exception::class)
    fun start() {
        val data = CoreBridge.call("login.qr.start", null) ?: return
        token = data.optString("token")
        open = data.optString("open")
        val qr = data.optString("qr")
        val comma = qr.indexOf(',')
        val b64 = if (qr.startsWith("data:") && comma > 0) qr.substring(comma + 1) else qr
        image = Base64.decode(b64, Base64.DEFAULT)
        expiresAt = data.optLong("expiresAt", System.currentTimeMillis() + 120_000L)
    }

    @Throws(Exception::class)
    fun poll(): State {
        val data = CoreBridge.call("login.qr.poll", JSONObject().put("token", token)) ?: return State.WAITING
        return when (data.optString("state", "waiting").lowercase(Locale.US)) {
            "expired" -> State.EXPIRED
            "canceled" -> State.CANCELED
            "scanned" -> State.SCANNED
            "confirmed" -> { Session.markLoggedInFromCore(); State.CONFIRMED }
            else -> State.WAITING
        }
    }
}
