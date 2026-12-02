package com.sadr.musicplayer

import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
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

    private lateinit var player: ExoPlayer
    private lateinit var mediaSession: MediaSession

    override fun onCreate() {
        super.onCreate()
        dsp = ParametricEqAudioProcessor()
        dlnaPcmTap = DlnaPcmTapAudioProcessor()
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(dsp, dlnaPcmTap))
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
        instance = this
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession =
        mediaSession

    /** Local in-process access for DSP controls; MediaController remains the playback API. */
    inner class LocalBinder : Binder() {
        fun getService(): NovaPlaybackService = this@NovaPlaybackService
    }

    override fun onBind(intent: Intent): IBinder? {
        return if (intent.action == ACTION_LOCAL_BIND) LocalBinder() else super.onBind(intent)
    }

    override fun onDestroy() {
        instance = null
        dlnaPcmTap.streamingEnabled = false
        dlnaPcmTap.close()
        mediaSession.release()
        player.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_LOCAL_BIND = "com.sadr.musicplayer.action.LOCAL_BIND"
    }
}
