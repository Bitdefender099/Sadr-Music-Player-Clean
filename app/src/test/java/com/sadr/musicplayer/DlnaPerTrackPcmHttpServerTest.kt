package com.sadr.musicplayer

import androidx.media3.common.util.UnstableApi
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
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
        packets: List<ByteArray>,
        private val streamEnded: Boolean = true
    ) : DlnaTrackPcmSource {
        private val generation = AtomicLong(initialGeneration)
        private val queued = LinkedBlockingQueue<DlnaTrackPcmReadResult>().apply {
            packets.forEach { add(DlnaTrackPcmReadResult.Packet(it)) }
        }

        override fun currentFormat() = DlnaPcmTapAudioProcessor.PcmFormat(48_000, 2)
        override fun takePacket(timeoutMs: Long): ByteArray? = null
        override fun hasOverflowed(): Boolean = false
        override fun isStreamEnded(): Boolean = streamEnded
        override fun currentPacketGeneration(): Long = generation.get()
        fun advanceGeneration() { generation.incrementAndGet() }
        fun offerPacket(packet: ByteArray) { queued.offer(DlnaTrackPcmReadResult.Packet(packet)) }

        override fun takePacketForGeneration(
            expectedGeneration: Long,
            timeoutMs: Long
        ): DlnaTrackPcmReadResult {
            if (generation.get() != expectedGeneration) {
                return DlnaTrackPcmReadResult.GenerationChanged
            }
            val result = queued.poll(timeoutMs, TimeUnit.MILLISECONDS)
            // A generation change may happen while poll() is blocked. Never
            // return a packet from the new track to a reader pinned to the old one.
            if (generation.get() != expectedGeneration) {
                return DlnaTrackPcmReadResult.GenerationChanged
            }
            return result ?: DlnaTrackPcmReadResult.TimedOut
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
    fun prefetchedNextGetWaitsForCurrentTrackHandoffAndThenReceivesNewGeneration() {
        val currentPacket = byteArrayOf(0x11, 0x12, 0x13, 0x14)
        val nextPacket = byteArrayOf(0x21, 0x22, 0x23, 0x24)
        // Keep the current stream live so only the generation handoff can end its GET.
        val tap = FakeTap(30L, listOf(currentPacket), streamEnded = false)
        val server = DlnaPerTrackPcmHttpServer(
            tap = tap,
            bindAddress = InetAddress.getLoopbackAddress()
        )
        var currentSocket: Socket? = null
        var nextSocket: Socket? = null
        try {
            server.start()
            val current = server.reserveTrack(30L, "current")
            val next = server.reserveTrack(31L, "next")
            assertTrue(server.activateTrack(current.path))

            val currentUri = URI(server.mediaUrl(current))
            val currentClient = Socket(currentUri.host, currentUri.port).apply { soTimeout = 8_000 }
            currentSocket = currentClient
            currentClient.getOutputStream().write(
                "GET ${currentUri.rawPath} HTTP/1.1\r\nHost: ${currentUri.host}\r\nConnection: close\r\n\r\n"
                    .toByteArray(Charsets.US_ASCII)
            )
            val currentInput = BufferedInputStream(currentClient.getInputStream())
            val currentHeaders = readHttpHeaders(currentInput)
            assertTrue(String(currentHeaders, Charsets.US_ASCII).startsWith("HTTP/1.1 200 OK"))
            val currentBody = currentInput.readNBytes(48)
            assertTrue(currentBody.copyOfRange(44, 48).contentEquals(currentPacket))

            val nextUri = URI(server.mediaUrl(next))
            val nextClient = Socket(nextUri.host, nextUri.port).apply { soTimeout = 250 }
            nextSocket = nextClient
            nextClient.getOutputStream().write(
                "GET ${nextUri.rawPath} HTTP/1.1\r\nHost: ${nextUri.host}\r\nConnection: close\r\n\r\n"
                    .toByteArray(Charsets.US_ASCII)
            )
            val nextInput = BufferedInputStream(nextClient.getInputStream())
            val prematureRead = runCatching { nextInput.read() }
            assertTrue("Prefetched GET must remain parked until its track is activated", prematureRead.isFailure)

            // Queue generation changes before the first packet of the new track is emitted.
            tap.advanceGeneration()
            assertTrue(server.activateTrack(next.path))
            tap.offerPacket(nextPacket)

            currentClient.soTimeout = 3_000
            assertTrue("Previous track response must close at generation handoff", currentInput.readBytes().isEmpty())

            nextClient.soTimeout = 8_000
            val nextHeaders = readHttpHeaders(nextInput)
            assertTrue(String(nextHeaders, Charsets.US_ASCII).startsWith("HTTP/1.1 200 OK"))
            val nextBody = nextInput.readNBytes(48)
            assertTrue(String(nextBody, 0, 4, Charsets.US_ASCII) == "RIFF")
            assertTrue(nextBody.copyOfRange(44, 48).contentEquals(nextPacket))
        } finally {
            runCatching { currentSocket?.close() }
            runCatching { nextSocket?.close() }
            server.close()
        }
    }

    private fun readHttpHeaders(input: BufferedInputStream): ByteArray {
        val output = ByteArrayOutputStream()
        var matched = 0
        val terminator = byteArrayOf(13, 10, 13, 10)
        while (matched < terminator.size) {
            val value = input.read()
            if (value < 0) break
            output.write(value)
            matched = if (value.toByte() == terminator[matched]) matched + 1
            else if (value.toByte() == terminator[0]) 1 else 0
        }
        return output.toByteArray()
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