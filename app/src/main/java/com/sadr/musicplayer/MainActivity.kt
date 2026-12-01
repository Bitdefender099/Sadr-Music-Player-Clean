package com.sadr.musicplayer

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SadrPlayer() }
    }
}

@Composable
private fun SadrPlayer() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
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
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) {
                isReady = state == Player.STATE_READY
                if (isReady) durationMs = player.duration.coerceAtLeast(0L)
                if (state == Player.STATE_ENDED) positionMs = durationMs
            }
            override fun onPlayerError(error: PlaybackException) {
                errorMessage = "پخش این فایل ممکن نیست: ${error.errorCodeName}"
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

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let {
            errorMessage = null
            selectedName = queryDisplayName(context.contentResolver, it) ?: "فایل صوتی"
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            player.setMediaItem(MediaItem.fromUri(it))
            player.prepare()
            player.play()
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Violet, secondary = Mint, background = Night, surface = Panel,
        onBackground = Color.White, onSurface = Color.White
    )) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF25233D), Color(0xFF111522), Night))
            ).padding(horizontal = 22.dp, vertical = 28.dp)
        ) {
            Column(
                Modifier.fillMaxWidth().align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Text("S A D R", color = Violet, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                Text("Music Player", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold)

                Box(
                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(30.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF62558F), Color(0xFF273D58), Color(0xFF153A3B)))),
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.size(176.dp).clip(CircleShape).background(Color.White.copy(alpha = .07f)), contentAlignment = Alignment.Center) {
                        Text("♫", color = Color.White, fontSize = 104.sp)
                    }
                }

                Text(
                    selectedName, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text("LOCAL AUDIO", color = Color(0xFF9BA4BA), fontSize = 10.sp, letterSpacing = 2.sp)

                val sliderMax = durationMs.coerceAtLeast(1L).toFloat()
                Slider(
                    value = if (isSeeking) seekPreview.coerceIn(0f, sliderMax) else positionMs.coerceIn(0L, durationMs.coerceAtLeast(0L)).toFloat(),
                    onValueChange = { seekPreview = it; isSeeking = true },
                    onValueChangeFinished = { player.seekTo(seekPreview.toLong()); positionMs = seekPreview.toLong(); isSeeking = false },
                    valueRange = 0f..sliderMax,
                    enabled = isReady && durationMs > 0L,
                    colors = SliderDefaults.colors(thumbColor = Mint, activeTrackColor = Violet, inactiveTrackColor = Color(0xFF41465A))
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatTime(if (isSeeking) seekPreview.toLong() else positionMs), color = Color(0xFFAAB1C3), fontSize = 11.sp)
                    Text(formatTime(durationMs), color = Color(0xFFAAB1C3), fontSize = 11.sp)
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    FilledTonalButton(onClick = { picker.launch(arrayOf("audio/*")) }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("انتخاب موسیقی")
                    }
                    FilledIconButton(
                        onClick = { if (player.isPlaying) player.pause() else player.play() },
                        enabled = selectedName != "هنوز آهنگی انتخاب نشده",
                        modifier = Modifier.size(58.dp)
                    ) {
                        Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "پخش یا مکث", modifier = Modifier.size(30.dp))
                    }
                    FilledIconButton(
                        onClick = { player.stop(); player.clearMediaItems(); isReady = false; isPlaying = false; positionMs = 0L; durationMs = 0L; selectedName = "هنوز آهنگی انتخاب نشده" },
                        enabled = selectedName != "هنوز آهنگی انتخاب نشده"
                    ) { Icon(Icons.Default.Stop, contentDescription = "توقف") }
                }

                errorMessage?.let { Text(it, color = Color(0xFFFF8D9A), fontSize = 12.sp) }
                Text("پخش فایل محلی • خروجی استاندارد اندروید و بلوتوث", color = Color(0xFF8993AA), fontSize = 11.sp)
            }
        }
    }
}

private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
    var cursor: Cursor? = null
    return try {
        cursor = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        if (cursor != null && cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) cursor.getString(index) else null
        } else null
    } catch (_: Exception) {
        null
    } finally {
        cursor?.close()
    }
}

private fun formatTime(milliseconds: Long): String {
    val totalSeconds = (milliseconds.coerceAtLeast(0L) / 1000L)
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
