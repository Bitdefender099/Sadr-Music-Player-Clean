package com.sadr.musicplayer

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val player = ExoPlayer.Builder(this).build()
        setContent { SadrPlayer(player) }
    }
    override fun onDestroy() { super.onDestroy() }
}

@Composable
private fun SadrPlayer(player: ExoPlayer) {
    var selectedName by remember { mutableStateOf("هنوز آهنگی انتخاب نشده") }
    var playing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let {
            val name = it.lastPathSegment?.substringAfterLast('/') ?: "فایل صوتی"
            selectedName = name
            player.setMediaItem(MediaItem.fromUri(it))
            player.prepare()
            player.play()
            playing = true
        }
    }
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFFB69CFF), secondary = Color(0xFF69D8D0),
        background = Color(0xFF0B0D14), surface = Color(0xFF171B27)
    )) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF20243A), Color(0xFF090B11)))).padding(22.dp)) {
            Column(Modifier.fillMaxWidth().align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text("SADR", color = Color(0xFFB69CFF), fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
                Text("Music Player", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Brush.linearGradient(listOf(Color(0xFF554B82), Color(0xFF202D45), Color(0xFF132D35))), RoundedCornerShape(28.dp)), contentAlignment = Alignment.Center) {
                    Text("♫", color = Color.White.copy(alpha = .9f), fontSize = 112.sp)
                }
                Text(selectedName, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("پخش‌کننده محلی نسخه آغازین", color = Color.LightGray, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { picker.launch(arrayOf("audio/*")) }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("انتخاب موسیقی")
                    }
                    FilledIconButton(onClick = { if (playing) player.pause() else player.play(); playing = !playing }, enabled = selectedName != "هنوز آهنگی انتخاب نشده") {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "پخش یا توقف")
                    }
                    FilledIconButton(onClick = { player.stop(); playing = false }) { Icon(Icons.Default.Stop, contentDescription = "توقف") }
                }
                Text("خروجی بلوتوث از مسیر استاندارد اندروید پشتیبانی می‌شود", color = Color(0xFF9CA3B8), fontSize = 11.sp)
            }
        }
    }
}
