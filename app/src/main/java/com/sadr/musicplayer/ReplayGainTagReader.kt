package com.sadr.musicplayer

import java.io.InputStream
import java.nio.charset.Charset

/**
 * Reads standard ReplayGain tags from metadata blocks without decoding audio.
 *
 * Supported containers in this first reader: ID3v2 TXXX in MP3 and the
 * Vorbis-comment metadata block in FLAC. Unknown or malformed data is ignored.
 * The reader only consumes bounded metadata and never buffers the audio stream.
 */
internal object ReplayGainTagReader {
    private const val MAX_METADATA_BYTES = 16 * 1024 * 1024

    fun read(input: InputStream, displayName: String): ReplayGainMetadata {
        val extension = displayName.substringAfterLast('.', "").lowercase()
        return when (extension) {
            "mp3" -> readId3(input)
            "flac" -> readFlac(input)
            "ogg", "oga", "opus" -> readOgg(input)
            else -> ReplayGainMetadata()
        }
    }

    private fun readId3(input: InputStream): ReplayGainMetadata {
        val header = ByteArray(10)
        if (!readFullyOrFalse(input, header) || header.copyOfRange(0, 3).decodeToString() != "ID3") {
            return ReplayGainMetadata()
        }
        val major = header[3].toInt() and 0xff
        if (major !in 3..4) return ReplayGainMetadata()
        val tagSize = synchsafe(header, 6) ?: return ReplayGainMetadata()
        if (tagSize !in 1..MAX_METADATA_BYTES) return ReplayGainMetadata()
        val tag = ByteArray(tagSize)
        if (!readFullyOrFalse(input, tag)) return ReplayGainMetadata()

        val comments = mutableListOf<Pair<String, String>>()
        var offset = 0
        while (offset + 10 <= tag.size) {
            if (tag[offset] == 0.toByte()) break
            val frameId = String(tag, offset, 4, Charsets.ISO_8859_1)
            if (frameId.any { it == '\u0000' || !it.isLetterOrDigit() }) break
            val frameSize = if (major == 4) synchsafe(tag, offset + 4)
                else unsignedInt(tag, offset + 4)
            if (frameSize == null || frameSize <= 0 || frameSize > tag.size - offset - 10) break
            val flags = (tag[offset + 8].toInt() and 0xff) shl 8 or
                (tag[offset + 9].toInt() and 0xff)
            val payloadStart = offset + 10
            if (frameId == "TXXX" && flags == 0) {
                parseUserText(tag.copyOfRange(payloadStart, payloadStart + frameSize))?.let(comments::add)
            }
            offset = payloadStart + frameSize
        }
        return ReplayGainMetadata.fromComments(comments)
    }

