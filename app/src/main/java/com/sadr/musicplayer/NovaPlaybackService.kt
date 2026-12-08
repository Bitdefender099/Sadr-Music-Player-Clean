package com.sadr.musicplayer

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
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
    lateinit var graphicEq: GraphicEqAudioProcessor
        private set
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
        graphicEq = GraphicEqAudioProcessor()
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
                    // Graphic EQ -> Parametric EQ/dynamics -> visualizer -> DLNA tap.
                    // Both local playback and DLNA receive the same processed PCM.
                    .setAudioProcessors(createNovaAudioProcessorChain(graphicEq, dsp, ambientVisualizer, dlnaPcmTap))
                    .build()
            }
        }
        player = ExoPlayer.Builder(this, renderersFactory).build().apply {
            addListener(object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    // ReplayGain is carried in mediaId so it survives MediaSession IPC.
                    // The DSP remains before the DLNA tap, so both local and DLNA audio receive it.
                    val useAlbumGain = getSharedPreferences("nova_ai_dsp_settings", Context.MODE_PRIVATE)
                        .getBoolean("replaygain_use_album", false)
                    dsp.setReplayGainGain(
                        ReplayGainMetadata.fromMediaId(mediaItem?.mediaId).linearGain(useAlbumGain = useAlbumGain)
                    )
                }
            })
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
 * The two distinct EQ banks run before the read-only visualizer and DLNA tap.
 * Reversing the tap position would stream unprocessed PCM to the receiver.
 */
@UnstableApi
internal fun createNovaAudioProcessorChain(
    graphicEq: GraphicEqAudioProcessor,
    dsp: ParametricEqAudioProcessor,
    visualizer: AmbientVisualizerAudioProcessor,
    dlnaTap: DlnaPcmTapAudioProcessor
): Array<androidx.media3.common.audio.AudioProcessor> = arrayOf(graphicEq, dsp, visualizer, dlnaTap)
