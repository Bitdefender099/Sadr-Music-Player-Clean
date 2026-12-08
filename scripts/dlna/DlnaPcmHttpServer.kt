@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")
package com.sadr.musicplayer

import androidx.media3.common.util.UnstableApi
import java.io.BufferedInputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.io.OutputStream
import java.net.Socket
import java.net.SocketException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

private const val DEFAULT_TRACK_BOUNDARY_GRACE_NANOS = 3_000_000_000L
private const val FIRST_GET_ACCEPT_POLL_MILLIS = 1_000
private const val FIRST_GET_TIMEOUT_NANOS = 30_000_000_000L

/**
 * Streams the already-processed PCM tap as a live PCM response.
 * Queue overflow is a failed remote stream, never a reason to block local playback.
 */
enum class DlnaPcmHttpFormat { WAV, L16 }

internal fun dlnaPcmContentType(format: DlnaPcmHttpFormat): String = when (format) {
    DlnaPcmHttpFormat.WAV -> "audio/wav"
    DlnaPcmHttpFormat.L16 -> "audio/L16;rate=${DlnaPcmResampler.OUTPUT_SAMPLE_RATE};channels=${DlnaPcmResampler.OUTPUT_CHANNELS}"
}

@OptIn(UnstableApi::class)
class DlnaPcmHttpServer(
    private val tap: DlnaPcmStreamSource,
    private val onStreamCompleted: () -> Unit = {},
    private val onStreamFailed: () -> Unit = {},
    private val streamFormat: DlnaPcmHttpFormat = DlnaPcmHttpFormat.WAV
) : AutoCloseable {
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var activeClient: Socket? = null
    @Volatile private var requestPath = ""
    @Volatile private var servingGetRequest = false
    @Volatile private var mediaGetAccepted = false

    @Synchronized
    fun start(): String {
        check(worker?.isAlive != true) { "Previous PCM server worker is still shutting down" }
        check(running.compareAndSet(false, true)) { "PCM server is already running" }
        try {
            val address = findLocalIpv4() ?: error("آدرس IPv4 شبکهٔ Wi-Fi پیدا نشد")
            val socket = ServerSocket().apply {
                reuseAddress = true
                soTimeout = FIRST_GET_ACCEPT_POLL_MILLIS
                bind(java.net.InetSocketAddress(InetAddress.getByName(address), 0), 4)
            }
            serverSocket = socket
            mediaGetAccepted = false
            val firstGetDeadline = DlnaFirstGetDeadline(System.nanoTime(), FIRST_GET_TIMEOUT_NANOS)
            requestPath = "/" + UUID.randomUUID().toString().replace("-", "")
            worker = thread(name = "Nova-DLNA-PCM", isDaemon = true) {
                while (running.get()) {
                    try {
                        val result = socket.accept().use { client ->
                            activeClient = client
                            servingGetRequest = false
                            try { serve(client) } finally { activeClient = null }
                        }
                        when (result) {
                            StreamResult.COMPLETED -> { onStreamCompleted(); break }
                            StreamResult.FAILED -> {
                                if (running.get()) onStreamFailed()
                                break
                            }
                            StreamResult.CONTINUE -> Unit
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        // A renderer that never requests the media must not leave
                        // the phone muted and the session marked active forever.
                        if (running.get() && !mediaGetAccepted && firstGetDeadline.isExpired(System.nanoTime())) {
                            onStreamFailed()
                            break
                        }
                    } catch (_: SocketException) {
                        if (running.get() && servingGetRequest) onStreamFailed()
                        break
                    } catch (_: Exception) {
                        if (running.get() && servingGetRequest) onStreamFailed()
                        if (servingGetRequest || !running.get()) break
                    }
                }
                running.set(false)
                runCatching { socket.close() }
                serverSocket = null
                if (worker === Thread.currentThread()) worker = null
            }
            return "http://" + address + ":" + socket.localPort + requestPath
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    private enum class StreamResult { CONTINUE, COMPLETED, FAILED }

    private fun serve(client: Socket): StreamResult {
        servingGetRequest = false
        client.soTimeout = 15000
        val input = BufferedInputStream(client.getInputStream())
        val request = try {
            input.readLineAscii(8192)
        } catch (_: HttpLineTooLongException) {
            writeError(client, 414, "URI Too Long")
            return StreamResult.CONTINUE
        } ?: return StreamResult.CONTINUE
        val parsedRequest = parseDlnaHttpRequestLine(request)
        if (parsedRequest == null) {
            writeError(client, 400, "Bad Request")
            return StreamResult.CONTINUE
        }
        if (parsedRequest.method != "GET" && parsedRequest.method != "HEAD") {
            writeError(client, 405, "Method Not Allowed")
            return StreamResult.CONTINUE
        }
        if (parsedRequest.target != requestPath) {
            writeError(client, 404, "Not Found")
            return StreamResult.CONTINUE
        }
        var headerBytes = 0
        var headersTerminated = false
        try {
            while (true) {
                val line = input.readLineAscii(8192) ?: break
                headerBytes += line.length + 2 // Include CRLF in the aggregate limit.
                if (headerBytes > 16384) {
                    writeError(client, 431, "Request Header Fields Too Large")
                    return StreamResult.CONTINUE
                }
                if (line.isEmpty()) {
                    headersTerminated = true
                    break
                }
                if (!isValidDlnaRequestHeader(line)) {
                    writeError(client, 400, "Malformed Request Header")
                    return StreamResult.CONTINUE
                }
            }
        } catch (_: HttpLineTooLongException) {
            writeError(client, 431, "Request Header Fields Too Large")
            return StreamResult.CONTINUE
        }
        if (!headersTerminated) {
            writeError(client, 400, "Incomplete Request Headers")
            return StreamResult.CONTINUE
        }

        val output = client.getOutputStream()
        if (parsedRequest.method == "HEAD") {
            val probeHeaders = "HTTP/1.1 200 OK\r\nContent-Type: ${contentType()}\r\nConnection: close\r\n\r\n"
            output.write(probeHeaders.toByteArray(Charsets.US_ASCII))
            output.flush()
            return StreamResult.CONTINUE
        }

        mediaGetAccepted = true
        servingGetRequest = true
        var firstPacket: ByteArray? = null
        var attempts = 0
        while (firstPacket == null && attempts < 40 && running.get()) {
            if (tap.hasOverflowed()) return StreamResult.FAILED
            if (tap.isStreamEnded()) break
            firstPacket = tap.takePacket(250L)
            attempts++
        }
        if (tap.hasOverflowed()) return StreamResult.FAILED
        val packet = firstPacket ?: run {
            writeError(client, 503, "PCM Stream Not Ready")
            return StreamResult.FAILED
        }
        val format = tap.currentFormat() ?: run {
            writeError(client, 503, "PCM Format Not Ready")
            return StreamResult.FAILED
        }

        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: ${contentType()}\r\n" +
            "Connection: close\r\n" +
            "transferMode.dlna.org: Streaming\r\n" +
            "contentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=1;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.flush()
        if (streamFormat == DlnaPcmHttpFormat.WAV) {
            output.write(wavHeader(format.sampleRate, format.channelCount, -1L))
        }
        writePcmPacket(output, packet)

        // Media3 signals end-of-stream at individual media-item boundaries as
        // well as at the end of the whole playlist. The tap is reset by the
        // player transition listener when the next item starts. Wait briefly
        // before closing the one live WAV response so a normal queue transition
        // can continue on the same renderer URI.
        val endGrace = DlnaStreamEndGrace(DEFAULT_TRACK_BOUNDARY_GRACE_NANOS)
        while (running.get()) {
            if (tap.hasOverflowed()) return StreamResult.FAILED
            val nextPacket = tap.takePacket(250L)
            if (nextPacket != null) {
                endGrace.reset()
                writePcmPacket(output, nextPacket)
            } else if (tap.hasOverflowed()) {
                return StreamResult.FAILED
            } else if (endGrace.shouldFinish(tap.isStreamEnded(), System.nanoTime())) {
                break
            }
        }
        output.flush()
        return if (running.get()) StreamResult.COMPLETED else StreamResult.FAILED
    }

    private fun contentType(): String = dlnaPcmContentType(streamFormat)

    private fun writePcmPacket(output: OutputStream, packet: ByteArray) {
        if (streamFormat == DlnaPcmHttpFormat.L16) {
            output.write(pcm16LittleEndianToBigEndian(packet))
        } else {
            output.write(packet)
        }
    }

    private fun wavHeader(sampleRate: Int, channels: Int, pcmBytes: Long): ByteArray =
        buildDlnaWavHeader(sampleRate, channels, pcmBytes)

    private fun writeError(client: Socket, code: Int, reason: String) {
        val body = "HTTP/1.1 $code $reason\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
        client.getOutputStream().write(body.toByteArray(Charsets.US_ASCII))
    }

    private fun findLocalIpv4(): String? {
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { network ->
                runCatching {
                    network.isUp && !network.isLoopback &&
                        networkInterfacePriority(network.name) != null
                }.getOrDefault(false)
            }
            .sortedBy { network -> networkInterfacePriority(network.name) ?: Int.MAX_VALUE }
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

    @Synchronized
    override fun close() {
        running.set(false)
        runCatching { activeClient?.close() }
        activeClient = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        requestPath = ""
        mediaGetAccepted = false

        // Do not discard the worker reference before it has actually exited.
        // Otherwise an immediate restart could let the old worker observe the
        // new running=true flag and shut down the newly started server.
        val stoppingWorker = worker
        if (stoppingWorker != null && stoppingWorker !== Thread.currentThread()) {
            runCatching { stoppingWorker.join(1500L) }
        }
        if (worker === stoppingWorker && stoppingWorker?.isAlive != true) {
            worker = null
        }
    }
}


/** Convert interleaved PCM16 little-endian samples to DLNA L16 network byte order. */
internal fun pcm16LittleEndianToBigEndian(pcm: ByteArray): ByteArray {
    require(pcm.size % 2 == 0) { "PCM16 payload must contain complete samples" }
    return ByteArray(pcm.size).also { network ->
        var index = 0
        while (index < pcm.size) {
            network[index] = pcm[index + 1]
            network[index + 1] = pcm[index]
            index += 2
        }
    }
}

/** Build the 44-byte PCM16 WAV header used by the live DLNA HTTP response. */
internal fun buildDlnaWavHeader(sampleRate: Int, channels: Int, pcmBytes: Long): ByteArray {
    require(sampleRate > 0) { "WAV sample rate must be positive" }
    require(channels in 1..2) { "DLNA WAV output supports one or two channels" }
    val bytesPerSample = 2
    val blockAlign = channels * bytesPerSample
    require(sampleRate <= Int.MAX_VALUE / blockAlign) { "WAV byte rate exceeds the RIFF field limit" }
    require(pcmBytes == -1L || pcmBytes in 0L..(Int.MAX_VALUE.toLong() - 36L)) {
        "WAV payload length must be -1 for streaming or fit in a RIFF chunk"
    }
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

/**
 * Prefer interfaces that can normally reach a local DLNA renderer. VPN and
 * cellular tunnel interfaces are deliberately excluded: advertising their
 * address to a Sony receiver on the home LAN produces an unreachable URL.
 */
internal fun networkInterfacePriority(interfaceName: String): Int? {
    val name = interfaceName.lowercase(java.util.Locale.ROOT)
    return when {
        name.startsWith("wlan") || name.startsWith("wifi") -> 0
        name.startsWith("eth") || name.startsWith("en") -> 1
        name.startsWith("swlan") || name.startsWith("ap") -> 2
        listOf(
            "tun", "tap", "ppp", "wg", "wireguard", "utun", "vpn",
            "tailscale", "zerotier", "zt", "ipsec", "xfrm", "clat",
            "rmnet", "ccmni", "dummy", "gre"
        ).any(name::startsWith) -> null
        else -> 3
    }
}

private class HttpLineTooLongException : Exception()

private fun BufferedInputStream.readLineAscii(maxBytes: Int): String? {
    val bytes = ArrayList<Byte>()
    while (true) {
        val value = read()
        if (value < 0) return null
        if (value == 13) {
            if (read() != 10) return null
            break
        }
        if (value == 10 || (value < 32 && value != 9) || value > 126) return null
        if (bytes.size >= maxBytes) throw HttpLineTooLongException()
        bytes.add(value.toByte())
    }
    return String(bytes.toByteArray(), Charsets.US_ASCII)
}


/** Reject obsolete folded headers and malformed field names before serving media. */
internal fun isValidDlnaRequestHeader(line: String): Boolean {
    if (line.isEmpty() || line.first() == ' ' || line.first() == '\t') return false
    val colon = line.indexOf(':')
    if (colon <= 0) return false
    val name = line.substring(0, colon)
    return name.all { character ->
        val code = character.code
        code in 65..90 || code in 97..122 || code in 48..57 ||
            character in "!#$%&'*+-.^_|~" || code == 96
    }
}

/** Strict HTTP/1.x request-line parser for the single-resource DLNA PCM endpoint. */
internal data class DlnaHttpRequestLine(
    val method: String,
    val target: String,
    val version: String
)

internal fun parseDlnaHttpRequestLine(line: String): DlnaHttpRequestLine? {
    val firstSpace = line.indexOf(' ')
    if (firstSpace <= 0) return null
    val secondSpace = line.indexOf(' ', firstSpace + 1)
    if (secondSpace <= firstSpace + 1 || secondSpace == line.lastIndex) return null
    if (line.indexOf(' ', secondSpace + 1) >= 0) return null

    val method = line.substring(0, firstSpace)
    if (method.any { character ->
            val code = character.code
            !(code in 65..90 || code in 97..122 || code in 48..57 ||
                character in "!#$%&'*+-.^_|~" || code == 96)
        }) return null

    val target = line.substring(firstSpace + 1, secondSpace)
    if (!target.startsWith('/') || target.any { it.code <= 32 || it.code >= 127 }) return null
    val version = line.substring(secondSpace + 1)
    if (version != "HTTP/1.0" && version != "HTTP/1.1") return null
    return DlnaHttpRequestLine(method, target, version)
}
