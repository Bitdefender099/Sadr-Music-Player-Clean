package com.sadr.musicplayer

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplayGainTagReaderTest {
    @Test fun readsMp3Id3v23UserTextFrames() {
        val tag = id3v23("REPLAYGAIN_TRACK_GAIN" to "-7.25 dB", "REPLAYGAIN_TRACK_PEAK" to "0.91")
        val result = ReplayGainTagReader.read(ByteArrayInputStream(tag), "song.mp3")
        assertEquals(-7.25f, result.trackGainDb!!, 0.001f)
        assertEquals(0.91f, result.trackPeak!!, 0.001f)
    }

    @Test fun readsFlacVorbisCommentBlock() {
        val comments = listOf("REPLAYGAIN_ALBUM_GAIN=-5.0 dB", "REPLAYGAIN_ALBUM_PEAK=0.8")
        val vendor = "test"
        val payloadBytes = mutableListOf<Byte>()
        payloadBytes.addAll(littleEndian(vendor.length))
        payloadBytes.addAll(vendor.toByteArray().toList())
        payloadBytes.addAll(littleEndian(comments.size))
        comments.forEach { comment ->
            val bytes = comment.toByteArray()
            payloadBytes.addAll(littleEndian(bytes.size))
            payloadBytes.addAll(bytes.toList())
        }
        val payload = payloadBytes.toByteArray()
        val blockHeader = byteArrayOf(0x84.toByte(), ((payload.size shr 16) and 0xff).toByte(),
            ((payload.size shr 8) and 0xff).toByte(), (payload.size and 0xff).toByte())
        val flac = "fLaC".toByteArray() + blockHeader + payload
        val result = ReplayGainTagReader.read(ByteArrayInputStream(flac), "song.flac")
        assertEquals(-5f, result.albumGainDb!!, 0.001f)
        assertEquals(0.8f, result.albumPeak!!, 0.001f)
    }

    @Test fun readsOggVorbisComments() {
        val tags = vorbisComments("REPLAYGAIN_TRACK_GAIN=-6.5 dB", "REPLAYGAIN_TRACK_PEAK=0.88")
        val packet = byteArrayOf(3) + "vorbis".toByteArray() + tags
        val ogg = oggPage(byteArrayOf(1) + "vorbis".toByteArray(), packet)
        val result = ReplayGainTagReader.read(ByteArrayInputStream(ogg), "song.ogg")
        assertEquals(-6.5f, result.trackGainDb!!, 0.001f)
        assertEquals(0.88f, result.trackPeak!!, 0.001f)
    }

    @Test fun readsOpusTags() {
        val tags = vorbisComments("REPLAYGAIN_ALBUM_GAIN=-4.25 dB")
        val packet = "OpusTags".toByteArray() + tags
        val ogg = oggPage("OpusHead".toByteArray(), packet)
        val result = ReplayGainTagReader.read(ByteArrayInputStream(ogg), "song.opus")
        assertEquals(-4.25f, result.albumGainDb!!, 0.001f)
    }

    @Test fun unsupportedAndMalformedFilesFallBackToUnity() {
        assertEquals(1f, ReplayGainTagReader.read(ByteArrayInputStream(byteArrayOf(1, 2)), "song.ogg").linearGain())
        assertNull(ReplayGainTagReader.read(ByteArrayInputStream(byteArrayOf(1, 2)), "song.mp3").trackGainDb)
    }

    private fun id3v23(vararg values: Pair<String, String>): ByteArray {
        val frames = values.map { (key, value) ->
            val text = byteArrayOf(3) + key.toByteArray() + byteArrayOf(0) + value.toByteArray()
            "TXXX".toByteArray() + bigEndian(text.size) + byteArrayOf(0, 0) + text
        }.fold(byteArrayOf()) { acc, bytes -> acc + bytes }
        val size = frames.size
        return "ID3".toByteArray() + byteArrayOf(3, 0, 0,
            ((size shr 21) and 0x7f).toByte(), ((size shr 14) and 0x7f).toByte(),
            ((size shr 7) and 0x7f).toByte(), (size and 0x7f).toByte()) + frames
    }

    private fun vorbisComments(vararg comments: String): ByteArray {
        val vendor = "test".toByteArray()
        val entries = comments.map { it.toByteArray() }
        return littleEndian(vendor.size).toByteArray() + vendor +
            littleEndian(entries.size).toByteArray() +
            entries.fold(byteArrayOf()) { acc, entry ->
                acc + littleEndian(entry.size).toByteArray() + entry
            }
    }

    private fun oggPage(firstPacket: ByteArray, secondPacket: ByteArray): ByteArray {
        require(firstPacket.size < 255 && secondPacket.size < 255)
        val header = ByteArray(27)
        "OggS".toByteArray().copyInto(header)
        header[5] = 2
        header[26] = 2
        val lacing = byteArrayOf(firstPacket.size.toByte(), secondPacket.size.toByte())
        return header + lacing + firstPacket + secondPacket
    }

    private fun bigEndian(value: Int) = byteArrayOf(
        (value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte()
    )
    private fun littleEndian(value: Int) = byteArrayOf(
        value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte()
    ).toList()
}
