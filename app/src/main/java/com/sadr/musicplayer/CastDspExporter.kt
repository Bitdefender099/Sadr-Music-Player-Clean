package com.sadr.musicplayer

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File

/**
 * Exports one audio track with a frozen copy of Sadr's DSP settings.
 *
 * All public methods must be called on the same application thread because
 * Media3 Transformer is thread-confined. The caller owns the output location
 * and must keep the completed file alive while Chromecast is using it.
 */
@UnstableApi
internal class CastDspExporter(context: Context) : AutoCloseable {
    interface Callback {
        fun onCompleted(output: File)
        fun onError(error: Exception)
    }

    private val appContext = context.applicationContext
    private var transformer: Transformer? = null
    private var activeOutput: File? = null
    private var generation = 0L

    val isExporting: Boolean
        get() = transformer != null

    /**
     * Starts AAC/MP4 export. Video tracks are removed, while the independent
     * processor applies the captured EQ, preamp, compressor and limiter.
     */
    fun start(
        inputUri: Uri,
        output: File,
        settings: DspSettingsSnapshot,
        callback: Callback
    ) {
        check(transformer == null) { "A Cast DSP export is already running" }
        require(output.name.endsWith(".m4a", ignoreCase = true) ||
            output.name.endsWith(".mp4", ignoreCase = true)) {
            "The output must use an MP4-compatible file extension"
        }
        val parent = output.absoluteFile.parentFile
            ?: throw IllegalArgumentException("Output directory is missing")
        check(parent.exists() || parent.mkdirs()) { "Could not create export directory" }
        check(!output.exists() || output.delete()) { "Could not replace the previous export" }

        val exportGeneration = ++generation
        activeOutput = output
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: androidx.media3.transformer.Composition,
                                     exportResult: ExportResult) {
                if (exportGeneration != generation) return
                val completed = output.isFile && output.length() > 0L
                transformer?.removeAllListeners()
                transformer = null
                activeOutput = null
                if (completed) {
                    callback.onCompleted(output)
                } else {
                    output.delete()
                    callback.onError(IllegalStateException("Transformer produced an empty audio file"))
                }
            }

            override fun onError(
                composition: androidx.media3.transformer.Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                if (exportGeneration != generation) return
                transformer?.removeAllListeners()
                transformer = null
                activeOutput = null
                output.delete()
                callback.onError(exportException)
            }
        }

        try {
            val independentProcessor = settings.createAudioProcessor()
            val editedItem = EditedMediaItem.Builder(MediaItem.fromUri(inputUri))
                .setRemoveVideo(true)
                .setEffects(Effects(listOf(independentProcessor), emptyList()))
                .build()
            val newTransformer = Transformer.Builder(appContext)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(listener)
                .build()
            transformer = newTransformer
            newTransformer.start(editedItem, output.absolutePath)
        } catch (failure: Exception) {
            transformer?.removeAllListeners()
            transformer = null
            activeOutput = null
            output.delete()
            if (exportGeneration == generation) callback.onError(failure)
        }
    }

    /** Returns 0..100 while available, or null while Media3 has no estimate. */
    fun progressPercent(): Int? {
        val active = transformer ?: return null
        val holder = ProgressHolder()
        return if (active.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
            holder.progress.coerceIn(0, 100)
        } else {
            null
        }
    }

    /** Cancels work and removes the incomplete output. */
    fun cancel() {
        generation++
        val current = transformer
        transformer = null
        runCatching { current?.cancel() }
        runCatching { current?.removeAllListeners() }
        activeOutput?.delete()
        activeOutput = null
    }

    override fun close() = cancel()
}
