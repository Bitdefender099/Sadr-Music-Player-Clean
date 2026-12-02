package com.sadr.musicplayer

import androidx.media3.common.util.UnstableApi
import java.io.BufferedInputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Streams the already-processed PCM tap as a live WAV response.
 *
 * When the selected track duration is known, the server advertises exact WAV
 * and HTTP lengths. Unknown-duration streams fall back to the 0xFFFFFFFF
 * streaming sentinel, whose renderer compatibility must be verified.
 */
@OptIn(UnstableApi::class)
class DlnaPcmHttpServer(
    private val tap: DlnaPcmTapAudioProcessor,
    private val expectedDurationMs: Long
) : AutoCloseable {
    @Volatile private var expectedPcmBytes: Long = -1L
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var activeClient: Socket? = null
    @Volatile private var requestPath = ""

    fun start(): String {
        check(running.compareAndSet(false, true)) { "PCM server is already running" }
        try {
            val address = findLocalIpv4()
                ?: error("آدرس IPv4 شبکهٔ Wi-Fi پیدا نشد")
            val socket = ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(InetAddress.getByName(address), 0), 4)
            }
            serverSocket = socket
            requestPath = "/" + UUID.randomUUID().toString().replace("-", "")
            worker = thread(name = "Nova-DLNA-PCM", isDaemon = true) {
                while (running.get()) {
                    try {
                        val completed = socket.accept().use { client ->
                            activeClient = client
                            try {
                                serve(client)
                            } finally {
                                activeClient = null
                            }
                        }
                        if (completed) break
                    } catch (_: SocketException) {
                        break
                    } catch (_: Exception) {
                        if (!running.get()) break
                    }
                }
                running.set(false)
                runCatching { socket.close() }
                serverSocket = null
            }
            return "http://$address:${socket.localPort}$requestPath"
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    private fun waitForFormat(): DlnaPcmTapAudioProcessor.PcmFormat {
        val deadline = System.currentTimeMillis() + 5000L
        while (System.currentTimeMillis() < deadline) {
            tap.currentFormat()?.let { return it }
            Thread.sleep(50)
        }
        error("فرمت خروجی پردازندهٔ صوتی هنوز آماده نیست؛ ابتدا یک آهنگ را پخش و آماده کنید")
    }

    private fun serve(client: Socket): Boolean {
        client.soTimeout = 15000
        val input = BufferedInputStream(client.getInputStream())
        val request = input.readLineAscii() ?: return false
        val parts = request.trim().split(Regex("\\s+"))
        if (parts.size < 2 || (parts[0] != "GET" && parts[0] != "HEAD")) {
            writeError(client, 405, "Method Not Allowed")
            return false
        }
        if (parts[1] != requestPath) {
            writeError(client, 404, "Not Found")
            return false
        }
        var headerBytes = 0
        while (true) {
            val line = input.readLineAscii() ?: break
            headerBytes += line.length
            if (headerBytes > 16384) {
                writeError(client, 431, "Request Header Fields Too Large")
                return false
            }
            if (line.isEmpty()) break
        }

        val output = client.getOutputStream()
        if (parts[0] == "HEAD") {
            val probeFormat = waitForFormat()
            expectedPcmBytes = estimatePcmBytes(probeFormat)
            val probeLength = if (expectedPcmBytes >= 0L) {
                "Content-Length: ${44L + expectedPcmBytes}\r\n"
            } else ""
            val probeHeaders = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: audio/wav\r\n" +
                probeLength +
                "Connection: close\r\n\r\n"
            output.write(probeHeaders.toByteArray(Charsets.US_ASCII))
            output.flush()
            return false
        }

        // The player is seeked and started before SetAVTransportURI. Resolve
        // the format here so a different selected track cannot inherit the
        // previous track's sample rate in its WAV header.
        val format = waitForFormat()
        expectedPcmBytes = estimatePcmBytes(format)
        val knownLengthHeader = if (expectedPcmBytes >= 0L) {
            "Content-Length: ${44L + expectedPcmBytes}\r\n"
        } else ""
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: audio/wav\r\n" +
            knownLengthHeader +
            "Connection: close\r\n" +
            "transferMode.dlna.org: Streaming\r\n" +
            "contentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.flush()

        output.write(wavHeader(format.sampleRate, format.channelCount, expectedPcmBytes))
        output.flush()
        var remaining = expectedPcmBytes
        val silence = ByteArray(8192)
        while (running.get() && (remaining < 0L || remaining > 0L)) {
            val packet = tap.takePacket(1500L)
            if (packet == null) {
                if (tap.isStreamEnded()) {
                    if (remaining > 0L) {
                        val count = minOf(silence.size.toLong(), remaining).toInt()
                        output.write(silence, 0, count)
                        remaining -= count
                        continue
                    }
                    break
                }
                continue
            }
            if (packet.isEmpty()) break
            if (remaining >= 0L) {
                val count = minOf(packet.size.toLong(), remaining).toInt()
                if (count > 0) output.write(packet, 0, count)
                remaining -= count
            } else {
                output.write(packet)
            }
        }
        output.flush()
        return true
    }

    private fun estimatePcmBytes(format: DlnaPcmTapAudioProcessor.PcmFormat): Long {
        if (expectedDurationMs <= 0L) return -1L
        val estimated = expectedDurationMs * format.sampleRate.toLong() *
            format.channelCount.toLong() * 2L / 1000L
        return estimated.takeIf { it > 0L && it <= 0xFFFFFFFFL - 36L } ?: -1L
    }

    private fun wavHeader(sampleRate: Int, channels: Int, pcmBytes: Long): ByteArray {
        val bytesPerSample = 2
        val blockAlign = channels * bytesPerSample
        val byteRate = sampleRate * blockAlign
        return java.nio.ByteBuffer.allocate(44)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray(Charsets.US_ASCII))
            .putInt(if (pcmBytes >= 0L) (pcmBytes + 36L).toInt() else -1)
            .put("WAVE".toByteArray(Charsets.US_ASCII))
            .put("fmt ".toByteArray(Charsets.US_ASCII))
            .putInt(16)
            .putShort(1)
            .putShort(channels.toShort())
            .putInt(sampleRate)
            .putInt(byteRate)
            .putShort(blockAlign.toShort())
            .putShort(16)
            .put("data".toByteArray(Charsets.US_ASCII))
            .putInt(if (pcmBytes >= 0L) pcmBytes.toInt() else -1)
            .array()
    }

    private fun writeError(client: Socket, code: Int, reason: String) {
        val body = "HTTP/1.1 $code $reason\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
        client.getOutputStream().write(body.toByteArray(Charsets.US_ASCII))
    }

    private fun findLocalIpv4(): String? {
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .sortedBy { network ->
                when {
                    network.name.startsWith("wlan", true) -> 0
                    network.name.startsWith("wifi", true) -> 1
                    else -> 2
                }
            }
        for (network in interfaces) {
            val addresses = network.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress) {
                    return address.hostAddress
                }
            }
        }
        return null
    }

    override fun close() {
        running.set(false)
        runCatching { activeClient?.close() }
        activeClient = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        worker = null
        requestPath = ""
    }
}

private fun BufferedInputStream.readLineAscii(): String? {
    val bytes = ArrayList<Byte>()
    while (true) {
        val value = read()
        if (value < 0) return if (bytes.isEmpty()) null else String(bytes.toByteArray(), Charsets.US_ASCII)
        if (value == 10) break
        if (value != 13) bytes.add(value.toByte())
        if (bytes.size > 8192) return null
    }
    return String(bytes.toByteArray(), Charsets.US_ASCII)
}
