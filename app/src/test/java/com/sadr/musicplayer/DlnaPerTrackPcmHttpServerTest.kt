package com.sadr.musicplayer

import androidx.media3.common.util.UnstableApi
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(UnstableApi::class)
class DlnaPerTrackPcmHttpServerTest {

    private class FakeTap(
        initialGeneration: Long,
        packets: List<ByteArray>
    ) : DlnaTrackPcmSource {
        private val generation = AtomicLong(initialGeneration)
        private val queued = LinkedBlockingQueue<DlnaTrackPcmReadResult>().apply {
            packets.forEach { add(DlnaTrackPcmReadResult.Packet(it)) }
        }

        override fun currentFormat() = DlnaPcmTapAudioProcessor.PcmFormat(48_000, 2)
        override fun takePacket(timeoutMs: Long): ByteArray? = null
        override fun hasOverflowed(): Boolean = false
        override fun isStreamEnded(): Boolean = true
        override fun currentPacketGeneration(): Long = generation.get()
        fun advanceGeneration() { generation.incrementAndGet() }

        override fun takePacketForGeneration(
            expectedGeneration: Long,
            timeoutMs: Long
        ): DlnaTrackPcmReadResult {
            if (generation.get() != expectedGeneration) {
                return DlnaTrackPcmReadResult.GenerationChanged
            }
            return queued.poll(timeoutMs, TimeUnit.MILLISECONDS)
                ?: DlnaTrackPcmReadResult.TimedOut
        }
    }

    @Test
    fun headCanResolveReservedTrackWithoutTakingPcmLease() {
        val tap = FakeTap(5L, emptyList())
        val server = DlnaPerTrackPcmHttpServer(
            tap = tap,
            bindAddress = InetAddress.getLoopbackAddress()
        )
        try {
            val baseUrl = server.start()
            val resource = server.reserveTrack(5L, "track metadata")
            val uri = URI(server.mediaUrl(resource))
            Socket(uri.host, uri.port).use { socket ->
                socket.soTimeout = 3_000
                socket.getOutputStream().write(
                    "HEAD ${uri.rawPath} HTTP/1.1\r\nHost: ${uri.host}\r\nConnection: close\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII)
                )
                val response = socket.getInputStream().bufferedReader(Charsets.US_ASCII).readText()
                assertTrue(response.startsWith("HTTP/1.1 200 OK"))
                assertTrue(response.contains("Content-Type: audio/wav"))
            }
            assertTrue(baseUrl.startsWith("http://"))
        } finally {
            server.close()
        }
    }

    @Test
    fun getStreamsWavHeaderAndGenerationPinnedPcmOverSocket() {
        val packet = byteArrayOf(0x11, 0x22, 0x33, 0x44)
        val tap = FakeTap(9L, listOf(packet))
        val server = DlnaPerTrackPcmHttpServer(
            tap = tap,
            bindAddress = InetAddress.getLoopbackAddress()
        )
        try {
            server.start()
            val resource = server.reserveTrack(9L, "current track")
            assertTrue(server.activateTrack(resource.path))
            val uri = URI(server.mediaUrl(resource))
            Socket(uri.host, uri.port).use { socket ->
                socket.soTimeout = 8_000
                socket.getOutputStream().write(
                    "GET ${uri.rawPath} HTTP/1.1\r\nHost: ${uri.host}\r\nConnection: close\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII)
                )
                val response = socket.getInputStream().readBytes()
                val responseText = String(response, Charsets.ISO_8859_1)
                assertTrue(responseText.startsWith("HTTP/1.1 200 OK"))
                assertTrue(responseText.contains("Content-Type: audio/wav"))
                assertTrue(responseText.contains("RIFF"))
                assertTrue(response.takeLast(packet.size).toByteArray().contentEquals(packet))
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun getForOldGenerationClosesWithoutServingNewTrackPcm() {
        val tap = FakeTap(12L, listOf(byteArrayOf(0x55, 0x66)))
        val server = DlnaPerTrackPcmHttpServer(
            tap = tap,
            bindAddress = InetAddress.getLoopbackAddress()
        )
        try {
            server.start()
            val resource = server.reserveTrack(12L, "old track")
            assertTrue(server.activateTrack(resource.path))
            tap.advanceGeneration()
            val uri = URI(server.mediaUrl(resource))
            Socket(uri.host, uri.port).use { socket ->
                socket.soTimeout = 3_000
                socket.getOutputStream().write(
                    "GET ${uri.rawPath} HTTP/1.1\r\nHost: ${uri.host}\r\nConnection: close\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII)
                )
                assertTrue("A stale URL must not receive PCM or a success response",
                    socket.getInputStream().readBytes().isEmpty())
            }
        } finally {
            server.close()
        }
    }
    @Test
    fun closedServerInstanceCannotBeRestartedWithShutdownWorkers() {
        val server = DlnaPerTrackPcmHttpServer(
            tap = FakeTap(1L, emptyList()),
            bindAddress = InetAddress.getLoopbackAddress()
        )
        server.start()
        server.close()

        val restart = runCatching { server.start() }
        assertFalse(
            "A closed server must reject restart instead of silently accepting without workers",
            restart.isSuccess
        )
    }

}