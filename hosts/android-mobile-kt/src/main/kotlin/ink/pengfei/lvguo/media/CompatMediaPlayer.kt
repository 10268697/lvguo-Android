package ink.pengfei.lvguo.media

import android.content.Context
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.view.SurfaceHolder
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** Alternate extraction/decoder backend using the existing decrypted sources and controls. */
class CompatMediaPlayer(context: Context) : MediaPlayer() {
    // MediaPlayer 的构造函数会通过 TimeProvider 回调 getCurrentPosition，此时子类字段尚未赋值。
    private lateinit var backend: ExoPlayer
    private var ready = false
    private var released = false
    private var pendingSeek = false
    private var frameSeen = false
    private var frameNotified = false
    private var initialPositionMs = 0L
    private var holder: SurfaceHolder? = null
    private var preparedListener: OnPreparedListener? = null
    private var completionListener: OnCompletionListener? = null
    private var errorListener: OnErrorListener? = null
    private var infoListener: OnInfoListener? = null
    private var seekListener: OnSeekCompleteListener? = null
    private var sizeListener: OnVideoSizeChangedListener? = null
    private var bufferListener: OnBufferingUpdateListener? = null
    private var episodeTransitionListener: EpisodeTransitionListener? = null
    private var performanceListener: PerformanceListener? = null
    private var lagWindowStartMs = 0L
    private var lastLagNotifyMs = 0L
    private var lastDropLogAt = 0L
    private var lastOffsetLogAt = 0L
    private var lagWindowDropped = 0
    private var lateReports = 0

    interface EpisodeTransitionListener {
        fun onTransition(mediaId: String, oldPositionMs: Int, completed: Boolean)
    }

    /** 持续掉帧/迟到帧信号：用于区分「能播但解码跟不上」与硬解码失败。 */
    interface PerformanceListener {
        fun onVideoLag(droppedFrames: Int, windowMs: Long, averageOffsetUs: Long)
    }

