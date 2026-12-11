package com.sadr.musicplayer

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exercises the real per-track HTTP server/coordinator together with the same
 * command controller used by the playback screen. Renderer SOAP is represented
 * by an event recorder; this is a JVM integration test, not a physical renderer test.
 */
@OptIn(UnstableApi::class)
class DlnaIntegratedPcmCommandPathTest {
    private class FakeTap(initialGeneration: Long) : DlnaTrackPcmSource {
        private val generation = AtomicLong(initialGeneration)
        private val packets = LinkedBlockingQueue<ByteArray>()

        override fun currentFormat() = DlnaPcmTapAudioProcessor.PcmFormat(48_000, 2)
        override fun takePacket(timeoutMs: Long): ByteArray? = null
        override fun hasOverflowed(): Boolean = false
        override fun isStreamEnded(): Boolean = false
        override fun currentPacketGeneration(): Long = generation.get()

        fun advanceGeneration() {
            generation.incrementAndGet()
        }

        fun offer(packet: ByteArray) {
            packets.put(packet)
        }

        override fun takePacketForGeneration(
            expectedGeneration: Long,
            timeoutMs: Long
        ): DlnaTrackPcmReadResult {
            if (generation.get() != expectedGeneration) return DlnaTrackPcmReadResult.GenerationChanged
            val packet = packets.poll(timeoutMs, TimeUnit.MILLISECONDS)
                ?: return DlnaTrackPcmReadResult.TimedOut
            if (generation.get() != expectedGeneration) return DlnaTrackPcmReadResult.GenerationChanged
            return DlnaTrackPcmReadResult.Packet(packet)
        }
    }

