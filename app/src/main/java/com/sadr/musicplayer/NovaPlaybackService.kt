package com.sadr.musicplayer

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Owns the single playback engine beyond the Activity/Compose screen lifecycle.
 * MediaSessionService manages the media notification and foreground lifetime.
 */
@UnstableApi
class NovaPlaybackService : MediaSessionService() {
    lateinit var dsp: ParametricEqAudioProcessor
        private set
    lateinit var dlnaPcmTap: DlnaPcmTapAudioProcessor
        private set
    lateinit var ambientVisualizer: AmbientVisualizerAudioProcessor
        private set

    private lateinit var player: ExoPlayer
    private lateinit var mediaSession: MediaSession
    internal lateinit var dlnaSessionOwner: DlnaSessionOwner
        private set

    override fun onCreate() {
        super.onCreate()
        dsp = ParametricEqAudioProcessor()
        dlnaSessionOwner = DlnaSessionOwner()
        dlnaPcmTap = DlnaPcmTapAudioProcessor()
        ambientVisualizer = AmbientVisualizerAudioProcessor()
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    // Media3 applies processors in array order: EQ/dynamics first,
                    // then the DLNA tap captures the already-processed PCM.
                    .setAudioProcessors(createNovaAudioProcessorChain(dsp, ambientVisualizer, dlnaPcmTap))
                    .build()
            }
        }
        player = ExoPlayer.Builder(this, renderersFactory).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            setHandleAudioBecomingNoisy(true)
        }
        mediaSession = MediaSession.Builder(this, player).build()
        _serviceState.value = this
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession =
        mediaSession

    override fun onDestroy() {
        if (_serviceState.value === this) _serviceState.value = null
        // Release each owned resource independently so one cleanup failure cannot
        // leak the player/session or prevent the Android service from shutting down.
        runCatching { dlnaSessionOwner.close() }
        runCatching { dlnaPcmTap.streamingEnabled = false }
        runCatching { dlnaPcmTap.close() }
        runCatching { mediaSession.release() }
        runCatching { player.release() }
        super.onDestroy()
    }

    companion object {
        private val _serviceState = MutableStateFlow<NovaPlaybackService?>(null)
        val serviceState: StateFlow<NovaPlaybackService?> = _serviceState.asStateFlow()
    }
}


/**
 * Keep the DLNA tap after the DSP processor. Reversing this order would stream
 * unprocessed PCM to the receiver even while local playback sounds equalized.
 */
@UnstableApi
internal fun createNovaAudioProcessorChain(
    dsp: ParametricEqAudioProcessor,
    visualizer: AmbientVisualizerAudioProcessor,
    dlnaTap: DlnaPcmTapAudioProcessor
): Array<androidx.media3.common.audio.AudioProcessor> = arrayOf(dsp, visualizer, dlnaTap)