    init {
        LIVE.incrementAndGet()
        val renderers = androidx.media3.exoplayer.DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(MediaCodecSelector { mime, secure, tunneling ->
                val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling).toMutableList()
                if (MimeTypes.VIDEO_H265 != mime) return@MediaCodecSelector codecs
                val hardware = codecs.filter {
                    it.hardwareAccelerated && !it.softwareOnly && !PlaybackCompatibility.isSoftware(it.name)
                }.toMutableList()
                if (hardware.isEmpty()) codecs else hardware
            })
        backend = ExoPlayer.Builder(context, renderers)
            .setLoadControl(
                androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(5000, 15000, 500, 1000).build()
            ).build()
        backend.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime, decoderName: String,
                initializedTimestampMs: Long, initializationDurationMs: Long,
            ) {
                PlaybackDiagnostics.event("compat_decoder", decoderName)
            }

            override fun onAudioPositionAdvancing(
                eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long,
            ) {
                PlaybackDiagnostics.event(
                    "compat_audio_clock",
                    "playoutStartSystemMs=$playoutStartSystemTimeMs eventRealtimeMs=${eventTime.realtimeMs} positionMs=${backend.currentPosition}"
                )
            }

            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime, bufferSize: Int,
                bufferSizeMs: Long, elapsedSinceLastFeedMs: Long,
            ) {
                PlaybackDiagnostics.event(
                    "compat_audio_underrun",
                    "bufferBytes=$bufferSize bufferMs=$bufferSizeMs feedGapMs=$elapsedSinceLastFeedMs positionMs=${backend.currentPosition}"
                )
            }

            override fun onVideoFrameProcessingOffset(
                eventTime: AnalyticsListener.EventTime, totalProcessingOffsetUs: Long, frameCount: Int,
            ) {
                if (frameCount <= 0) return
                val averageOffsetUs = totalProcessingOffsetUs / frameCount
                val now = android.os.SystemClock.elapsedRealtime()
                if (averageOffsetUs >= 50_000L && now - lastOffsetLogAt >= 10_000L) {
                    lastOffsetLogAt = now
                    PlaybackDiagnostics.event(
                        "compat_video_late_frames",
                        "averageOffsetUs=$averageOffsetUs frameCount=$frameCount positionMs=${backend.currentPosition}"
                    )
                }
                if (!readyForLagMetrics()) { lateReports = 0; return }
                if (averageOffsetUs >= LATE_FRAME_OFFSET_US) {
                    lateReports++
                    if (lateReports >= 3) lagSignal(0, 0, averageOffsetUs)
                } else lateReports = 0
            }

            override fun onDroppedVideoFrames(
                eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long,
            ) {
                if (droppedFrames <= 0) return
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastDropLogAt >= 5_000L) {
                    lastDropLogAt = now
                    PlaybackDiagnostics.event(
                        "compat_dropped_frames",
                        "count=$droppedFrames elapsedMs=$elapsedMs positionMs=${backend.currentPosition}"
                    )
                }
                if (droppedFrames >= 12 && elapsedMs <= 1500) info(MEDIA_INFO_VIDEO_TRACK_LAGGING)
                if (!readyForLagMetrics()) { resetLagWindow(); return }
                if (lagWindowStartMs == 0L || now - lagWindowStartMs > LAG_WINDOW_MS) {
                    lagWindowStartMs = now
                    lagWindowDropped = 0
                }
                lagWindowDropped += droppedFrames
                if (lagWindowDropped >= LAG_DROP_LIMIT) lagSignal(lagWindowDropped, now - lagWindowStartMs, 0)
            }
        })
        backend.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (released) return
                if (state != Player.STATE_READY) resetLagWindow()
                android.util.Log.i("TVPlayback", "Compatibility state=$state buffered=${backend.bufferedPosition}")
                if (state == Player.STATE_READY) {
                    val wasReady = ready
                    if (!ready) {
                        ready = true
                        preparedListener?.onPrepared(this@CompatMediaPlayer)
                    } else info(MEDIA_INFO_BUFFERING_END)
                    notifyFrame()
                    if (wasReady && pendingSeek) seekFinished()
                    bufferListener?.onBufferingUpdate(this@CompatMediaPlayer, backend.bufferedPercentage)
                } else if (state == Player.STATE_BUFFERING && ready) info(MEDIA_INFO_BUFFERING_START)
                else if (state == Player.STATE_ENDED) completionListener?.onCompletion(this@CompatMediaPlayer)
            }

            override fun onRenderedFirstFrame() {
                if (!frameSeen) {
                    frameSeen = true
                    PlaybackDiagnostics.event(
                        "compat_video_first_frame",
                        "elapsedRealtimeMs=${android.os.SystemClock.elapsedRealtime()} positionMs=${backend.currentPosition}"
                    )
                }
                android.util.Log.i("TVPlayback", "Compatibility rendered frame ready=$ready")
                notifyFrame()
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                sizeListener?.onVideoSizeChanged(this@CompatMediaPlayer, size.width, size.height)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) resetLagWindow()
                if (reason == Player.DISCONTINUITY_REASON_SEEK && backend.playbackState == Player.STATE_READY) seekFinished()
                if (backend.currentMediaItemIndex > 0 &&
                    oldPosition.mediaItemIndex != newPosition.mediaItemIndex &&
                    (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION || reason == Player.DISCONTINUITY_REASON_SEEK)
                ) {
                    frameSeen = false
                    frameNotified = false
                    episodeTransitionListener?.let { listener ->
                        newPosition.mediaItem?.let { item ->
                            listener.onTransition(
                                item.mediaId, Math.max(0, oldPosition.positionMs).toInt(),
                                reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
                            )
                        }
                    }
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                resetLagWindow()
                if (mediaItem != null && backend.currentMediaItemIndex > 0) {
                    frameSeen = false
                    frameNotified = false
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (released) return
                PlaybackDiagnostics.event("compat_error", "${error.errorCodeName}: ${error.message}")
                if (error.errorCode >= 4000 && error.errorCode < 5000) {
                    errorListener?.onError(this@CompatMediaPlayer, MEDIA_ERROR_UNSUPPORTED, error.errorCode)
                } else {
                    errorListener?.onError(this@CompatMediaPlayer, MEDIA_ERROR_IO, error.errorCode)
                }
            }
        })
    }

    private fun readyForLagMetrics(): Boolean =
        !released && frameSeen && backend.playbackState == Player.STATE_READY && backend.isPlaying

    private fun resetLagWindow() {
        lagWindowStartMs = 0; lagWindowDropped = 0; lateReports = 0
    }

    private fun lagSignal(droppedFrames: Int, windowMs: Long, averageOffsetUs: Long) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastLagNotifyMs < LAG_NOTIFY_COOLDOWN_MS) return
        lastLagNotifyMs = now
        resetLagWindow()
        performanceListener?.onVideoLag(droppedFrames, windowMs, averageOffsetUs)
    }

    private fun info(what: Int) {
        if (!released) infoListener?.onInfo(this, what, 0)
    }

    private fun notifyFrame() {
        if (ready && frameSeen && !frameNotified) {
            frameNotified = true
            info(MEDIA_INFO_VIDEO_RENDERING_START)
        }
    }

    private fun seekFinished() {
        if (!pendingSeek) return
        pendingSeek = false
        seekListener?.onSeekComplete(this)
    }

    override fun setOnPreparedListener(listener: OnPreparedListener?) { preparedListener = listener }
    override fun setOnCompletionListener(listener: OnCompletionListener?) { completionListener = listener }
    override fun setOnErrorListener(listener: OnErrorListener?) { errorListener = listener }
    override fun setOnInfoListener(listener: OnInfoListener?) { infoListener = listener }
    override fun setOnSeekCompleteListener(listener: OnSeekCompleteListener?) { seekListener = listener }
    override fun setOnVideoSizeChangedListener(listener: OnVideoSizeChangedListener?) { sizeListener = listener }
    override fun setOnBufferingUpdateListener(listener: OnBufferingUpdateListener?) { bufferListener = listener }

    override fun setDataSource(path: String) { setDataSource(path, path) }

    fun setDataSource(path: String, mediaId: String) {
        backend.setMediaItem(
            MediaItem.Builder().setUri(Uri.fromFile(File(path))).setMediaId(mediaId).build()
        )
    }

    override fun setDataSource(source: MediaDataSource) { setDataSource(source, "current") }

    fun setDataSource(source: MediaDataSource, mediaId: String) { backend.setMediaSource(sourceFor(source, mediaId)) }

    private fun sourceFor(source: MediaDataSource, mediaId: String): MediaSource {
        val factory = DataSource.Factory {
            object : DataSource {
                private var position = 0L
                private var uri: Uri? = null
                override fun addTransferListener(listener: TransferListener) {}
                override fun open(dataSpec: DataSpec): Long {
                    position = dataSpec.position
                    uri = dataSpec.uri
                    return source.size - position
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (length == 0) return 0
                    val read = source.readAt(position, buffer, offset, length)
                    if (read > 0) position += read.toLong()
                    return read
                }
                override fun getUri(): Uri? = uri
                override fun close() {}
            }
        }
        val item = MediaItem.Builder()
            .setMediaId(mediaId)
            .setUri(Uri.parse("lvguo://decrypted/" + Uri.encode(mediaId)))
            .setMimeType(MimeTypes.VIDEO_MP4).build()
        return ProgressiveMediaSource.Factory(factory)
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(1))
            .createMediaSource(item)
    }

    /** 保活换集：替换媒体源但不释放播放器，旧画面留屏直到新首帧。 */
    fun replaceSource(source: MediaDataSource, mediaId: String) {
        if (released) return
        resetForReplacement()
        backend.setVolume(0f)
        backend.setMediaSource(sourceFor(source, mediaId))
        backend.prepare()
    }

    fun replaceSource(path: String, mediaId: String) {
        if (released) return
        resetForReplacement()
        backend.setVolume(0f)
        backend.setMediaItem(MediaItem.Builder().setUri(Uri.fromFile(File(path))).setMediaId(mediaId).build())
        backend.prepare()
    }

    private fun resetForReplacement() {
        initialPositionMs = 0
        ready = false
        pendingSeek = false
        frameSeen = false
        frameNotified = false
        resetLagWindow()
    }

    val currentMediaId: String?
        get() = backend.currentMediaItem?.mediaId

    fun isReleased(): Boolean = released

    fun setEpisodeTransitionListener(listener: EpisodeTransitionListener?) { episodeTransitionListener = listener }
    fun setPerformanceListener(listener: PerformanceListener?) { performanceListener = listener }

    fun appendNextDataSource(source: MediaDataSource, mediaId: String): Boolean {
        if (released || backend.mediaItemCount != 1) return false
        backend.addMediaSource(sourceFor(source, mediaId))
        return true
    }

    fun appendNextFile(file: File?, mediaId: String): Boolean {
        if (released || backend.mediaItemCount != 1 || file == null || !file.isFile) return false
        backend.addMediaItem(MediaItem.Builder().setUri(Uri.fromFile(file)).setMediaId(mediaId).build())
        return true
    }

    fun hasQueuedEpisode(): Boolean = !released && backend.mediaItemCount > backend.currentMediaItemIndex + 1

    fun advanceToNextEpisode() { if (hasQueuedEpisode()) backend.seekToNextMediaItem() }

    fun removeQueuedEpisodes() {
        if (released) return
        val first = backend.currentMediaItemIndex + 1
        if (first < backend.mediaItemCount) backend.removeMediaItems(first, backend.mediaItemCount)
    }

    fun removePlayedEpisodes() {
        if (released) return
        val current = backend.currentMediaItemIndex
        if (current > 0) backend.removeMediaItems(0, current)
    }

    override fun setDisplay(surface: SurfaceHolder?) {
        holder = surface
        backend.setVideoSurfaceHolder(surface)
    }

    override fun setScreenOnWhilePlaying(enabled: Boolean) {
        holder?.setKeepScreenOn(enabled)
    }

    fun setInitialPosition(ms: Long) { initialPositionMs = Math.max(0L, ms) }

    override fun prepareAsync() {
        resetLagWindow()
        backend.setVolume(0f)
        if (initialPositionMs > 0) {
            backend.seekTo(initialPositionMs)
            initialPositionMs = 0
        }
        backend.prepare()
        backend.play()
    }

    override fun start() { backend.play() }
    override fun pause() { backend.pause() }
    override fun stop() { backend.stop() }

    override fun isPlaying(): Boolean =
        ::backend.isInitialized && !released && backend.playWhenReady && backend.playbackState != Player.STATE_ENDED

    override fun getDuration(): Int {
        if (!::backend.isInitialized) return 0
        val duration = backend.duration
        return if (duration == C.TIME_UNSET) 0 else Math.min(Integer.MAX_VALUE.toLong(), duration).toInt()
    }

    // MediaPlayer's constructor calls getCurrentPosition before this subclass is initialized.
    override fun getCurrentPosition(): Int =
        if (!::backend.isInitialized) 0 else Math.min(Integer.MAX_VALUE.toLong(), backend.currentPosition).toInt()

    override fun getVideoWidth(): Int = if (::backend.isInitialized) backend.videoSize.width else 0
    override fun getVideoHeight(): Int = if (::backend.isInitialized) backend.videoSize.height else 0

    override fun seekTo(milliseconds: Int) { seekTo(milliseconds.toLong(), SEEK_CLOSEST) }

    override fun seekTo(milliseconds: Long, mode: Int) {
        pendingSeek = true
        backend.setSeekParameters(when (mode) {
            SEEK_PREVIOUS_SYNC -> SeekParameters.PREVIOUS_SYNC
            SEEK_NEXT_SYNC -> SeekParameters.NEXT_SYNC
            SEEK_CLOSEST_SYNC -> SeekParameters.CLOSEST_SYNC
            else -> SeekParameters.EXACT
        })
        backend.seekTo(Math.max(0, milliseconds))
    }

    override fun setVolume(leftVolume: Float, rightVolume: Float) {
        backend.setVolume((leftVolume + rightVolume) / 2f)
    }

    override fun setPlaybackParams(params: PlaybackParams) {
        backend.playbackParameters = PlaybackParameters(params.speed, params.pitch)
    }

    override fun getPlaybackParams(): PlaybackParams {
        val p = backend.playbackParameters
        return PlaybackParams().setSpeed(p.speed).setPitch(p.pitch)
    }

    override fun reset() {
        if (!released) {
            backend.stop()
            backend.clearMediaItems()
            ready = false
            pendingSeek = false
            frameSeen = false
            frameNotified = false
        }
    }

    override fun release() {
        if (released) return
        released = true
        LIVE.decrementAndGet()
        holder?.setKeepScreenOn(false)
        try { backend.release() } catch (ignored: Throwable) {}
        try { super.release() } catch (ignored: Throwable) {}
    }

    companion object {
        private const val LAG_WINDOW_MS = 10_000L
        private const val LAG_NOTIFY_COOLDOWN_MS = 30_000L
        private const val LATE_FRAME_OFFSET_US = 80_000L
        private const val LAG_DROP_LIMIT = 20
        private val LIVE = AtomicInteger()

        @JvmStatic
        fun liveCount(): Int = LIVE.get()
    }
}
