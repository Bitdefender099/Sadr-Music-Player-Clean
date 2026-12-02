package com.sadr.musicplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Loads embedded artwork first. Online Cover Art Archive lookup is strictly opt-in.
 * Successful results are cached locally; a small negative-cache marker prevents
 * repeatedly querying albums that have no available front cover.
 */
internal object AlbumArtRepository {
    @Volatile private var lastMusicBrainzRequestAt = 0L

    suspend fun load(
        context: Context,
        mediaUri: Uri,
        album: String?,
        artist: String?,
        allowOnlineLookup: Boolean
    ): Bitmap? = withContext(Dispatchers.IO) {
        val key = cacheKey(album, artist)
        val cacheDirectory = File(context.cacheDir, "nova_album_art").apply { mkdirs() }
        val cachedFile = File(cacheDirectory, "$key.jpg")
        val noArtMarker = File(cacheDirectory, "$key.none")

        // Embedded artwork is local and takes priority over any online result.
        val embedded = readEmbeddedArtwork(context, mediaUri)
        if (embedded != null) {
            runCatching { cachedFile.writeBytes(embedded.second) }
            return@withContext embedded.first
        }

        // Reuse an already-cached cover offline; the preference controls new network requests.
        if (cachedFile.isFile) {
            BitmapFactory.decodeFile(cachedFile.absolutePath)?.let { return@withContext it }
        }
        if (!allowOnlineLookup) return@withContext null
        if (noArtMarker.exists()) return@withContext null

        val albumName = album?.trim().orEmpty()
        if (albumName.isBlank()) {
            runCatching { noArtMarker.createNewFile() }
            return@withContext null
        }

        val releaseId = findReleaseId(albumName, artist?.trim().orEmpty())
        if (releaseId == null) {
            runCatching { noArtMarker.createNewFile() }
            return@withContext null
        }

        val imageBytes = downloadCover(releaseId)
        if (imageBytes == null) {
            runCatching { noArtMarker.createNewFile() }
            return@withContext null
        }

        val bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
        if (bitmap != null) {
            runCatching {
                cachedFile.writeBytes(imageBytes)
                noArtMarker.delete()
            }
        } else {
            runCatching { noArtMarker.createNewFile() }
        }
        bitmap
    }

    private fun readEmbeddedArtwork(context: Context, uri: Uri): Pair<Bitmap, ByteArray>? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val bytes = retriever.embeddedPicture ?: return null
            val bitmap = decodeEmbeddedBitmap(bytes) ?: return null
            val cachedBytes = ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)
                output.toByteArray()
            }
            bitmap to cachedBytes
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun lookupArtist(trackTitle: String?, fileName: String): String? =
        withContext(Dispatchers.IO) {
            val fileStem = fileName.substringBeforeLast('.')
            val afterHyphen = fileStem.substringAfter(" - ", fileStem)
            val filenameTitle = afterHyphen.substringAfter(" – ", afterHyphen).trim()
            val candidates = listOfNotNull(
                trackTitle?.trim()?.takeIf { it.isNotBlank() },
                filenameTitle.takeIf { it.isNotBlank() }
            ).distinct()
            for (candidate in candidates) {
                findRecordingArtist(candidate)?.let { return@withContext it }
            }
            null
        }

    private fun decodeEmbeddedBitmap(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sampleSize = 1
        val largestDimension = maxOf(bounds.outWidth, bounds.outHeight)
        while (largestDimension / sampleSize > 1_000) sampleSize *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun findRecordingArtist(title: String): String? {
        if (!waitForMusicBrainzSlot()) return null
        val query = "recording:\"" + escapeMusicBrainz(title) + "\""
        val endpoint = "https://musicbrainz.org/ws/2/recording/?query=" +
            Uri.encode(query) + "&fmt=json&limit=1"
        val json = httpGet(endpoint, "application/json") ?: return null
        return runCatching {
            val recordings = JSONObject(String(json, Charsets.UTF_8)).optJSONArray("recordings")
            val bestMatch = recordings?.optJSONObject(0)
                ?: return@runCatching null
            // Avoid silently replacing tags on weak/ambiguous title matches.
            if (bestMatch.optInt("score", 0) < 90) return@runCatching null
            val credit = bestMatch.optJSONArray("artist-credit")
            (0 until (credit?.length() ?: 0)).firstNotNullOfOrNull { index ->
                val item = credit?.optJSONObject(index) ?: return@firstNotNullOfOrNull null
                item.optString("name").takeIf { it.isNotBlank() }
                    ?: item.optJSONObject("artist")?.optString("name")?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun findReleaseId(album: String, artist: String): String? {
        if (!waitForMusicBrainzSlot()) return null
        val query = buildString {
            append("release:\"").append(escapeMusicBrainz(album)).append("\"")
            if (artist.isNotBlank()) {
                append(" AND artist:\"").append(escapeMusicBrainz(artist)).append("\"")
            }
        }
        val endpoint = "https://musicbrainz.org/ws/2/release/?query=" +
            Uri.encode(query) + "&fmt=json&limit=1"
        val json = httpGet(endpoint, "application/json") ?: return null
        return runCatching {
            val releases = JSONObject(String(json, Charsets.UTF_8)).optJSONArray("releases")
            releases?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun waitForMusicBrainzSlot(): Boolean {
        return try {
            synchronized(this) {
                val waitMs = 1_100L - (System.currentTimeMillis() - lastMusicBrainzRequestAt)
                if (waitMs > 0L) Thread.sleep(waitMs)
                lastMusicBrainzRequestAt = System.currentTimeMillis()
            }
            true
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun downloadCover(releaseId: String): ByteArray? {
        val url = "https://coverartarchive.org/release/$releaseId/front-500"
        return httpGet(url, "image/*", maxBytes = 6 * 1024 * 1024)
    }

    private fun httpGet(
        address: String,
        accept: String,
        maxBytes: Int = 1024 * 1024
    ): ByteArray? {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7_000
            readTimeout = 9_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "NovaAI/1.1.0 (Android music player)")
        }
        return try {
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > maxBytes) return null
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun cacheKey(album: String?, artist: String?): String {
        val raw = "${artist.orEmpty().trim().lowercase(Locale.ROOT)}|${album.orEmpty().trim().lowercase(Locale.ROOT)}"
        return MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun escapeMusicBrainz(value: String): String =
        value.replace("\\", " ").replace("\"", " ").replace(":", " ")
}
