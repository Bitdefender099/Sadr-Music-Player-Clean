package com.sadr.musicplayer

import android.content.ContentResolver
import android.net.Uri
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Serves exactly one selected ContentResolver URI to a DLNA renderer.
 * Supports GET, HEAD, single byte ranges, bounded concurrent clients and a
 * per-instance unguessable path token. The file itself is never copied to RAM.
 */
class LocalMediaHttpServer private constructor(
    private val resolver: ContentResolver?,
    private val mediaUri: Uri?,
    private val sourceFile: File?
) : AutoCloseable {
    constructor(resolver: ContentResolver, mediaUri: Uri) : this(resolver, mediaUri, null)
    constructor(file: File) : this(null, null, file)
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var clientExecutor: ThreadPoolExecutor? = null
    @Volatile private var resourceLength: Long = -1L
    @Volatile private var mimeType: String = "application/octet-stream"
    @Volatile private var requestPath: String = ""

    private val activeClients = ConcurrentHashMap.newKeySet<Socket>()

    @Synchronized
    fun start(): String {
        check(worker?.isAlive != true) { "Previous HTTP server worker is still stopping" }
        if (worker?.isAlive == false) worker = null
        check(running.compareAndSet(false, true)) { "HTTP server is already running" }
        try {
            if (sourceFile != null) {
                check(sourceFile.isFile && sourceFile.canRead()) { "Exported audio file is not readable" }
                resourceLength = sourceFile.length()
                mimeType = "audio/mp4"
            } else {
                val activeResolver = requireNotNull(resolver)
                val activeUri = requireNotNull(mediaUri)
                val descriptor = activeResolver.openAssetFileDescriptor(activeUri, "r")
                    ?: throw IllegalStateException("فایل انتخاب‌شده قابل خواندن نیست")
                resourceLength = descriptor.use { it.length }
                mimeType = sanitizeMediaMimeType(activeResolver.getType(activeUri))
            }

            val address = findLocalIpv4()
                ?: throw IllegalStateException("آدرس IPv4 شبکهٔ Wi-Fi پیدا نشد")
            val bindAddress = InetAddress.getByName(address)
            val socket = ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(bindAddress, 0), 16)
            }
            serverSocket = socket
            requestPath = "/" + UUID.randomUUID().toString().replace("-", "")

            clientExecutor = ThreadPoolExecutor(
                2,
                4,
                30L,
                TimeUnit.SECONDS,
                ArrayBlockingQueue(16),
                { task -> Thread(task, "Sadr-DLNA-client").apply { isDaemon = true } },
                ThreadPoolExecutor.AbortPolicy()
            )

            worker = thread(name = "Sadr-DLNA-HTTP", isDaemon = true) {
                while (running.get()) {
                    try {
                        val client = socket.accept()
                        activeClients.add(client)
                        try {
                            clientExecutor?.execute {
                                try {
                                    client.use { serve(it) }
                                } catch (_: Exception) {
                                    // A renderer may close a request at any time.
                                } finally {
                                    activeClients.remove(client)
                                }
                            } ?: run {
                                activeClients.remove(client)
                                client.close()
                            }
                        } catch (_: Exception) {
                            activeClients.remove(client)
                            runCatching { client.close() }
                        }
                    } catch (_: SocketException) {
                        if (running.get()) running.set(false)
                    } catch (_: Exception) {
                        if (!running.get()) break
                    }
                }
            }

            return "http://$address:${socket.localPort}$requestPath"
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    private fun serve(client: Socket) {
        client.soTimeout = 15000
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = input.readLineAscii() ?: return
        val parsedRequest = parseLocalMediaHttpRequestLine(requestLine)
        if (parsedRequest == null) {
            writeError(client.getOutputStream(), 400, "Bad Request")
            return
        }

        val method = parsedRequest.method
        if (method != "GET" && method != "HEAD") {
            writeError(client.getOutputStream(), 405, "Method Not Allowed")
            return
        }
        if (parsedRequest.target != requestPath) {
            writeError(client.getOutputStream(), 404, "Not Found")
            return
        }

        var rangeHeader: String? = null
        var contentLengthSeen = false
        var headerBytes = 0
        var headersTerminated = false
        while (true) {
            val line = input.readLineAscii() ?: break
            headerBytes += line.length + 2 // Include CRLF in the aggregate limit.
            if (headerBytes > 16384) {
                writeError(client.getOutputStream(), 431, "Request Header Fields Too Large")
                return
            }
            if (line.isEmpty()) {
                headersTerminated = true
                break
            }
            val header = parseLocalMediaHttpHeader(line)
            if (header == null) {
                writeError(client.getOutputStream(), 400, "Malformed Header")
                return
            }
            val headerName = header.name
            val headerValue = header.value
            if (!isSupportedLocalMediaRequestHeader(header)) {
                // This endpoint never accepts request bodies. Reject framing
                // headers rather than leaving unread bytes on a reusable socket.
                writeError(client.getOutputStream(), 400, "Request Body Not Supported")
                return
            }
            if (headerName.equals("Content-Length", ignoreCase = true)) {
                if (contentLengthSeen) {
                    writeError(client.getOutputStream(), 400, "Duplicate Content-Length")
                    return
                }
                contentLengthSeen = true
            }
            if (headerName.equals("Range", ignoreCase = true)) {
                if (rangeHeader != null) {
                    writeError(client.getOutputStream(), 400, "Duplicate Range Header")
                    return
                }
                rangeHeader = headerValue
            }
        }
        if (!headersTerminated) {
            writeError(client.getOutputStream(), 400, "Incomplete Request Headers")
            return
        }

        val length = resourceLength
        // If the provider cannot report a length, ignore Range and return
        // the full representation rather than rejecting an otherwise playable file.
        val range = if (length >= 0L) parseSingleByteRange(rangeHeader, length) else null
        if (rangeHeader != null && length >= 0L && range == null) {
            val out = client.getOutputStream()
            out.write(
                (
                    "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                        "Content-Range: bytes */$length\r\n" +
                        "Connection: close\r\nContent-Length: 0\r\n\r\n"
                    ).toByteArray(Charsets.US_ASCII)
            )
            out.flush()
            return
        }

        val start = range?.first ?: 0L
        val end = range?.last ?: if (length >= 0L) length - 1L else -1L
        val responseLength = if (length == 0L) 0L else if (end >= start) end - start + 1L else -1L
        val status = if (range != null) "206 Partial Content" else "200 OK"
        val headers = StringBuilder()
            .append("HTTP/1.1 $status\r\n")
            .append("Content-Type: $mimeType\r\n")
            .append(if (length >= 0L) "Accept-Ranges: bytes\r\n" else "")
            .append("Connection: close\r\n")
            .append("transferMode.dlna.org: Streaming\r\n")
            .append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
        if (responseLength >= 0L) headers.append("Content-Length: $responseLength\r\n")
        if (range != null) headers.append("Content-Range: bytes $start-$end/$length\r\n")
        headers.append("\r\n")

        val out = client.getOutputStream()
        out.write(headers.toString().toByteArray(Charsets.US_ASCII))
        out.flush()
        if (method == "HEAD" || responseLength == 0L) return

        fun streamResource(file: FileInputStream) {
            file.use { input ->
                skipFully(input, start)
                val buffer = ByteArray(32 * 1024)
                var remaining = responseLength
                while (running.get() && (remaining < 0L || remaining > 0L)) {
                    val requestSize = if (remaining < 0L) {
                        buffer.size
                    } else {
                        minOf(buffer.size.toLong(), remaining).toInt()
                    }
                    val count = input.read(buffer, 0, requestSize)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                    if (remaining > 0L) remaining -= count
                }
                out.flush()
            }
        }
        val file = sourceFile
        if (file != null) {
            streamResource(file.inputStream())
        } else {
            requireNotNull(resolver).openAssetFileDescriptor(requireNotNull(mediaUri), "r")?.use { asset ->
                // createInputStream honors both startOffset and declaredLength.
                // Reading fileDescriptor directly can expose bytes beyond a sliced
                // provider asset when its declared length is unknown.
                streamResource(asset.createInputStream())
            }
        }
    }


    private fun skipFully(stream: FileInputStream, byteCount: Long) {
        var remaining = byteCount.coerceAtLeast(0L)
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (stream.read() < 0) throw IllegalStateException("پایان غیرمنتظره فایل هنگام جست‌وجو")
                remaining--
            }
        }
    }

    private fun writeError(output: OutputStream, code: Int, reason: String) {
        output.write(
            "HTTP/1.1 $code $reason\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
                .toByteArray(Charsets.US_ASCII)
        )
        output.flush()
    }

    private fun findLocalIpv4(): String? {
        // Use the same LAN-first policy as the live PCM server. Advertising a
        // VPN or cellular-tunnel address makes the renderer's HTTP URL unreachable.
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { network ->
                runCatching {
                    network.isUp && !network.isLoopback &&
                        networkInterfacePriority(network.name) != null
                }.getOrDefault(false)
            }
            .sortedBy { networkInterfacePriority(it.name) ?: Int.MAX_VALUE }

        for (network in interfaces) {
            val addresses = network.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address is Inet4Address &&
                    !address.isLoopbackAddress &&
                    !address.isLinkLocalAddress
                ) {
                    return address.hostAddress
                }
            }
        }
        return null
    }

    @Synchronized
    override fun close() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeClients.forEach { client -> runCatching { client.close() } }
        activeClients.clear()
        clientExecutor?.shutdownNow()
        clientExecutor = null
        requestPath = ""

        // Wait for the accept loop to exit before allowing an immediate restart.
        // Otherwise an old worker could observe the new running=true flag and
        // accidentally stop the newly created server after its socket closes.
        val stoppingWorker = worker
        if (stoppingWorker != null && stoppingWorker !== Thread.currentThread()) {
            runCatching { stoppingWorker.join(1500L) }
        }
        if (worker === stoppingWorker && stoppingWorker?.isAlive != true) {
            worker = null
        }
    }
}

