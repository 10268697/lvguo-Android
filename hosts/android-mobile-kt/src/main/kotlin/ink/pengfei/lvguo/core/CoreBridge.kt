package ink.pengfei.lvguo.core

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.IOException

/**
 * 绿果 Core JNI 统一桥接器。
 *
 * native 方法名与签名保持不变，Kotlin object + @JvmStatic 生成的 JVM 静态方法
 * 与旧 Java 类完全一致，liblvguo_core.so 无需重编。
 */
object CoreBridge {
    private const val TAG = "LvguoCoreBridge"
    const val EXPECTED_ABI_VERSION: Int = 1

    @Volatile
    private var initialized = false

    @Volatile
    private var version: String = ""

    @Volatile
    private var target: String = ""

    @Volatile
    private var mediaBaseUrl: String = ""

    @JvmStatic
    external fun nativeAbiVersion(): Int

    @JvmStatic
    external fun nativeVersion(): String?

    @JvmStatic
    external fun nativeInit(configJson: String): String?

    @JvmStatic
    external fun nativeCall(action: String, paramsJson: String): String?

    @JvmStatic
    external fun nativeShutdown()

    /** 初始化 Core 运行时；失败时安全清理异常热更包。 */
    @JvmStatic
    @Synchronized
    fun init(ctx: Context) {
        if (initialized) return
        // 注意：这里绝不能无条件清空热更包。
        // 冷启动时清空会让「下载热更 → 提示重启 → 重启后热更被删 → 仍跑内置基线 → 再次提示更新」形成死循环。
        // 热更包是否有资格加载，统一由 CoreLoader.ensureLoaded() 判断（版本不新 / 文件不完整 / 连续失败 2 次 / load 异常都会自动清理）。
        CoreLoader.ensureLoaded(ctx)

        val abi = try {
            nativeAbiVersion()
        } catch (err: Throwable) {
            if (CoreLoader.isLoadedFromHot()) CoreLoader.invalidateHot(ctx)
            throw IllegalStateException("Core ABI 读取失败: ${err.message}", err)
        }
        if (abi != EXPECTED_ABI_VERSION) {
            if (CoreLoader.isLoadedFromHot()) CoreLoader.invalidateHot(ctx)
            Log.w(TAG, "Core ABI 不匹配: got=$abi expected=$EXPECTED_ABI_VERSION")
        }

        val cfg = JSONObject()
        try {
            cfg.put("dataDir", ctx.filesDir.absolutePath)
            cfg.put("hostKind", "android-mobile")
            cfg.put("lowMemory", true)
            // 恢复上游官方热更通道（default = update.pengfei.ink）；core_hot 版本较新才覆盖内置基线。
            cfg.put("updateMode", "default")
            cfg.put("customUpdateUrl", "")
            // 手机端首屏秒返：分类列表只串行翻页一轮，其余由宿主续拉补齐。
            val options = JSONObject()
            options.put("categoryMaxRounds", 1)
            cfg.put("options", options)
        } catch (_: Exception) {
        }

        val raw = nativeInit(cfg.toString())
        try {
            val resp = JSONObject(raw ?: "{}")
            if (!resp.optBoolean("ok", false)) {
                Log.e(TAG, resp.optString("error", "Core 初始化失败"))
                return
            }
            resp.optJSONObject("data")?.let { data ->
                version = data.optString("version", "")
                target = data.optString("target", "")
                mediaBaseUrl = data.optString("mediaBaseUrl", "")
            }
            CoreLoader.markHealthy(ctx)
            initialized = true
            Log.i(TAG, "Core 就绪 version=$version target=$target hot=${CoreLoader.isLoadedFromHot()}")
        } catch (e: Exception) {
            Log.e(TAG, "解析 nativeInit 响应失败: $raw", e)
        }
    }

    @JvmStatic
    fun version(): String {
        if (version.isNotEmpty()) return version
        return try {
            if (initialized) nativeVersion().orEmpty() else ""
        } catch (_: Throwable) {
            ""
        }
    }

    @JvmStatic
    fun target(): String = target

    @JvmStatic
    fun mediaBaseUrl(): String = mediaBaseUrl

    /** 执行 Core Action 并解包 data；失败抛 IOException。 */
    @JvmStatic
    @Throws(IOException::class)
    fun call(action: String, params: JSONObject?): JSONObject {
        if (!initialized) throw IOException("核心尚未初始化")
        val raw = nativeCall(action, params?.toString() ?: "{}")
        if (raw.isNullOrEmpty()) throw IOException("核心返回空响应")
        try {
            val obj = JSONObject(raw)
            if (!obj.optBoolean("ok", false)) {
                throw IOException(obj.optString("error", "核心调用失败"))
            }
            return obj.optJSONObject("data") ?: JSONObject()
        } catch (io: IOException) {
            throw io
        } catch (e: Exception) {
            throw IOException("核心响应解析失败: ${e.message}", e)
        }
    }

    /** 静默执行 Core Action，异常返回 null。 */
    @JvmStatic
    fun callQuiet(action: String, params: JSONObject?): JSONObject? = try {
        call(action, params)
    } catch (e: Throwable) {
        Log.w(TAG, "action=$action failed: ${e.message}")
        null
    }

    /** 保存更新通道偏好，供下次冷启动注入 CoreInitConfig。 */
    @JvmStatic
    fun saveUpdateChannelPref(ctx: Context, mode: String?, customUrl: String?) {
        val ed = ctx.getSharedPreferences("lvguo", Context.MODE_PRIVATE).edit()
        if (mode.isNullOrEmpty()) ed.remove("core_update_mode") else ed.putString("core_update_mode", mode)
        if (customUrl.isNullOrEmpty()) ed.remove("core_update_custom_url") else ed.putString("core_update_custom_url", customUrl)
        ed.apply()
    }
}
