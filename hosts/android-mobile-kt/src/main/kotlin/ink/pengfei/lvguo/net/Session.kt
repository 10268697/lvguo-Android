package ink.pengfei.lvguo.net

import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.core.CoreBridge
import org.json.JSONObject

/** TV 端账号会话视图（状态由单一 liblvguo_core.so 托管，Java 层仅保留内存镜像与 UI 监听）。 */
object Session {
    private const val KEY_PROFILE = "acct_profile"
    private const val KEY_LOGGED_IN = "acct_logged_in"
    private const val KEY_EXPIRED = "acct_expired"

    @Volatile private var loggedIn = false
    @Volatile private var daysLeft = 90
    @Volatile private var generation = 1L
    private var profile: Profile? = null
    private val listeners = mutableListOf<Runnable>()

    init {
        try {
            loggedIn = App.prefs() != null && App.prefs().getBoolean(KEY_LOGGED_IN, false)
        } catch (ignored: Throwable) {}
    }

    @JvmStatic
    fun generation(): Long = generation

    /** 账号资料实体。 */
    class Profile {
        @JvmField var uid = ""
        @JvmField var name = ""
        @JvmField var avatar = ""
        @JvmField var cover = ""
        @JvmField var coverColor = ""
        @JvmField var signature = ""
        @JvmField var vip = false
        @JvmField var vipExpire = 0L
        @JvmField var gender = 0
        @JvmField var watchMs = 0L
        @JvmField var activeDays = 0

        fun toJson(): JSONObject {
            val o = JSONObject()
            try {
                o.put("uid", uid).put("name", name).put("avatar", avatar)
                    .put("cover", cover).put("coverColor", coverColor)
                    .put("signature", signature).put("vip", vip)
                    .put("vipExpire", vipExpire).put("gender", gender)
                    .put("watchMs", watchMs).put("activeDays", activeDays)
            } catch (ignored: Exception) {}
            return o
        }

        companion object {
            @JvmStatic
            fun from(o: JSONObject?): Profile {
                val p = Profile()
                if (o == null) return p
                p.uid = o.optString("uid")
                p.name = o.optString("name")
                p.avatar = o.optString("avatar")
                p.cover = o.optString("cover")
                p.coverColor = o.optString("coverColor")
                p.signature = o.optString("signature")
                p.vip = o.optBoolean("vip")
                p.vipExpire = o.optLong("vipExpire")
                p.gender = o.optInt("gender")
                p.watchMs = o.optLong("watchMs")
                p.activeDays = o.optInt("activeDays")
                return p
            }
        }
    }

    @JvmStatic
    @Synchronized
    fun loggedIn(): Boolean = loggedIn

    @JvmStatic
    @Synchronized
    fun cookieHeader(): String = if (loggedIn) "managed-by-core=1" else ""

    @JvmStatic
    @Synchronized
    fun wasExpired(): Boolean = App.prefs().getBoolean(KEY_EXPIRED, false)

    @JvmStatic
    @Synchronized
    fun daysLeft(): Int = daysLeft

    @JvmStatic
    @Synchronized
    fun profile(): Profile {
        if (profile != null) return profile!!
        profile = try {
            Profile.from(JSONObject(App.prefs().getString(KEY_PROFILE, "{}")))
        } catch (e: Exception) {
            Profile()
        }
        return profile!!
    }

    @JvmStatic
    @Synchronized
    fun setProfile(p: Profile?) {
        profile = p ?: Profile()
        App.prefs().edit().putString(KEY_PROFILE, profile!!.toJson().toString()).apply()
    }

    /** 由 Core 登录动作成功后调用：从核心同步最新账号资料并通知界面刷新。 */
    @JvmStatic
    fun markLoggedInFromCore() {
        val prev: Boolean
        synchronized(this) {
            prev = loggedIn
            loggedIn = true
            if (!prev) generation++
        }
        App.prefs().edit().putBoolean(KEY_LOGGED_IN, true).putBoolean(KEY_EXPIRED, false).apply()
        refreshFromCore()
        if (!prev) notifyListeners()
    }

    /** 从 Core 拉取并同步当前登录态与个人资料。 */
    @JvmStatic
    fun refreshFromCore() {
        val data = CoreBridge.callQuiet("me", null) ?: return
        val nowLogged = data.optBoolean("loggedIn", false)
        val dl = data.optInt("daysLeft", 90)
        val pf = Profile.from(data.optJSONObject("profile"))
        val changed: Boolean
        synchronized(this) {
            changed = loggedIn != nowLogged
            loggedIn = nowLogged
            daysLeft = dl
            if (nowLogged && (pf.name.isNotEmpty() || pf.uid.isNotEmpty())) {
                profile = pf
            } else if (!nowLogged) {
                profile = Profile()
            }
            if (changed) generation++
        }
        App.prefs().edit()
            .putBoolean(KEY_LOGGED_IN, nowLogged)
            .putString(KEY_PROFILE, profile().toJson().toString())
            .apply()
        if (changed) notifyListeners()
    }

    @JvmStatic
    fun begin(unused: Map<String, String>?) { markLoggedInFromCore() }

    @JvmStatic
    fun expire() {
        synchronized(this) {
            loggedIn = false
            generation++
        }
        App.prefs().edit().putBoolean(KEY_LOGGED_IN, false).putBoolean(KEY_EXPIRED, true).apply()
        notifyListeners()
    }

    @JvmStatic
    fun logout() {
        CoreBridge.callQuiet("logout", null)
        synchronized(this) {
            loggedIn = false
            profile = Profile()
            generation++
        }
        App.prefs().edit()
            .putBoolean(KEY_LOGGED_IN, false)
            .putBoolean(KEY_EXPIRED, false)
            .remove(KEY_PROFILE)
            .apply()
        ink.pengfei.lvguo.store.Store.clearAccountData()
        notifyListeners()
    }

    @JvmStatic
    fun listen(r: Runnable) {
        synchronized(listeners) { if (!listeners.contains(r)) listeners.add(r) }
    }

    @JvmStatic
    fun unlisten(r: Runnable) {
        synchronized(listeners) { listeners.remove(r) }
    }

    private fun notifyListeners() {
        val copy: List<Runnable>
        synchronized(listeners) { copy = ArrayList(listeners) }
        for (r in copy) {
            try { r.run() } catch (ignored: RuntimeException) {}
        }
    }
}
