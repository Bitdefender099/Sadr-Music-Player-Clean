
package com.sadr.musicplayer

import android.content.ContentResolver
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay

private val Night = Color(0xFF090B12)
private val Panel = Color(0xFF171B29)
private val Violet = Color(0xFFB69CFF)
private val Mint = Color(0xFF69D8D0)

private data class AudioTrack(
    val name: String,
    val uri: Uri
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SadrPlayer() }
    }
}

@Composable
private fun SadrPlayer() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val resolver = context.contentResolver
    val player = remember { ExoPlayer.Builder(context).build() }

    var songs by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var selectedIndex by remember { mutableIntStateOf(-1) }
    var selectedName by remember { mutableStateOf("هنوز آهنگی انتخاب نشده") }
    var isPlaying by remember { mutableStateOf(false) }
    var isReady by remember { mutableStateOf(false) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var seekPreview by remember { mutableFloatStateOf(0f) }
    var isSeeking by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                isReady = state == Player.STATE_READY

                if (isReady) {
                    durationMs = player.duration.coerceAtLeast(0L)
                }

                if (state == Player.STATE_ENDED) {
                    positionMs = durationMs
                }
            }

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int
            ) {
                selectedIndex = player.currentMediaItemIndex
                if (selectedIndex in songs.indices) {
                    selectedName = songs[selectedIndex].name
                }
                positionMs = 0L
            }

            override fun onPlayerError(error: PlaybackException) {
                errorMessage = "خطا در پخش: ${error.errorCodeName}"
                isPlaying = false
            }
        }

        player.addListener(listener)

        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player, isPlaying) {
        while (true) {
            if (isPlaying && !isSeeking) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                durationMs = player.duration.takeIf { it > 0L } ?: durationMs
            }
            delay(250)
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->

        uri?.let { folderUri ->
            errorMessage = null

            runCatching {
                resolver.takePersistableUriPermission(
                    folderUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )

                val foundSongs = scanAudioFolder(resolver, folderUri)

                if (foundSongs.isEmpty()) {
                    errorMessage = "هیچ فایل صوتی در این پوشه پیدا نشد"
                } else {
                    songs = foundSongs
                    selectedIndex = 0
                    selectedName = foundSongs[0].name

                    player.setMediaItems(
                        foundSongs.map { MediaItem.fromUri(it.uri) }
                    )
                    player.prepare()
                    player.play()
                }
            }.onFailure {
                errorMessage = "خطا در خواندن پوشه: ${it.message}"
            }
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Violet,
            secondary = Mint,
            background = Night,
            surface = Panel,
            onBackground = Color.White,
            onSurface = Color.White
        )
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF25233D),
                            Color(0xFF111522),
                            Night
                        )
                    )
                )
                .padding(horizontal = 20.dp, vertical = 24.dp)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {

                Text(
                    "S A D R",
                    color = Violet,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 4.sp
                )

                Text(
                    "Music Player",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )

                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.35f)
                        .clip(RoundedCornerShape(28.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color(0xFF62558F),
                                    Color(0xFF273D58),
                                    Color(0xFF153A3B)
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .size(145.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = .07f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "♫",
                            color = Color.White,
                            fontSize = 90.sp
                        )
                    }
                }

                Text(
                    selectedName,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    if (songs.isEmpty()) "LOCAL AUDIO"
                    else "${songs.size} آهنگ در کتابخانه",
                    color = Color(0xFF9BA4BA),
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                val sliderMax = durationMs.coerceAtLeast(1L).toFloat()

                Slider(
                    value = if (isSeeking) {
                        seekPreview.coerceIn(0f, sliderMax)
                    } else {
                        positionMs.coerceIn(
                            0L,
                            durationMs.coerceAtLeast(0L)
                        ).toFloat()
                    },
                    onValueChange = {
                        seekPreview = it
                        isSeeking = true
                    },
                    onValueChangeFinished = {
                        player.seekTo(seekPreview.toLong())
                        positionMs = seekPreview.toLong()
                        isSeeking = false
                    },
                    valueRange = 0f..sliderMax,
                    enabled = isReady && durationMs > 0L,
                    colors = SliderDefaults.colors(
                        thumbColor = Mint,
                        activeTrackColor = Violet,
                        inactiveTrackColor = Color(0xFF41465A)
                    )
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        formatTime(
                            if (isSeeking) seekPreview.toLong()
                            else positionMs
                        ),
                        color = Color(0xFFAAB1C3),
                        fontSize = 11.sp
                    )

                    Text(
                        formatTime(durationMs),
                        color = Color(0xFFAAB1C3),
                        fontSize = 11.sp
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    FilledTonalButton(
                        onClick = { picker.launch(null) }
                    ) {
                        Icon(
                            Icons.Default.FolderOpen,
                            contentDescription = null
                        )
                        Spacer(Modifier.width(7.dp))
                        Text("انتخاب پوشه موسیقی")
                    }

                    FilledIconButton(
                        onClick = {
                            if (player.isPlaying) player.pause()
                            else player.play()
                        },
                        enabled = selectedIndex >= 0,
                        modifier = Modifier.size(54.dp)
                    ) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause
                            else Icons.Default.PlayArrow,
                            contentDescription = "پخش یا مکث",
                            modifier = Modifier.size(29.dp)
                        )
                    }

                    FilledIconButton(
                        onClick = {
                            player.stop()
                            player.seekTo(0)
                            positionMs = 0L
                            isPlaying = false
                        },
                        enabled = selectedIndex >= 0
                    ) {
                        Icon(
                            Icons.Default.Stop,
                            contentDescription = "توقف"
                        )
                    }
                }

                errorMessage?.let {
                    Text(
                        it,
                        color = Color(0xFFFF8D9A),
                        fontSize = 12.sp
                    )
                }

                if (songs.isNotEmpty()) {
                    Text(
                        "فهرست موسیقی",
                        color = Mint,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 5.dp)
                    )

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 190.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        itemsIndexed(songs) { index, song ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (index == selectedIndex)
                                            Color(0xFF34314D)
                                        else Panel
                                    )
                                    .clickable {
                                        selectedIndex = index
                                        selectedName = song.name
                                        player.seekTo(index, 0L)
                                        player.play()
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (index == selectedIndex) "♫" else "♪",
                                    color = Mint,
                                    fontSize = 19.sp
                                )

                                Spacer(Modifier.width(12.dp))

                                Text(
                                    song.name,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )

                                if (index == selectedIndex) {
                                    Text(
                                        "در حال پخش",
                                        color = Violet,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }

                Text(
                    "پخش فایل محلی • خروجی اندروید و بلوتوث",
                    color = Color(0xFF8993AA),
                    fontSize = 10.sp
                )
            }
        }
    }
}

