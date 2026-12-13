package ink.pengfei.lvguo.ui

/** 首页/登录页首帧信号：启动页据此决定是否需要展示开屏动画。 */
object StartupGate {
    fun interface Listener {
        fun onDrawn()
    }

    private val lock = Any()
    @Volatile private var drawn = false
    private var listener: Listener? = null

    @JvmStatic
    fun reset() {
        synchronized(lock) {
            drawn = false
            listener = null
        }
    }

    @JvmStatic
    fun watch(l: Listener) {
        val notify: Boolean
        synchronized(lock) {
            listener = l
            notify = drawn
            if (notify) listener = null
        }
        if (notify) l.onDrawn()
    }

    @JvmStatic
    fun clear(l: Listener) {
        synchronized(lock) {
            if (listener === l) listener = null
        }
    }

    @JvmStatic
    fun drawn() {
        val l: Listener?
        synchronized(lock) {
            if (drawn) return
            drawn = true
            l = listener
            listener = null
        }
        l?.onDrawn()
    }
}