private fun BufferedInputStream.readLineAscii(): String? =
    readStrictAsciiHttpLine(this)

internal data class LocalMediaHttpHeader(
    val name: String,
    val value: String
)

/** Parse a single HTTP header field, rejecting invalid names and control bytes. */
internal fun parseLocalMediaHttpHeader(line: String): LocalMediaHttpHeader? {
    if (line.any { it.code < 0x20 && it != '\t' || it.code > 0x7e }) return null
    val separator = line.indexOf(':')
    if (separator <= 0) return null
    val name = line.substring(0, separator)
    if (!name.matches(Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+"))) return null
    return LocalMediaHttpHeader(name, line.substring(separator + 1).trim())
}

internal fun isSupportedLocalMediaRequestHeader(header: LocalMediaHttpHeader): Boolean =
    when {
        header.name.equals("Transfer-Encoding", ignoreCase = true) -> false
        header.name.equals("Content-Length", ignoreCase = true) -> header.value.matches(Regex("0+"))
        else -> true
}

internal data class LocalMediaHttpRequestLine(
    val method: String,
    val target: String,
    val version: String
)

/** Parse one strict HTTP/1.x request-line without whitespace normalization. */
internal fun parseLocalMediaHttpRequestLine(line: String): LocalMediaHttpRequestLine? {
    if (line.any { it.code < 0x20 || it.code > 0x7e }) return null
    val parts = line.split(' ')
    if (parts.size != 3 || parts.any { it.isEmpty() }) return null
    val method = parts[0]
    val target = parts[1]
    val version = parts[2]
    if (!method.matches(Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+"))) return null
    if (!target.startsWith("/") || target.contains('#')) return null
    if (version !in setOf("HTTP/1.0", "HTTP/1.1")) return null
    return LocalMediaHttpRequestLine(method, target, version)
}

/**
 * HTTP lines must end in CRLF. A bare LF, bare CR, invalid control/non-ASCII
 * byte, oversized line, or EOF before CRLF is rejected rather than normalized.
 */
internal fun readStrictAsciiHttpLine(input: java.io.InputStream, maxBytes: Int = 8192): String? {
    require(maxBytes > 0)
    val bytes = ByteArray(maxBytes)
    var size = 0
    while (true) {
        val value = input.read()
        if (value < 0) return null
        if (value == 13) {
            if (input.read() != 10) return null
            return String(bytes, 0, size, Charsets.US_ASCII)
        }
        if (value == 10 || (value < 32 && value != 9) || value > 126) return null
        if (size >= maxBytes) return null
        bytes[size++] = value.toByte()
    }
}


/** Parses one RFC-style byte range. Multiple ranges are intentionally unsupported. */
internal fun parseSingleByteRange(header: String?, length: Long): LongRange? {
    if (header == null || length <= 0L) return null
    if (!header.startsWith("bytes=", ignoreCase = true)) return null
    val value = header.substringAfter('=').trim()
    if (value.contains(',')) return null
    val parts = value.split('-', limit = 2)
    if (parts.size != 2) return null

    val first = parts[0].trim()
    val last = parts[1].trim()
    if (first.isEmpty()) {
        if (!last.matches(Regex("[0-9]+"))) return null
        val suffixLength = last.toLongOrNull() ?: return null
        if (suffixLength <= 0L) return null
        val start = (length - suffixLength).coerceAtLeast(0L)
        return start..(length - 1L)
    }

    if (!first.matches(Regex("[0-9]+"))) return null
    if (last.isNotEmpty() && !last.matches(Regex("[0-9]+"))) return null
    val start = first.toLongOrNull() ?: return null
    val requestedEnd = if (last.isEmpty()) length - 1L else last.toLongOrNull() ?: return null
    if (start < 0L || start >= length || requestedEnd < start) return null
    return start..minOf(requestedEnd, length - 1L)
}


/** Accept only a conservative bare MIME type before placing provider data in an HTTP header. */
internal fun sanitizeMediaMimeType(value: String?): String {
    val candidate = value?.trim().orEmpty()
    val safeMimeType = Regex("^[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+$")
    return if (candidate.length <= 127 && safeMimeType.matches(candidate)) {
        candidate
    } else {
        "application/octet-stream"
    }
}
