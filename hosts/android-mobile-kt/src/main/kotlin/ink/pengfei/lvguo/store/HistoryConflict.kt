package ink.pengfei.lvguo.store

/** Resolves a local pending play against the same series in cloud history. */
internal object HistoryConflict {
    @JvmStatic
    fun keepPending(pending: Boolean, localTime: Long, cloudTime: Long): Boolean =
        pending && localTime >= cloudTime

    @JvmStatic
    fun deletedAfterLocal(localTime: Long, deletedTime: Long): Boolean =
        deletedTime > 0 && deletedTime >= localTime

    @JvmStatic
    fun queryDeletion(pending: Boolean, seenInCloud: Boolean): Boolean = pending && seenInCloud

    @JvmStatic
    fun confirmsProgress(
        submittedAt: Long, episode: Int, position: Int, vid: String?,
        cloudTime: Long, cloudEpisode: Int, cloudPosition: Int, cloudVid: String?,
    ): Boolean = submittedAt > 0 && cloudTime >= submittedAt - 1000L && episode == cloudEpisode &&
            (cloudVid.isNullOrEmpty() || cloudVid == vid) &&
            Math.abs(cloudPosition.toLong() - position.toLong()) <= 5000L
}
