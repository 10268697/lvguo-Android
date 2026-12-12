package ink.pengfei.lvguo.net

import ink.pengfei.lvguo.core.CoreBridge
import org.json.JSONObject
import java.io.IOException
import java.util.LinkedHashMap

/** 手机号验证码登录外观类（全部委托给 CoreBridge，不再内嵌账密签名算法）。 */
class PhoneLogin {
    class Mfa(number: String?, content: String?) {
        @JvmField val number: String = number ?: ""
        @JvmField val content: String = content ?: ""
    }

    class MfaRequired(@JvmField val mfa: Mfa) : IOException("需要短信验证")
    class MfaPending : IOException("等待确认短信")

    @Volatile
    private var sessionId = ""

    companion object {
        @JvmStatic
        fun validCN(phone: String?): Boolean = phone != null && phone.trim().matches("^1[3-9]\\d{9}$".toRegex())
    }

    /** 后台静默预热底层设备注册态（保留异步调用兼容）。 */
    fun warmDevice() {}

    @Throws(Exception::class)
    fun sendCode(phone: String?) {
        val p = JSONObject().put("phone", phone?.trim() ?: "")
        if (sessionId.isNotEmpty()) p.put("sessionId", sessionId)
        val res = CoreBridge.call("login.phone.send", p)
        if (res != null) sessionId = res.optString("sessionId", sessionId)
    }

    @Throws(Exception::class)
    fun smsLogin(phone: String?, code: String?): MutableMap<String, String> {
        val res = CoreBridge.call(
            "login.phone.login",
            JSONObject()
                .put("sessionId", sessionId)
                .put("phone", phone?.trim() ?: "")
                .put("code", code?.trim() ?: "")
        ) ?: throw IOException("登录响应为空")
        return handleOutcome(res)
    }

    @Throws(Exception::class)
    fun verifyMfa(): MutableMap<String, String> {
        val res = CoreBridge.call(
            "login.phone.verify",
            JSONObject().put("sessionId", sessionId)
        ) ?: throw IOException("验证响应为空")
        return handleOutcome(res)
    }

    fun cancelMfa() { sessionId = "" }

    @Throws(Exception::class)
    private fun handleOutcome(res: JSONObject): MutableMap<String, String> {
        when (res.optString("status", "")) {
            "mfa" -> throw MfaRequired(Mfa(res.optString("number"), res.optString("content")))
            "pending" -> throw MfaPending()
        }
        Session.markLoggedInFromCore()
        return LinkedHashMap()
    }
}