    private fun parseUserText(frame: ByteArray): Pair<String, String>? {
        if (frame.size < 2) return null
        val encoding = frame[0].toInt() and 0xff
        val charset = when (encoding) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> return null
        }
        val terminatorWidth = if (encoding == 1 || encoding == 2) 2 else 1
        var split = -1
        var index = 1
        while (index + terminatorWidth <= frame.size) {
            if (frame[index] == 0.toByte() &&
                (terminatorWidth == 1 || frame[index + 1] == 0.toByte())
            ) {
                split = index
                break
            }
            index += terminatorWidth
        }
        if (split < 0) return null
        val description = decode(frame, 1, split - 1, charset).trim()
        val valueStart = split + terminatorWidth
        val value = decode(frame, valueStart, frame.size - valueStart, charset).trim()
        return if (description.isNotBlank() && value.isNotBlank()) description to value else null
    }


    /**
     * Reads the second Ogg packet, which carries Vorbis comments or OpusTags.
     * Pages and packets are bounded so malformed streams cannot cause unbounded allocation.
     */
    private fun readOgg(input: InputStream): ReplayGainMetadata {
        var totalBytes = 0
        var packetIndex = 0
        val packet = java.io.ByteArrayOutputStream()

        while (totalBytes < MAX_METADATA_BYTES) {
            val pageHeader = ByteArray(27)
            if (!readFullyOrFalse(input, pageHeader)) return ReplayGainMetadata()
            totalBytes += pageHeader.size
            if (pageHeader.copyOfRange(0, 4).decodeToString() != "OggS" ||
                pageHeader[4].toInt() != 0
            ) return ReplayGainMetadata()

            val segmentCount = pageHeader[26].toInt() and 0xff
            val lacing = ByteArray(segmentCount)
            if (!readFullyOrFalse(input, lacing)) return ReplayGainMetadata()
            totalBytes += lacing.size
            val bodySize = lacing.sumOf { it.toInt() and 0xff }
            if (bodySize > MAX_METADATA_BYTES - totalBytes) return ReplayGainMetadata()
            val body = ByteArray(bodySize)
            if (!readFullyOrFalse(input, body)) return ReplayGainMetadata()
            totalBytes += bodySize

            var bodyOffset = 0
            for (lace in lacing) {
                val length = lace.toInt() and 0xff
                if (packet.size() > MAX_METADATA_BYTES - length) return ReplayGainMetadata()
                packet.write(body, bodyOffset, length)
                bodyOffset += length
                if (length < 255) {
                    val completed = packet.toByteArray()
                    packet.reset()
                    if (packetIndex == 0) {
                        val isVorbis = completed.size >= 7 &&
                            completed[0] == 1.toByte() &&
                            completed.copyOfRange(1, 7).decodeToString() == "vorbis"
                        val isOpus = completed.size >= 8 &&
                            completed.copyOfRange(0, 8).decodeToString() == "OpusHead"
                        if (!isVorbis && !isOpus) return ReplayGainMetadata()
                    } else if (packetIndex == 1) {
                        val prefixLength = when {
                            completed.size >= 7 && completed[0] == 3.toByte() &&
                                completed.copyOfRange(1, 7).decodeToString() == "vorbis" -> 7
                            completed.size >= 8 &&
                                completed.copyOfRange(0, 8).decodeToString() == "OpusTags" -> 8
                            else -> return ReplayGainMetadata()
                        }
                        return parseVorbisCommentBlock(completed.copyOfRange(prefixLength, completed.size))
                    }
                    packetIndex++
                }
            }
        }
        return ReplayGainMetadata()
    }

    private fun readFlac(input: InputStream): ReplayGainMetadata {
        val signature = ByteArray(4)
        if (!readFullyOrFalse(input, signature) ||
            signature.decodeToString() != "fLaC"
        ) return ReplayGainMetadata()

        var totalMetadata = 0
        while (true) {
            val blockHeader = ByteArray(4)
            if (!readFullyOrFalse(input, blockHeader)) return ReplayGainMetadata()
            val last = (blockHeader[0].toInt() and 0x80) != 0
            val type = blockHeader[0].toInt() and 0x7f
            val length = ((blockHeader[1].toInt() and 0xff) shl 16) or
                ((blockHeader[2].toInt() and 0xff) shl 8) or
                (blockHeader[3].toInt() and 0xff)
            totalMetadata += length
            if (length < 0 || totalMetadata > MAX_METADATA_BYTES) return ReplayGainMetadata()
            if (type == 4) {
                val block = ByteArray(length)
                if (!readFullyOrFalse(input, block)) return ReplayGainMetadata()
                return parseVorbisCommentBlock(block)
            }
            if (!skipFully(input, length)) return ReplayGainMetadata()
            if (last) return ReplayGainMetadata()
        }
    }

    private fun parseVorbisCommentBlock(block: ByteArray): ReplayGainMetadata {
        var offset = 0
        fun readLength(): Int? {
            if (offset + 4 > block.size) return null
            val value = (block[offset].toInt() and 0xff) or
                ((block[offset + 1].toInt() and 0xff) shl 8) or
                ((block[offset + 2].toInt() and 0xff) shl 16) or
                ((block[offset + 3].toInt() and 0xff) shl 24)
            offset += 4
            return value.takeIf { it >= 0 && it <= block.size - offset }
        }
        val vendorLength = readLength() ?: return ReplayGainMetadata()
        offset += vendorLength
        if (offset + 4 > block.size) return ReplayGainMetadata()
        val count = readLength() ?: return ReplayGainMetadata()
        if (count > 100_000) return ReplayGainMetadata()
        val comments = ArrayList<Pair<String, String>>(minOf(count, 64))
        repeat(count) {
            val length = readLength() ?: return ReplayGainMetadata()
            val entry = block.copyOfRange(offset, offset + length).decodeToString()
            offset += length
            val separator = entry.indexOf('=')
            if (separator > 0) comments += entry.substring(0, separator) to entry.substring(separator + 1)
        }
        return ReplayGainMetadata.fromComments(comments)
    }

    private fun synchsafe(bytes: ByteArray, offset: Int): Int? {
        if (offset < 0 || offset + 4 > bytes.size) return null
        val values = (0..3).map { bytes[offset + it].toInt() and 0xff }
        if (values.any { it and 0x80 != 0 }) return null
        return (values[0] shl 21) or (values[1] shl 14) or (values[2] shl 7) or values[3]
    }

    private fun unsignedInt(bytes: ByteArray, offset: Int): Int? {
        if (offset < 0 || offset + 4 > bytes.size) return null
        val value = ((bytes[offset].toLong() and 0xff) shl 24) or
            ((bytes[offset + 1].toLong() and 0xff) shl 16) or
            ((bytes[offset + 2].toLong() and 0xff) shl 8) or
            (bytes[offset + 3].toLong() and 0xff)
        return value.takeIf { it <= Int.MAX_VALUE }?.toInt()
    }

    private fun decode(bytes: ByteArray, offset: Int, length: Int, charset: Charset): String =
        if (length <= 0) "" else String(bytes, offset, length, charset).trim('\u0000')

    private fun readFullyOrFalse(input: InputStream, target: ByteArray): Boolean {
        var offset = 0
        while (offset < target.size) {
            val count = input.read(target, offset, target.size - offset)
            if (count <= 0) return false
            offset += count
        }
        return true
    }

    private fun skipFully(input: InputStream, count: Int): Boolean {
        var remaining = count
        val scratch = ByteArray(8192)
        while (remaining > 0) {
            val read = input.read(scratch, 0, minOf(scratch.size, remaining))
            if (read <= 0) return false
            remaining -= read
        }
        return true
    }
}
