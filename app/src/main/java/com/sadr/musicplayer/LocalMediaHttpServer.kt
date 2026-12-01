package com.sadr.musicplayer

import android.content.ContentResolver
import android.net.Uri
import java.io.BufferedInputStream
import java.io.FileInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Serves one selected ContentResolver URI to a DLNA renderer on the local network.
 * Supports GET, HEAD and a single byte range so renderers can seek within a track.
 */
class LocalMediaHttpServer(
    private val resolver: ContentResolver,
    private val mediaUri: Uri
) : AutoCloseable {
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var resourceLength: Long = -1L
    @Volatile private var mimeType: String = "application/octet-stream"

    fun start(): String {
        check(running.compareAndSet(false, true)) { "HTTP server is already running" }
        val descriptor = resolver.openAssetFileDescriptor(mediaUri, "r")
            ?: throw IllegalStateException("فایل انتخاب‌شده قابل خواندن نیست")
        resourceLength = descriptor.use { it.length }
        mimeType = resolver.getType(mediaUri) ?: "application/octet-stream"

        val socket = try {
            ServerSocket(0, 8).apply { reuseAddress = true }
        } catch (error: Exception) {
            running.set(false)
            throw error
        }
        serverSocket = socket
        worker = thread(name = "Sadr-DLNA-HTTP", isDaemon = true) {
            while (running.get()) {
                try {
                    val client = socket.accept()
                    thread(name = "Sadr-DLNA-client", isDaemon = true) {
                        client.use { serve(it) }
                    }
                } catch (_: SocketException) {
                    if (running.get()) running.set(false)
                } catch (_: Exception) {
                    // A failed client must not stop the media server.
                }
            }
        }

        val address = findLocalIpv4()
            ?: run {
                close()
                throw IllegalStateException("آدرس IPv4 شبکهٔ Wi-Fi پیدا نشد")
            }
        return "http://$address:${socket.localPort}/track"
    }

    private fun serve(client: Socket) {
        client.soTimeout = 10000
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = input.readLineAscii() ?: return
        val requestParts = requestLine.split(' ')
        if (requestParts.size < 2) {
            writeError(client.getOutputStream(), 400, "Bad Request")
            return
        }
        val method = requestParts[0]
        if (method != "GET" && method != "HEAD") {
            writeError(client.getOutputStream(), 405, "Method Not Allowed")
            return
        }

        var rangeHeader: String? = null
        while (true) {
            val line = input.readLineAscii() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Range:", true)) rangeHeader = line.substringAfter(':').trim()
        }

        val length = resourceLength
        val range = parseRange(rangeHeader, length)
        if (rangeHeader != null && range == null) {
            val out = client.getOutputStream()
            out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$length\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            return
        }

        val start = range?.first ?: 0L
        val end = range?.last ?: if (length >= 0L) length - 1L else -1L
        val responseLength = if (end >= start) end - start + 1L else -1L
        val status = if (range != null) "206 Partial Content" else "200 OK"
        val headers = StringBuilder()
            .append("HTTP/1.1 $status\r\n")
            .append("Content-Type: $mimeType\r\n")
            .append("Accept-Ranges: bytes\r\n")
            .append("Connection: close\r\n")
            .append("transferMode.dlna.org: Streaming\r\n")
            .append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
        if (responseLength >= 0L) headers.append("Content-Length: $responseLength\r\n")
        if (range != null) headers.append("Content-Range: bytes $start-$end/$length\r\n")
        headers.append("\r\n")

        val out = client.getOutputStream()
        out.write(headers.toString().toByteArray(Charsets.US_ASCII))
        out.flush()
        if (method == "HEAD") return

        resolver.openAssetFileDescriptor(mediaUri, "r")?.use { asset ->
            val stream = FileInputStream(asset.fileDescriptor)
            stream.use { file ->
                var remainingSkip = start
                while (remainingSkip > 0L) {
                    val skipped = file.skip(remainingSkip)
                    if (skipped <= 0L) break
                    remainingSkip -= skipped
                }
                val buffer = ByteArray(64 * 1024)
                var remaining = responseLength
                while (running.get() && (remaining < 0L || remaining > 0L)) {
                    val requestSize = if (remaining < 0L) buffer.size else minOf(buffer.size.toLong(), remaining).toInt()
                    val count = file.read(buffer, 0, requestSize)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                    if (remaining > 0L) remaining -= count
                }
                out.flush()
            }
        }
    }

    private fun parseRange(header: String?, length: Long): LongRange? {
        if (header == null || length < 0L || !header.startsWith("bytes=")) return null
        val parts = header.removePrefix("bytes=").trim().split('-', limit = 2)
        if (parts.size != 2 || parts[0].isBlank()) return null
        val start = parts[0].toLongOrNull() ?: return null
        val requestedEnd = parts[1].toLongOrNull() ?: (length - 1L)
        if (start < 0L || start >= length || requestedEnd < start) return null
        return start..minOf(requestedEnd, length - 1L)
    }

    private fun writeError(output: OutputStream, code: Int, reason: String) {
        output.write("HTTP/1.1 $code $reason\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun findLocalIpv4(): String? {
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .sortedBy { network ->
                when {
                    network.name.startsWith("wlan", true) -> 0
                    network.name.startsWith("wifi", true) -> 1
                    network.name.startsWith("eth", true) -> 2
                    else -> 3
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
        runCatching { serverSocket?.close() }
        serverSocket = null
        worker = null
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
