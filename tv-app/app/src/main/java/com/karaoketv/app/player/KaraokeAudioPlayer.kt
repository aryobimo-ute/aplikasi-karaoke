package com.karaoketv.app.player

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.pow

@OptIn(UnstableApi::class)
class KaraokeAudioPlayer(context: Context) {

    private val centerCancelProcessor = CenterCancelAudioProcessor()

    private val renderersFactory = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean
        ): AudioSink {
            return DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(centerCancelProcessor))
                .build()
        }
    }

    val exoPlayer: ExoPlayer = ExoPlayer.Builder(context, renderersFactory).build()
    private val vocalsPlayer: ExoPlayer = ExoPlayer.Builder(context).build()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _isHdAiMode = MutableStateFlow(false)
    val isHdAiMode: StateFlow<Boolean> = _isHdAiMode.asStateFlow()

    private val _pitchSemitones = MutableStateFlow(0)
    val pitchSemitones: StateFlow<Int> = _pitchSemitones.asStateFlow()

    private val _vocalGuideVolume = MutableStateFlow(0f)
    val vocalGuideVolume: StateFlow<Float> = _vocalGuideVolume.asStateFlow()

    val isDesiredPlaying: Boolean
        get() = shouldPlayWhenReady

    private var hasVocalsLoaded: Boolean = false
    private var awaitingInitialReady: Boolean = false
    private var shouldPlayWhenReady: Boolean = false
    private var pendingInitialSeekMs: Long = 0L
    private var lastVocalsSyncElapsedMs: Long = 0L
    private var onTrackEndedListener: (() -> Unit)? = null

    init {
        exoPlayer.volume = 1.0f
        vocalsPlayer.volume = 0.0f

        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!shouldPlayWhenReady) {
                    _isPlaying.value = false
                } else if (isPlaying || exoPlayer.playbackState == Player.STATE_BUFFERING) {
                    _isPlaying.value = true
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    maybeStartSynchronizedPlayback()
                } else if (playbackState == Player.STATE_ENDED) {
                    shouldPlayWhenReady = false
                    _isPlaying.value = false
                    onTrackEndedListener?.invoke()
                }
            }
        })

        // Gracefully ignore missing vocals stem (e.g., 404 or fallback mode) without crashing main playback
        vocalsPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    maybeStartSynchronizedPlayback()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Vocals stem unavailable, disabling vocal guide for current track: ${error.message}")
                hasVocalsLoaded = false
                vocalsPlayer.playWhenReady = false
                vocalsPlayer.stop()
                vocalsPlayer.clearMediaItems()
                maybeStartSynchronizedPlayback()
            }
        })
    }

    fun setOnTrackEndedListener(listener: () -> Unit) {
        onTrackEndedListener = listener
    }

    private fun buildLockedParams(semitones: Int): PlaybackParameters {
        val pitchFactor = 2.0.pow(semitones.coerceIn(-6, 6) / 12.0).toFloat()
        // Explicitly lock speed = 1.0f so tempo never accelerates when changing pitch or tracks
        return PlaybackParameters(1.0f, pitchFactor)
    }

    private fun maybeStartSynchronizedPlayback() {
        if (!awaitingInitialReady) return
        val mainReady = exoPlayer.playbackState == Player.STATE_READY
        val vocalsReady = !hasVocalsLoaded || vocalsPlayer.playbackState == Player.STATE_READY
        if (!mainReady || !vocalsReady) return

        awaitingInitialReady = false
        val params = buildLockedParams(_pitchSemitones.value)
        exoPlayer.playbackParameters = params
        if (hasVocalsLoaded) {
            vocalsPlayer.playbackParameters = params
            vocalsPlayer.volume = _vocalGuideVolume.value
        }

        if (pendingInitialSeekMs > 0L) {
            val dur = exoPlayer.duration
            val pos = if (dur > 0L) pendingInitialSeekMs.coerceIn(0L, dur) else pendingInitialSeekMs
            exoPlayer.seekTo(pos)
            if (hasVocalsLoaded) {
                vocalsPlayer.seekTo(pos)
            }
            pendingInitialSeekMs = 0L
        }

        lastVocalsSyncElapsedMs = SystemClock.elapsedRealtime()
        if (shouldPlayWhenReady) {
            exoPlayer.playWhenReady = true
            exoPlayer.play()
            if (hasVocalsLoaded) {
                vocalsPlayer.playWhenReady = true
                vocalsPlayer.play()
            }
            _isPlaying.value = true
        }
    }

    fun playUrl(
        url: String,
        isHdAi: Boolean,
        vocalsUrl: String? = null,
        startPositionMs: Long = 0L
    ) {
        // Stop and reset both players cleanly before preparing a new track
        exoPlayer.playWhenReady = false
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        vocalsPlayer.playWhenReady = false
        vocalsPlayer.stop()
        vocalsPlayer.clearMediaItems()

        _isHdAiMode.value = isHdAi
        centerCancelProcessor.isCancellationEnabled = !isHdAi

        val params = buildLockedParams(_pitchSemitones.value)
        exoPlayer.playbackParameters = params

        awaitingInitialReady = true
        shouldPlayWhenReady = true
        pendingInitialSeekMs = startPositionMs.coerceAtLeast(0L)
        lastVocalsSyncElapsedMs = SystemClock.elapsedRealtime()

        hasVocalsLoaded = isHdAi && !vocalsUrl.isNullOrBlank()
        if (hasVocalsLoaded) {
            vocalsPlayer.playbackParameters = params
            vocalsPlayer.volume = _vocalGuideVolume.value
            vocalsPlayer.setMediaItem(MediaItem.fromUri(vocalsUrl!!))
            vocalsPlayer.playWhenReady = false
            vocalsPlayer.prepare()
        }

        exoPlayer.setMediaItem(MediaItem.fromUri(url))
        exoPlayer.playWhenReady = false
        exoPlayer.prepare()
        _isPlaying.value = true
    }

    fun play() {
        shouldPlayWhenReady = true
        if (awaitingInitialReady) {
            maybeStartSynchronizedPlayback()
            return
        }
        val params = buildLockedParams(_pitchSemitones.value)
        exoPlayer.playbackParameters = params
        exoPlayer.playWhenReady = true
        exoPlayer.play()
        if (hasVocalsLoaded) {
            vocalsPlayer.playbackParameters = params
            val mainPos = exoPlayer.currentPosition.coerceAtLeast(0L)
            if (abs(mainPos - vocalsPlayer.currentPosition) > DRIFT_TOLERANCE_MS) {
                vocalsPlayer.seekTo(mainPos)
                lastVocalsSyncElapsedMs = SystemClock.elapsedRealtime()
            }
            vocalsPlayer.playWhenReady = true
            vocalsPlayer.play()
        }
        _isPlaying.value = true
    }

    fun pause() {
        shouldPlayWhenReady = false
        exoPlayer.playWhenReady = false
        exoPlayer.pause()
        if (hasVocalsLoaded) {
            vocalsPlayer.playWhenReady = false
            vocalsPlayer.pause()
        }
        _isPlaying.value = false
    }

    fun stop() {
        awaitingInitialReady = false
        shouldPlayWhenReady = false
        pendingInitialSeekMs = 0L
        exoPlayer.playWhenReady = false
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        hasVocalsLoaded = false
        vocalsPlayer.playWhenReady = false
        vocalsPlayer.stop()
        vocalsPlayer.clearMediaItems()
        _isPlaying.value = false
        _isHdAiMode.value = false
    }

    fun togglePlayPause() {
        if (shouldPlayWhenReady || exoPlayer.isPlaying) pause() else play()
    }

    fun restart() {
        lastVocalsSyncElapsedMs = SystemClock.elapsedRealtime()
        if (awaitingInitialReady) {
            pendingInitialSeekMs = 0L
            shouldPlayWhenReady = true
            return
        }
        exoPlayer.seekTo(0L)
        if (hasVocalsLoaded) {
            vocalsPlayer.seekTo(0L)
        }
        play()
    }

    fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        lastVocalsSyncElapsedMs = SystemClock.elapsedRealtime()
        if (awaitingInitialReady) {
            pendingInitialSeekMs = target
            return
        }
        val dur = exoPlayer.duration
        val pos = if (dur > 0L) target.coerceIn(0L, dur) else target
        exoPlayer.seekTo(pos)
        if (hasVocalsLoaded) {
            vocalsPlayer.seekTo(pos)
        }
    }

    /**
     * Periodically align vocalsPlayer if it drifts beyond DRIFT_TOLERANCE_MS from exoPlayer,
     * debounced by SYNC_DEBOUNCE_MS so repeated seek calls never occur.
     */
    fun syncVocalsIfDrifted() {
        if (awaitingInitialReady || !hasVocalsLoaded) return
        if (!exoPlayer.isPlaying || vocalsPlayer.playbackState != Player.STATE_READY) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastVocalsSyncElapsedMs < SYNC_DEBOUNCE_MS) return

        val drift = abs(exoPlayer.currentPosition - vocalsPlayer.currentPosition)
        if (drift > DRIFT_TOLERANCE_MS) {
            lastVocalsSyncElapsedMs = now
            vocalsPlayer.seekTo(exoPlayer.currentPosition.coerceAtLeast(0L))
        }
    }

    fun setPitch(semitones: Int) {
        val clamped = semitones.coerceIn(-6, 6)
        _pitchSemitones.value = clamped
        val params = buildLockedParams(clamped)
        exoPlayer.playbackParameters = params
        if (hasVocalsLoaded) {
            vocalsPlayer.playbackParameters = params
        }
    }

    fun setVocalGuideVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _vocalGuideVolume.value = clamped
        vocalsPlayer.volume = clamped
    }

    fun currentPositionMs(): Long = exoPlayer.currentPosition.coerceAtLeast(0L)

    fun durationMs(): Long = exoPlayer.duration.coerceAtLeast(0L)

    fun release() {
        exoPlayer.release()
        vocalsPlayer.release()
    }

    companion object {
        private const val TAG = "KaraokeAudioPlayer"
        private const val DRIFT_TOLERANCE_MS = 300L
        private const val SYNC_DEBOUNCE_MS = 2000L
    }
}
