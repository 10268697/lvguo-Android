package ink.pengfei.lvguo.media

/** Retry budgets and quality fallback used before showing a terminal playback error. */
object PlaybackRecoveryPolicy {
    const val NETWORK_RETRY_LIMIT = 6
    const val SOURCE_RETRY_LIMIT = 2
    private val RETRY_DELAYS_MS = longArrayOf(750L, 1500L, 3000L, 6000L, 12000L, 20000L)

    /** attempt is one-based and counts retries already scheduled after the first failure. */
    @JvmStatic
    fun retryDelayMs(attempt: Int): Long {
        val index = Math.max(0, Math.min(RETRY_DELAYS_MS.size - 1, attempt - 1))
        return RETRY_DELAYS_MS[index]
    }

    /** Step down through available common renditions without skipping the current episode. */
    @JvmStatic
    fun nextLowerQuality(currentShortSide: Int): Int = when {
        currentShortSide > 720 -> 720
        currentShortSide > 540 -> 540
        currentShortSide > 480 -> 480
        currentShortSide > 360 -> 360
        else -> 0
    }
}
