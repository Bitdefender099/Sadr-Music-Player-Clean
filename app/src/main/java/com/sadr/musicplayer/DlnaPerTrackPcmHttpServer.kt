package com.sadr.musicplayer

import androidx.media3.common.util.UnstableApi

import java.io.BufferedInputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * HTTP transport for one immutable URL per playlist item.
 *
 * Instances are deliberately single-use: close/failure shuts down the worker pool
 * and coordinator permanently. Create a fresh server for each DLNA session.
 *
 * The accept loop never performs media I/O. A bounded worker pool can hold the
 * current GET and a prefetched next GET concurrently, while the coordinator
 * grants exactly one worker permission to consume the shared PCM queue.
 */
@UnstableApi
internal class DlnaPerTrackPcmHttpServer(
    private val tap: DlnaTrackPcmSource,
    private val onStreamFailed: () -> Unit = {},
    private val onStreamCompleted: () -> Unit = {},
    private val bindAddress: InetAddress? = null
) : AutoCloseable {
    private val running = AtomicBoolean(false)
    private val startedOnce = AtomicBoolean(false)
    private val coordinator = DlnaTrackStreamCoordinator()
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val workers = ThreadPoolExecutor(
        2, 2, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(4),
        { task -> Thread(task, "Nova-DLNA-track-client").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )
    @Volatile private var listener: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null
    @Volatile private var firstGetDeadlineNanos = 0L
    @Volatile private var firstGetSeen = false
    @Volatile private var baseUrl = ""

    fun start(): String {
        check(startedOnce.compareAndSet(false, true)) {
            "Per-track DLNA server instances cannot be restarted; create a new instance"
        }
        check(running.compareAndSet(false, true)) { "Per-track DLNA server is already running" }
        try {
            val address = bindAddress ?: findLocalIpv4()
                ?: error("آدرس IPv4 شبکهٔ Wi-Fi پیدا نشد")
            val socket = ServerSocket().apply {
                reuseAddress = true
                soTimeout = 1000
                bind(java.net.InetSocketAddress(address, 0), 8)
            }
            listener = socket
            baseUrl = "http://${address.hostAddress}:${socket.localPort}"
            firstGetDeadlineNanos = System.nanoTime() + FIRST_GET_TIMEOUT_NANOS
            acceptThread = thread(name = "Nova-DLNA-track-accept", isDaemon = true) {
                acceptLoop(socket)
            }
            return baseUrl
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    fun reserveTrack(
        generation: Long,
        metadata: String,
        mimeType: String = "audio/wav"
    ): DlnaTrackResourceRegistry.Resource {
        check(running.get()) { "Per-track DLNA server is not running" }
        require(mimeType.equals("audio/wav", true) ||
            mimeType.equals("audio/x-wav", true) ||
            mimeType.equals("audio/L16;rate=48000;channels=2", true)
        ) { "Unsupported DLNA stream MIME type" }
        return coordinator.reserve(generation, mimeType, metadata)
    }

    fun activateTrack(path: String): Boolean =
        coordinator.activate(path, tap.currentPacketGeneration())

    fun mediaUrl(resource: DlnaTrackResourceRegistry.Resource): String {
        require(resource.path.startsWith("/track/")) { "Not a registered track resource" }
        check(running.get()) { "Per-track DLNA server is not running" }
        return baseUrl + resource.path
    }

    private fun acceptLoop(socket: ServerSocket) {
        try {
            while (running.get()) {
                try {
                    val client = socket.accept()
                    client.soTimeout = 15_000
                    clients.add(client)
                    try {
                        workers.execute {
                            try {
                                serve(client)
                            } catch (_: Exception) {
                                // A disconnected renderer is not a local playback failure.
                            } finally {
                                clients.remove(client)
                                runCatching { client.close() }
                            }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        clients.remove(client)
                        runCatching { client.close() }
                    }
                } catch (_: java.net.SocketTimeoutException) {
                    if (!firstGetSeen && System.nanoTime() >= firstGetDeadlineNanos) {
                        failSession()
                        break
                    }
                } catch (_: SocketException) {
                    if (running.get()) failSession()
                    break
                }
            }
        } finally {
            runCatching { socket.close() }
            if (listener === socket) listener = null
        }
    }

    private fun serve(client: Socket) {
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = readAsciiLine(input, 8192) ?: return
        val request = parseDlnaHttpRequestLine(requestLine) ?: run {
            writeError(client, 400, "Bad Request")
            return
        }
        if (request.method != "GET" && request.method != "HEAD") {
            writeError(client, 405, "Method Not Allowed")
            return
        }
        var headerBytes = 0
        var terminated = false
        while (true) {
            val line = try { readAsciiLine(input, 8192) } catch (_: LineTooLong) {
                writeError(client, 431, "Request Header Fields Too Large")
                return
            } ?: break
            headerBytes += line.length + 2
            if (headerBytes > 16_384) {
                writeError(client, 431, "Request Header Fields Too Large")
                return
            }
            if (line.isEmpty()) {
                terminated = true
                break
            }
            if (!isValidDlnaRequestHeader(line)) {
                writeError(client, 400, "Malformed Request Header")
                return
            }
        }
        if (!terminated) {
            writeError(client, 400, "Incomplete Request Headers")
            return
        }
        val resource = coordinatorResource(request.target) ?: run {
            writeError(client, 404, "Not Found")
            return
        }
        val output = client.getOutputStream()
        if (request.method == "HEAD") {
            output.write(("HTTP/1.1 200 OK\r\nContent-Type: ${resource.mimeType}\r\nConnection: close\r\n\r\n")
                .toByteArray(Charsets.US_ASCII))
            output.flush()
            return
        }

        val lease = coordinator.acquire(resource.path, GET_LEASE_TIMEOUT_MILLIS) ?: run {
            writeError(client, 410, "Track Resource Not Active")
            return
        }
        var completedNormally = false
        try {
            firstGetSeen = true
            if (!coordinator.isCurrent(lease)) return
            var firstPacket: ByteArray? = null
            var attempts = 0
            while (firstPacket == null && attempts < FIRST_PACKET_ATTEMPTS &&
                running.get() && coordinator.isCurrent(lease)
            ) {
                if (tap.hasOverflowed()) {
                    failSession()
                    return
                }
                when (val result = tap.takePacketForGeneration(lease.resource.generation, PACKET_POLL_MILLIS)) {
                    is DlnaTrackPcmReadResult.Packet -> firstPacket = result.bytes
                    DlnaTrackPcmReadResult.GenerationChanged -> return
                    DlnaTrackPcmReadResult.TimedOut -> Unit
                }
                attempts++
            }
            if (!running.get() || !coordinator.isCurrent(lease)) return
            val packet = firstPacket ?: run {
                writeError(client, 503, "PCM Stream Not Ready")
                failSession()
                return
            }
            val format = tap.currentFormat() ?: run {
                writeError(client, 503, "PCM Format Not Ready")
                failSession()
                return
            }
            output.write((
                "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: ${resource.mimeType}\r\n" +
                    "Connection: close\r\n" +
                    "transferMode.dlna.org: Streaming\r\n" +
                    "contentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=1;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n\r\n"
                ).toByteArray(Charsets.US_ASCII))
            val rawLpcm = resource.mimeType.startsWith("audio/L16", ignoreCase = true)
            if (!rawLpcm) {
                output.write(buildDlnaWavHeader(format.sampleRate, format.channelCount, -1L))
            }
            output.write(if (rawLpcm) pcm16LittleEndianToBigEndian(packet) else packet)
            output.flush()

            var endDeadline = 0L
            while (running.get() && coordinator.isCurrent(lease)) {
                if (tap.hasOverflowed()) {
                    failSession()
                    return
                }
                when (val result = tap.takePacketForGeneration(lease.resource.generation, PACKET_POLL_MILLIS)) {
                    is DlnaTrackPcmReadResult.Packet -> {
                        endDeadline = 0L
                        output.write(
                            if (rawLpcm) pcm16LittleEndianToBigEndian(result.bytes) else result.bytes
                        )
                    }
                    DlnaTrackPcmReadResult.GenerationChanged -> return
                    DlnaTrackPcmReadResult.TimedOut -> {
                        if (tap.isStreamEnded()) {
                            if (endDeadline == 0L) endDeadline = System.nanoTime() + END_GRACE_NANOS
                            if (System.nanoTime() >= endDeadline) {
                                completedNormally = true
                                break
                            }
                        } else {
                            endDeadline = 0L
                        }
                    }
                }
            }
        } finally {
            coordinator.release(lease)
        }
        if (completedNormally) runCatching { onStreamCompleted() }
    }

    private fun coordinatorResource(path: String): DlnaTrackResourceRegistry.Resource? =
        coordinator.resolveForHttp(path)

    private fun failSession() {
        if (running.compareAndSet(true, false)) {
            // Wake parked prefetch requests and stop all client workers before
            // invoking application code. A throwing/re-entrant callback cannot
            // leak sockets or leave daemon workers alive.
            coordinator.close()
            runCatching { listener?.close() }
            listener = null
            clients.forEach { runCatching { it.close() } }
            clients.clear()
            workers.shutdownNow()
            baseUrl = ""
            runCatching { onStreamFailed() }
        }
    }

    override fun close() {
        if (!running.getAndSet(false) && listener == null && acceptThread == null) return
        runCatching { listener?.close() }
        listener = null
        clients.forEach { runCatching { it.close() } }
        clients.clear()
        workers.shutdownNow()
        coordinator.close()
        val thread = acceptThread
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(1000L) }
        }
        acceptThread = null
        baseUrl = ""
    }

    private fun findLocalIpv4(): InetAddress? {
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
                    return address
                }
            }
        }
        return null
    }

    private fun readAsciiLine(input: BufferedInputStream, maxBytes: Int): String? {
        val bytes = ArrayList<Byte>()
        while (true) {
            val value = input.read()
            if (value < 0) return null
            if (value == 13) {
                if (input.read() != 10) return null
                return String(bytes.toByteArray(), Charsets.US_ASCII)
            }
            if (value == 10 || (value < 32 && value != 9) || value > 126) return null
            if (bytes.size >= maxBytes) throw LineTooLong()
            bytes.add(value.toByte())
        }
    }

    private fun writeError(client: Socket, code: Int, reason: String) {
        runCatching {
            client.getOutputStream().write(
                "HTTP/1.1 $code $reason\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
                    .toByteArray(Charsets.US_ASCII)
            )
        }
    }

    private class LineTooLong : Exception()

    private companion object {
        const val FIRST_GET_TIMEOUT_NANOS = 30_000_000_000L
        // A prefetched SetNext GET can arrive at the beginning of a long track.
        // Keep it parked until activation, retirement, or server shutdown.
        const val GET_LEASE_TIMEOUT_MILLIS = 21_600_000L
        const val PACKET_POLL_MILLIS = 250L
        const val FIRST_PACKET_ATTEMPTS = 40
        const val END_GRACE_NANOS = 3_000_000_000L
    }
}