    @Test
    fun startPauseResumeSeekNextAndStopUseOneGenerationFencedPcmPath() = runBlocking {
        val firstPacket = byteArrayOf(0x10, 0x11, 0x12, 0x13)
        val seekPacket = byteArrayOf(0x20, 0x21, 0x22, 0x23)
        val nextPacket = byteArrayOf(0x30, 0x31, 0x32, 0x33)
        val tap = FakeTap(1L)
        tap.offer(firstPacket)

        val server = DlnaPerTrackPcmHttpServer(
            tap = tap,
            bindAddress = InetAddress.getLoopbackAddress()
        )
        val commands = DlnaPlaybackCommandController()
        var transition = 1L
        val events = mutableListOf<String>()
        val currentSession = { 41L }
        val currentTransition = { transition }

        try {
            server.start()
            val first = server.reserveTrack(1L, "first track")
            assertTrue(server.activateTrack(first.path))
            val firstUrl = server.mediaUrl(first)

            assertTrue(commands.start(41L, currentSession,
                setUri = { events += "start-uri:$firstUrl" },
                play = { events += "start-play" }))
            var activeResponse = openGet(firstUrl)
            assertPcmBody(activeResponse, firstPacket)

            assertTrue(commands.pause(41L, currentSession) { events += "pause" })
            assertTrue(commands.resume(41L, currentSession) { events += "resume" })

            // Seek keeps the same track URL but switches the PCM generation.
            tap.advanceGeneration()
            assertTrue(server.activateTrack(first.path))
            assertTrue(activeResponse.input.readBytes().isEmpty())
            activeResponse.socket.close()
            tap.offer(seekPacket)

            assertTrue(commands.seek(41L, currentSession,
                setUri = { events += "seek-uri:$firstUrl" },
                play = { events += "seek-play" }))
            activeResponse = openGet(firstUrl)
            assertPcmBody(activeResponse, seekPacket)

            // Next-track handoff retires the previous URL and releases its GET lease.
            tap.advanceGeneration()
            val next = server.reserveTrack(3L, "next track")
            assertTrue(server.activateTrack(next.path))
            assertTrue(activeResponse.input.readBytes().isEmpty())
            activeResponse.socket.close()
            tap.offer(nextPacket)

            transition = 2L
            val nextUrl = server.mediaUrl(next)
            assertTrue(commands.transition(
                41L, 2L, currentSession, currentTransition,
                setUri = { events += "next-uri:$nextUrl" },
                play = { events += "next-play" }
            ))
            activeResponse = openGet(nextUrl)
            assertPcmBody(activeResponse, nextPacket)

            assertTrue(commands.stop(41L, currentSession) { events += "stop" })
            server.close()
            assertTrue("Closing the session must close the active HTTP response",
                activeResponse.input.readBytes().isEmpty())

            assertEquals(
                listOf(
                    "start-uri:$firstUrl", "start-play",
                    "pause", "resume",
                    "seek-uri:$firstUrl", "seek-play",
                    "next-uri:$nextUrl", "next-play",
                    "stop"
                ),
                events
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun postDspPcmTapFeedsThePerTrackHttpWavStream() {
        val tap = DlnaPcmTapAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            flush()
            streamingEnabled = true
        }
        val server = DlnaPerTrackPcmHttpServer(
            tap = tap,
            bindAddress = InetAddress.getLoopbackAddress()
        )
        var response: ActiveResponse? = null

        try {
            server.start()
            val resource = server.reserveTrack(tap.currentPacketGeneration(), "processed PCM")
            assertTrue(server.activateTrack(resource.path))

            val input = ByteBuffer.allocateDirect(64 * 4).order(ByteOrder.nativeOrder())
            repeat(64) {
                input.putShort(3_000)
                input.putShort((-3_000).toShort())
            }
            input.flip()
            tap.queueInput(input)

            // The same processor output remains available to local playback.
            val localOutput = tap.getOutput().order(ByteOrder.nativeOrder())
            assertEquals(3_000.toShort(), localOutput.short)
            assertEquals((-3_000).toShort(), localOutput.short)

            // At 48 kHz, the 32-tap FIR emits 48 frames from this 64-frame input.
            // Constant input is preserved by the normalized filter coefficients.
            val expectedNetworkPcm = ByteBuffer.allocate(48 * 4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .apply {
                    repeat(48) {
                        putShort(3_000)
                        putShort((-3_000).toShort())
                    }
                }
                .array()

            response = openGet(server.mediaUrl(resource))
            assertDitheredPcmBody(response, expectedNetworkPcm)
        } finally {
            response?.socket?.close()
            server.close()
            tap.close()
        }
    }

    private data class ActiveResponse(
        val socket: Socket,
        val input: BufferedInputStream
    )

    private fun openGet(url: String): ActiveResponse {
        val uri = URI(url)
        val socket = Socket(uri.host, uri.port).apply { soTimeout = 5_000 }
        socket.getOutputStream().write(
            "GET ${uri.rawPath} HTTP/1.1\r\nHost: ${uri.host}\r\nConnection: close\r\n\r\n"
                .toByteArray(Charsets.US_ASCII)
        )
        val input = BufferedInputStream(socket.getInputStream())
        val headers = readHttpHeaders(input)
        assertTrue(String(headers, Charsets.US_ASCII).startsWith("HTTP/1.1 200 OK"))
        return ActiveResponse(socket, input)
    }

    private fun assertPcmBody(response: ActiveResponse, expectedPacket: ByteArray) {
        val body = response.input.readNBytes(44 + expectedPacket.size)
        assertEquals(44 + expectedPacket.size, body.size)
        assertEquals("RIFF", String(body, 0, 4, Charsets.US_ASCII))
        assertTrue(body.copyOfRange(44, body.size).contentEquals(expectedPacket))
    }

    /** Dither intentionally varies individual PCM16 codes by a few LSBs. */
    private fun assertDitheredPcmBody(response: ActiveResponse, expectedPacket: ByteArray) {
        val body = response.input.readNBytes(44 + expectedPacket.size)
        assertEquals(44 + expectedPacket.size, body.size)
        assertEquals("RIFF", String(body, 0, 4, Charsets.US_ASCII))
        val expected = ByteBuffer.wrap(expectedPacket).order(ByteOrder.LITTLE_ENDIAN)
        val actual = ByteBuffer.wrap(body, 44, expectedPacket.size).order(ByteOrder.LITTLE_ENDIAN)
        var signedError = 0L
        var maxAbsoluteError = 0
        var sampleCount = 0
        while (expected.remaining() >= 2) {
            val expectedSample = expected.short.toInt()
            val actualSample = actual.short.toInt()
            val error = actualSample - expectedSample
            signedError += error
            maxAbsoluteError = maxOf(maxAbsoluteError, kotlin.math.abs(error))
            sampleCount++
        }
        assertTrue("Dithered PCM16 samples must stay within 3 LSB of the reference", maxAbsoluteError <= 3)
        assertTrue(
            "Dither must preserve the signal's average level",
            kotlin.math.abs(signedError.toDouble() / sampleCount) <= 0.5
        )
    }

    private fun readHttpHeaders(input: BufferedInputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val terminator = byteArrayOf(13, 10, 13, 10)
        var matched = 0
        while (matched < terminator.size) {
            val value = input.read()
            if (value < 0) break
            output.write(value)
            matched = if (value.toByte() == terminator[matched]) matched + 1
            else if (value.toByte() == terminator[0]) 1 else 0
        }
        return output.toByteArray()
    }
}
