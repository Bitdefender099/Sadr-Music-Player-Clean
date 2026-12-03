package com.sadr.musicplayer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns one short DLNA calibration-noise session.
 *
 * The PCM source starts lazily when the renderer performs its HTTP GET. This
 * allows AVTransport to be configured before the noise producer begins.
 */
class DlnaCalibrationTransport(
    private val renderer: DlnaRenderer,
    private val source: CalibrationPcmSource = CalibrationPcmSource(),
    private val onCompleted: () -> Unit = {},
    private val onFailed: (String) -> Unit = {}
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    @Volatile private var streamFailure: String? = null
    private val server = DlnaPcmHttpServer(
        tap = source,
        onStreamCompleted = {
            source.close()
            onCompleted()
        },
        onStreamFailed = {
            source.close()
            val message = "ارتباط پخش نویز با گیرنده قطع شد"
            streamFailure = message
            onFailed(message)
        }
    )

    /**
     * Publishes a WAV endpoint, assigns it to AVTransport, then starts playback.
     * Returns the local HTTP media URL once the renderer accepts Play.
     */
    suspend fun start(): String {
        check(!closed.get()) { "Calibration transport is already closed" }
        check(started.compareAndSet(false, true)) { "Calibration transport has already started" }
        return try {
            check(supportsPcmWav(renderer)) {
                "گیرنده در GetProtocolInfo پشتیبانی از audio/wav را اعلام نکرده است"
            }
            val mediaUrl = withContext(Dispatchers.IO) { server.start() }
            check(!closed.get()) { "Calibration transport was cancelled" }
            DlnaDiscovery.setAvTransportUri(
                renderer = renderer,
                mediaUrl = mediaUrl,
                metadata = calibrationMetadata(mediaUrl)
            )
            check(!closed.get()) { "Calibration transport was cancelled" }
            DlnaDiscovery.play(renderer)
            mediaUrl
        } catch (failure: Throwable) {
            runCatching { DlnaDiscovery.stop(renderer) }
            close()
            throw failure
        }
    }

    /** Fail fast if the renderer's HTTP stream reported a transport error. */
    fun checkStreamHealth() {
        streamFailure?.let { throw IOException(it) }
    }

    /** Stop the remote renderer first, then release the HTTP server and source. */
    suspend fun stop() {
        if (closed.get()) return
        runCatching { DlnaDiscovery.stop(renderer) }
        close()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        source.close()
        server.close()
    }

    companion object {
        fun supportsPcmWav(renderer: DlnaRenderer): Boolean =
            renderer.sinkProtocols.any { info ->
                info.protocol.equals("http-get", ignoreCase = true) &&
                    (info.contentFormat == "*" ||
                        info.contentFormat.equals("audio/wav", ignoreCase = true) ||
                        info.contentFormat.equals("audio/x-wav", ignoreCase = true))
            }

        internal fun calibrationMetadata(mediaUrl: String): String {
            val safeUrl = xmlEscape(mediaUrl)
            return """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="nova-calibration" parentID="0" restricted="1"><dc:title>Nova AI Room Calibration</dc:title><upnp:class>object.item.audioItem.musicTrack</upnp:class><res protocolInfo="http-get:*:audio/wav:*">$safeUrl</res></item></DIDL-Lite>"""
        }

        private fun xmlEscape(value: String): String = value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