private fun scanAudioFolder(
    resolver: ContentResolver,
    treeUri: Uri
): List<AudioTrack> {

    val result = mutableListOf<AudioTrack>()
    val visited = mutableSetOf<String>()

    fun scan(documentId: String) {
        if (!visited.add(documentId)) return

        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                documentId
            )

        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )

        resolver.query(
            childrenUri,
            columns,
            null,
            null,
            null
        )?.use { cursor ->

            val idColumn = cursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID
            )
            val mimeColumn = cursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            val nameColumn = cursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )

            if (idColumn < 0 || mimeColumn < 0 || nameColumn < 0) {
                return@use
            }

            while (cursor.moveToNext()) {
                val id = cursor.getString(idColumn)
                val mime = cursor.getString(mimeColumn) ?: ""
                val name = cursor.getString(nameColumn) ?: ""

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    scan(id)
                } else {
                    val extension = name
                        .substringAfterLast(".", "")
                        .lowercase()

                    val audioExtensions = setOf(
                        "mp3", "flac", "wav", "m4a",
                        "aac", "ogg", "opus", "wma",
                        "aiff", "aif", "ape", "alac"
                    )

                    if (
                        mime.startsWith("audio/") ||
                        extension in audioExtensions
                    ) {
                        val fileUri =
                            DocumentsContract.buildDocumentUriUsingTree(
                                treeUri,
                                id
                            )

                        result.add(
                            AudioTrack(
                                name = name,
                                uri = fileUri
                            )
                        )
                    }
                }
            }
        }
    }

    scan(DocumentsContract.getTreeDocumentId(treeUri))

    return result.sortedBy { it.name.lowercase() }
}

private fun queryDisplayName(
    resolver: ContentResolver,
    uri: Uri
): String? {
    var cursor: Cursor? = null

    return try {
        cursor = resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )

        if (cursor != null && cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(
                OpenableColumns.DISPLAY_NAME
            )
            if (index >= 0) cursor.getString(index) else null
        } else null

    } catch (_: Exception) {
        null
    } finally {
        cursor?.close()
    }
}

private fun formatTime(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1000L
    return "%d:%02d".format(
        totalSeconds / 60L,
        totalSeconds % 60L
    )
}
