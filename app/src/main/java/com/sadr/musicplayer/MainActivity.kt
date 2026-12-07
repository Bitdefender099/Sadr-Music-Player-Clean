@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.sadr.musicplayer

import android.content.ContentResolver
import android.content.ComponentName
import android.content.Intent
import android.database.Cursor
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Night = Color(0xFF090B12)
private val Panel = Color(0xFF171B29)
private val Violet = Color(0xFFB69CFF)
private val Mint = Color(0xFF69D8D0)

private data class AudioTrack(
    val name: String,
    val uri: Uri,
    val artist: String? = null,
    val album: String? = null,
    val title: String? = null,
    val genre: String? = null,
    val folderPath: String = "",
    val replayGain: ReplayGainMetadata = ReplayGainMetadata()
)

private fun mediaItemsFor(tracks: List<AudioTrack>): List<MediaItem> =
    tracks.map { track ->
        MediaItem.Builder()
            .setMediaId(track.replayGain.toMediaId(track.uri.toString()))
            .setUri(track.uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title?.takeIf(String::isNotBlank) ?: track.name)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                    .build()
            )
            .build()
    }

class MainActivity : ComponentActivity() {
    private var mediaController by mutableStateOf<androidx.media3.session.MediaController?>(null)
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaController>? = null
    private var startupCrashReport by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val diagnostics = getSharedPreferences("nova_ai_diagnostics", Context.MODE_PRIVATE)
        startupCrashReport = diagnostics.getString("last_crash_report", null)
        diagnostics.edit().putString("startup_phase", "activity_onCreate").apply()
        setContent {
            val crashReport = startupCrashReport
            if (crashReport != null) {
                val context = androidx.compose.ui.platform.LocalContext.current
                Column(
                    Modifier.fillMaxSize().background(Color(0xFF090B12)).padding(20.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("Nova AI encountered an error", color = Color.White, fontSize = 22.sp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Copy this report and send it in the ChatGPT conversation. It identifies the exact startup failure.",
                        color = Color(0xFFB7A5E8)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        crashReport,
                        color = Color(0xFFD8DCE8),
                        fontSize = 10.sp,
                        modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    )
                    Button(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Nova AI crash report", crashReport))
                            android.widget.Toast.makeText(context, "Crash report copied", android.widget.Toast.LENGTH_LONG).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Copy crash report") }
                    OutlinedButton(
                        onClick = {
                            diagnostics.edit().remove("last_crash_report").putString("startup_phase", "retry_requested").apply()
                            startupCrashReport = null
                            recreate()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Clear report and retry") }
                }
            } else {
                val controller = mediaController
                val service by NovaPlaybackService.serviceState.collectAsState()
                val currentService = service
                if (controller != null && currentService != null) {
                    NavaYarEntry(controller, currentService)
                } else {
                    Box(
                        Modifier.fillMaxSize().background(Color(0xFF090B12)),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = Color(0xFFB69CFF))
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (startupCrashReport != null || controllerFuture != null) return
        getSharedPreferences("nova_ai_diagnostics", Context.MODE_PRIVATE)
            .edit().putString("startup_phase", "media_controller_start").apply()
        val token = androidx.media3.session.SessionToken(
            this,
            ComponentName(this, NovaPlaybackService::class.java)
        )
        val future = androidx.media3.session.MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            runCatching { future.get() }.onSuccess { resolved ->
                if (controllerFuture === future && !isFinishing && !isDestroyed) {
                    mediaController = resolved
                }
            }
        }, { command -> runOnUiThread(command) })
    }

    override fun onStop() {
        mediaController = null
        controllerFuture?.let { androidx.media3.session.MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }
}

@Composable
private fun NavaYarEntry(
    player: androidx.media3.common.Player,
    service: NovaPlaybackService
) {
    var splashFinished by remember { mutableStateOf(false) }
    val pulse = rememberInfiniteTransition(label = "nava-yar-splash")
    val glow = pulse.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse
        ),
        label = "logo-glow"
    )
    var visibleLogoLetters by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        for (index in 1..7) {
            visibleLogoLetters = index
            delay(115)
        }
        delay(945)
        splashFinished = true
    }
    if (splashFinished) {
        SadrPlayer(player, service)
    } else {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(Color(0xFF050611), Color(0xFF17112D), Color(0xFF071C32))
                )
            ),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(156.dp).clip(RoundedCornerShape(42.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF30204F), Color(0xFF101A31), Color(0xFF18364A))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "♫",
                        color = Color(0xFFE5C9FF).copy(alpha = glow.value),
                        fontSize = 104.sp,
                        fontWeight = FontWeight.Light
                    )
                }
                Spacer(Modifier.height(28.dp))
                Row(horizontalArrangement = Arrangement.Center) {
                    "Nova AI".forEachIndexed { index, character ->
                        val letterAlpha by animateFloatAsState(
                            targetValue = if (index < visibleLogoLetters) glow.value else 0f,
                            animationSpec = tween(durationMillis = 220),
                            label = "nova-letter-$index"
                        )
                        Text(
                            character.toString(),
                            color = Color.White.copy(alpha = letterAlpha),
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Smart Music & DLNA Player",
                    color = Color(0xFFB7A5E8),
                    fontSize = 13.sp,
                    letterSpacing = 1.sp
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun SadrPlayer(
    player: androidx.media3.common.Player,
    service: NovaPlaybackService
) {
    val dsp = service.dsp
    val dlnaPcmTap = service.dlnaPcmTap
    val context = androidx.compose.ui.platform.LocalContext.current
    val resolver = context.contentResolver
    remember(context) {
        context.getSharedPreferences("nova_ai_diagnostics", Context.MODE_PRIVATE)
            .edit().putString("startup_phase", "main_ui_composition").commit()
    }
    val languagePreferences = remember(context) {
        context.getSharedPreferences("nova_ai_language", Context.MODE_PRIVATE)
    }
    val deviceLanguage = remember(context) {
        val systemLanguage = context.resources.configuration.locales[0]?.language ?: "en"
        if (systemLanguage in setOf("en", "fa", "ru", "ar")) systemLanguage else "en"
    }
    var uiLanguage by remember {
        mutableStateOf(
            languagePreferences.getString("language", null)?.let { saved ->
                if (saved == "system") deviceLanguage else saved
            } ?: deviceLanguage
        )
    }
    var languageMenuExpanded by remember { mutableStateOf(false) }
    var showFirstRunLanguageChoice by remember {
        mutableStateOf(!languagePreferences.getBoolean("language_setup_completed", false))
    }
    var showCustomLanguageChoice by remember { mutableStateOf(false) }
    val onlineFeaturePreferences = remember(context) {
        context.getSharedPreferences("nova_ai_online_features", Context.MODE_PRIVATE)
    }
    var onlineAlbumArtEnabled by remember {
        mutableStateOf(onlineFeaturePreferences.getBoolean("online_album_art", false))
    }
    var onlineArtistMatchingEnabled by remember {
        mutableStateOf(onlineFeaturePreferences.getBoolean("online_artist_matching", false))
    }
    val artistIdentityPreferences = remember(context) {
        context.getSharedPreferences("nova_ai_artist_identity_cache", Context.MODE_PRIVATE)
    }
    var artistOverrides by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var albumArtBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    fun saveLanguageChoice(language: String) {
        uiLanguage = if (language == "system") deviceLanguage else language
        languagePreferences.edit()
            .putString("language", language)
            .putBoolean("language_setup_completed", true)
            .apply()
        showFirstRunLanguageChoice = false
        showCustomLanguageChoice = false
        languageMenuExpanded = false
    }
    fun languageSetupText(key: String): String {
        return when (deviceLanguage) {
            "fa" -> when (key) {
                "title" -> "زبان برنامه را انتخاب کن"
                "message" -> "زبان گوشی شما فارسی است. کدام زبان را برای Nova AI می‌خواهید؟"
                "device" -> "استفاده از زبان گوشی (فارسی)"
                "english" -> "English"
                "custom" -> "انتخاب زبان دلخواه"
                "later" -> "بعداً"
                else -> key
            }
            "ru" -> when (key) {
                "title" -> "Выберите язык приложения"
                "message" -> "Выберите язык, который хотите использовать в Nova AI."
                "device" -> "Язык телефона: Русский"
                "english" -> "English"
                "custom" -> "Выбрать другой язык"
                "later" -> "Позже"
                else -> key
            }
            "ar" -> when (key) {
                "title" -> "اختر لغة التطبيق"
                "message" -> "اختر اللغة التي تريد استخدامها في Nova AI."
                "device" -> "لغة الهاتف: العربية"
                "english" -> "English"
                "custom" -> "اختيار لغة أخرى"
                "later" -> "لاحقًا"
                else -> key
            }
            else -> when (key) {
                "title" -> "Choose app language"
                "message" -> "Choose the language you want to use in Nova AI."
                "device" -> "Use device language (English)"
                "english" -> "English"
                "custom" -> "Choose another language"
                "later" -> "Later"
                else -> key
            }
        }
    }
    fun tx(persian: String): String {
        if (uiLanguage == "fa") return persian
        val direct = when (uiLanguage) {
            "ru" -> russianUiText[persian]
            "ar" -> arabicUiText[persian]
            else -> englishUiText[persian]
        } ?: englishUiText[persian]
        if (direct != null) return direct
        val detail = persian.substringAfter(": ", "")
        return when (uiLanguage) {
            "ru" -> when {
                persian.startsWith("خطا در پخش: ") -> "Ошибка воспроизведения: " + detail
                persian.startsWith("ادامهٔ خودکار DLNA ناموفق بود: ") -> "Не удалось возобновить DLNA: " + detail
                persian.startsWith("مکث گیرنده ناموفق بود: ") -> "Не удалось приостановить устройство: " + detail
                persian.startsWith("ادامهٔ پخش گیرنده ناموفق بود: ") -> "Не удалось продолжить воспроизведение: " + detail
                persian.startsWith("خطای جست‌وجو: ") -> "Ошибка поиска: " + detail
                persian.startsWith("خطای پخش پردازش‌شده DLNA: ") -> "Ошибка обработанного воспроизведения DLNA: " + detail
                persian.startsWith("صدای پردازش‌شده برای ") -> "Обработанный звук передан на " + persian.removePrefix("صدای پردازش‌شده برای ").substringBefore(" ارسال شد") + ". Совместимость с потоковым WAV требует проверки."
                persian.startsWith("راهنمای ") -> "Справка: " + persian.removePrefix("راهنمای ")
                persian.matches(Regex("\\d+ آهنگ در کتابخانه")) -> "Треков в библиотеке: " + persian.substringBefore(" ")
                persian.matches(Regex("\\d+ گیرنده پیدا شد")) -> "Найдено устройств: " + persian.substringBefore(" ")
                else -> persian
            }
            "ar" -> when {
                persian.startsWith("خطا در پخش: ") -> "خطأ في التشغيل: " + detail
                persian.startsWith("ادامهٔ خودکار DLNA ناموفق بود: ") -> "تعذرت متابعة DLNA: " + detail
                persian.startsWith("مکث گیرنده ناموفق بود: ") -> "تعذر إيقاف جهاز الاستقبال مؤقتًا: " + detail
                persian.startsWith("ادامهٔ پخش گیرنده ناموفق بود: ") -> "تعذرت متابعة التشغيل: " + detail
                persian.startsWith("خطای جست‌وجو: ") -> "خطأ في البحث: " + detail
                persian.startsWith("خطای پخش پردازش‌شده DLNA: ") -> "خطأ في تشغيل DLNA المعالج: " + detail
                persian.startsWith("صدای پردازش‌شده برای ") -> "تم إرسال الصوت المعالج إلى " + persian.removePrefix("صدای پردازش‌شده برای ").substringBefore(" ارسال شد") + ". يجب التحقق من توافق WAV المباشر."
                persian.startsWith("راهنمای ") -> "دليل: " + persian.removePrefix("راهنمای ")
                persian.matches(Regex("\\d+ آهنگ در کتابخانه")) -> "عدد المقاطع في المكتبة: " + persian.substringBefore(" ")
                persian.matches(Regex("\\d+ گیرنده پیدا شد")) -> "الأجهزة التي تم العثور عليها: " + persian.substringBefore(" ")
                else -> persian
            }
            else -> when {
                persian.startsWith("خطا در پخش: ") -> "Playback error: " + detail
                persian.startsWith("ادامهٔ خودکار DLNA ناموفق بود: ") -> "DLNA auto-resume failed: " + detail
                persian.startsWith("مکث گیرنده ناموفق بود: ") -> "Could not pause renderer: " + detail
                persian.startsWith("ادامهٔ پخش گیرنده ناموفق بود: ") -> "Could not resume renderer: " + detail
                persian.startsWith("خطای جست‌وجو: ") -> "Search error: " + detail
                persian.startsWith("خطای پخش پردازش‌شده DLNA: ") -> "Processed DLNA playback error: " + detail
                persian.startsWith("صدای پردازش‌شده برای ") -> "Processed audio sent to " + persian.removePrefix("صدای پردازش‌شده برای ").substringBefore(" ارسال شد") + ". Live WAV compatibility still needs to be verified on the renderer."
                persian.startsWith("راهنمای ") -> persian.removePrefix("راهنمای ") + " Guide"
                persian.matches(Regex("\\d+ آهنگ در کتابخانه")) -> persian.substringBefore(" آهنگ") + " tracks in library"
                persian.matches(Regex("\\d+ گیرنده پیدا شد")) -> persian.substringBefore(" گیرنده") + " renderers found"
                else -> persian
            }
        }
    }
    fun presetTitle(id: String, fallback: String): String {
        val titles = when (uiLanguage) {
            "ru" -> mapOf("flat" to "Плоский / нейтральный", "rock" to "Рок", "pop" to "Поп", "jazz" to "Джаз", "classical" to "Классика", "hip_hop" to "Хип-хоп", "electronic" to "Электронная музыка", "acoustic" to "Акустика", "vocal" to "Вокал / подкаст", "bass_boost" to "Усиление баса", "treble_clarity" to "Чёткость высоких частот", "soft" to "Мягкое звучание")
            "ar" -> mapOf("flat" to "مسطح / محايد", "rock" to "روك", "pop" to "بوب", "jazz" to "جاز", "classical" to "كلاسيكي", "hip_hop" to "هيب هوب", "electronic" to "موسيقى إلكترونية", "acoustic" to "أكوستيك", "vocal" to "غناء / بودكاست", "bass_boost" to "تعزيز الجهير", "treble_clarity" to "وضوح الترددات العالية", "soft" to "صوت ناعم")
            else -> emptyMap()
        }
        return titles[id] ?: fallback
    }
    fun customPresetTitle(): String = when (uiLanguage) {
        "ru" -> "Пользовательский"
        "ar" -> "مخصص"
        "fa" -> "سفارشی"
        else -> "Custom"
    }
    val dspPreferences = remember(context) {
        context.getSharedPreferences("nova_ai_dsp_settings", Context.MODE_PRIVATE)
    }
    var replayGainUseAlbum by remember {
        mutableStateOf(dspPreferences.getBoolean("replaygain_use_album", false))
    }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    val likesPreferences = remember(context) {
        context.getSharedPreferences("nova_ai_likes", Context.MODE_PRIVATE)
    }
    val libraryPreferences = remember(context) {
        context.getSharedPreferences("nova_ai_library", Context.MODE_PRIVATE)
    }
    val tastePreferences = remember(context) {
        context.getSharedPreferences("nova_ai_local_taste", Context.MODE_PRIVATE)
    }
    var tasteProfile by remember {
        mutableStateOf(
            LocalTasteProfileCodec.decode(tastePreferences.getString("profile_v1", null))
                ?: LocalTasteProfile()
        )
    }
    fun updateTasteProfile(transform: (LocalTasteProfile) -> LocalTasteProfile) {
        val latest = LocalTasteProfileCodec.decode(tastePreferences.getString("profile_v1", null))
            ?: tasteProfile
        val updated = transform(latest)
        tastePreferences.edit().putString("profile_v1", LocalTasteProfileCodec.encode(updated)).apply()
        tasteProfile = updated
    }
    fun recordArtistEvent(track: AudioTrack?, event: ListeningEvent) {
        if (track == null) return
        val artist = artistOverrides[track.uri.toString()]
            ?: ArtistNameResolver.resolve(track.artist, track.name, tx("هنرمند نامشخص"), uiLanguage)
        if (artist != tx("هنرمند نامشخص")) {
            updateTasteProfile { it.record(artist, event) }
        }
    }
    var likedSongs by remember {
        mutableStateOf(likesPreferences.getStringSet("liked_uris", emptySet())?.toSet() ?: emptySet())
    }
    var songs by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var libraryTracks by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    val savedPlaylistPreferences = remember(context) { context.getSharedPreferences("nova_ai_saved_playlists", Context.MODE_PRIVATE) }
    var savedPlaylists by remember { mutableStateOf(SavedPlaylistCodec.decode(savedPlaylistPreferences.getString("playlists_v1", null))) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var showRenamePlaylistDialog by remember { mutableStateOf(false) }
    var renamePlaylistIndex by remember { mutableIntStateOf(-1) }
    var playlistNameInput by remember { mutableStateOf("") }
    var playlistError by remember { mutableStateOf<String?>(null) }
    var isPlaylistSelectionMode by remember { mutableStateOf(false) }
    var selectedPlaylistTrackUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    fun persistSavedPlaylists(updated: List<SavedMusicPlaylist>) {
        savedPlaylists = updated
        savedPlaylistPreferences.edit().putString("playlists_v1", SavedPlaylistCodec.encode(updated)).apply()
    }
    var selectedIndex by remember { mutableIntStateOf(-1) }
    var libraryRestoreGeneration by remember { mutableIntStateOf(0) }
    var selectedName by remember { mutableStateOf(tx("هنوز آهنگی انتخاب نشده")) }
    var isPlaying by remember { mutableStateOf(false) }
    var pausedByZeroVolume by remember { mutableStateOf(false) }
    var isReady by remember { mutableStateOf(false) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var seekPreview by remember { mutableFloatStateOf(0f) }
    var isSeeking by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedArtist by remember { mutableStateOf<String?>(null) }
    var selectedLibraryCollection by remember { mutableStateOf("tracks") }
    var selectedAlbum by remember { mutableStateOf<String?>(null) }
    var selectedFolder by remember { mutableStateOf<String?>(null) }
    var selectedGenre by remember { mutableStateOf<String?>(null) }
    var showEqualizer by remember { mutableStateOf(false) }
    var selectedMainTab by remember { mutableStateOf("player") }
    var showQueueScreen by remember { mutableStateOf(false) }
    var showAmbientVisualizer by remember { mutableStateOf(false) }
    var showBenchmarkDialog by remember { mutableStateOf(false) }
    var benchmarkRoutes by remember { mutableStateOf(AudioDeviceBenchmark.inspect(context)) }
    var benchmarkDlnaRenderers by remember { mutableStateOf<List<DlnaRenderer>>(emptyList()) }
    var benchmarkScanningDlna by remember { mutableStateOf(false) }
    var selectedEqBand by remember { mutableIntStateOf(0) }
    var eqSettings by remember { mutableStateOf(dsp.bandSettings(0)) }
    var eqEnabled by remember { mutableStateOf(dspPreferences.getBoolean("eq_enabled", true)) }
    var preampDb by remember { mutableFloatStateOf(dspPreferences.getFloat("preamp_db", 0f).let { if (it.isFinite()) it.coerceIn(-18f, 6f) else 0f }) }
    var compressorEnabled by remember { mutableStateOf(dspPreferences.getBoolean("compressor_enabled", false)) }
    var compressorThresholdDb by remember { mutableFloatStateOf(dspPreferences.getFloat("compressor_threshold_db", -18f).let { if (it.isFinite()) it.coerceIn(-36f, 0f) else -18f }) }
    var compressorRatio by remember { mutableFloatStateOf(dspPreferences.getFloat("compressor_ratio", 2f).let { if (it.isFinite()) it.coerceIn(1f, 10f) else 2f }) }
    var limiterEnabled by remember { mutableStateOf(dspPreferences.getBoolean("limiter_enabled", true)) }
    var limiterCeilingDb by remember { mutableFloatStateOf(dspPreferences.getFloat("limiter_ceiling_db", -1f).let { if (it.isFinite()) it.coerceIn(-6f, 0f) else -1f }) }
    var selectedEqPreset by remember { mutableStateOf(dspPreferences.getString("selected_preset", "flat")?.takeIf { it == "custom" || BuiltInEqPresets.find(it) != null } ?: "flat") }
    var presetMenuExpanded by remember { mutableStateOf(false) }
    val customPresetPreferences = remember(context) {
        context.getSharedPreferences("nova_ai_custom_eq_presets", Context.MODE_PRIVATE)
    }
    var customEqPresets by remember {
        mutableStateOf(
            customPresetPreferences.getStringSet("presets", emptySet()).orEmpty()
                .mapNotNull { CustomEqPresetCodec.decode(it, dsp.bandCount) }
                .sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
        )
    }
    var selectedCustomPresetName by remember {
        mutableStateOf(dspPreferences.getString("selected_custom_preset_name", "") ?: "")
    }
    var customPresetName by remember { mutableStateOf("") }
    var showSaveCustomPresetDialog by remember { mutableStateOf(false) }
    var customPresetError by remember { mutableStateOf<String?>(null) }
    var showSpecialProfiles by remember { mutableStateOf(false) }
    var artistNameInput by remember { mutableStateOf("") }
    var assistantCommandText by remember { mutableStateOf("") }
    var assistantMessage by remember { mutableStateOf("") }
    var voiceInputTarget by remember { mutableStateOf("artist") }
    val personalArtistPreferences = remember(context) {
        context.getSharedPreferences("nova_ai_personal_artist_profiles", Context.MODE_PRIVATE)
    }
    var personalArtistProfiles by remember {
        mutableStateOf(
            personalArtistPreferences.getStringSet("profiles", emptySet()).orEmpty()
                .mapNotNull { CustomEqPresetCodec.decode(it, dsp.bandCount) }
                .sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
        )
    }
    val voiceInputLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (spoken.isNotBlank()) {
            if (voiceInputTarget == "command") assistantCommandText = spoken
            else artistNameInput = spoken
        }
    }
    var smartMenuExpanded by remember { mutableStateOf(false) }
    var pendingSmartPreset by remember { mutableStateOf<EqPreset?>(null) }
    var helpTopic by remember { mutableStateOf<String?>(null) }
    var dlnaStatus by remember { mutableStateOf(tx("گیرنده‌ای جست‌وجو نشده")) }
    var dlnaRenderers by remember { mutableStateOf<List<DlnaRenderer>>(emptyList()) }
    var dlnaSelectedRenderer by remember { mutableStateOf<DlnaRenderer?>(null) }
    var dlnaHttpServer by remember { mutableStateOf<DlnaPerTrackPcmHttpServer?>(null) }
    var dlnaCurrentTrackIndex by remember { mutableIntStateOf(-1) }
    var dlnaCurrentTrackResource by remember { mutableStateOf<DlnaTrackResourceRegistry.Resource?>(null) }
    var castMediaServer by remember { mutableStateOf<LocalMediaHttpServer?>(null) }
    var castExportFile by remember { mutableStateOf<File?>(null) }
    var castExporting by remember { mutableStateOf(false) }
    var castExportProgress by remember { mutableIntStateOf(-1) }
    val castDspExporter = remember(context) { CastDspExporter(context) }
    var castStatus by remember { mutableStateOf("") }
    var castRequestGeneration by remember { mutableLongStateOf(0L) }
    var castPositionMs by remember { mutableLongStateOf(0L) }
    var castDurationMs by remember { mutableLongStateOf(0L) }
    var castSeekPreviewMs by remember { mutableFloatStateOf(0f) }
    var castIsSeeking by remember { mutableStateOf(false) }
    var volumeBeforeDlna by remember { mutableFloatStateOf(1f) }
    var dlnaStreaming by remember { mutableStateOf(false) }
    var dlnaPlaybackActive by remember { mutableStateOf(false) }
    var dlnaRemotePaused by remember { mutableStateOf(false) }
    var dlnaPausedByZeroVolume by remember { mutableStateOf(false) }
    var dlnaSearching by remember { mutableStateOf(false) }
    // Each remote playback attempt owns a generation. Late callbacks from an older
    // HTTP session must never tear down a newer session or restore its volume.
    var dlnaSessionGeneration by remember { mutableLongStateOf(service.dlnaSessionOwner.currentSessionId()) }
    var dlnaTrackTransitionGeneration by remember { mutableLongStateOf(0L) }
    val dlnaCommandController = service.dlnaSessionOwner.commands
    fun advanceDlnaSession(): Long {
        val next = service.dlnaSessionOwner.advanceSession()
        dlnaSessionGeneration = next
        return next
    }
    val coroutineScope = rememberCoroutineScope()
    suspend fun runDlnaCommand(sessionId: Long, command: suspend () -> Unit): Boolean =
        dlnaCommandController.withSession(sessionId, { service.dlnaSessionOwner.currentSessionId() }, command)
    var dspSettingsLoaded by remember { mutableStateOf(false) }

    fun saveLibraryPlaybackSnapshot() {
        val treeUri = libraryPreferences.getString("tree_uri", null) ?: return
        if (player.mediaItemCount <= 0) return
        val snapshot = LibraryPlaybackSnapshot(
            treeUri = treeUri,
            mediaItemIndex = player.currentMediaItemIndex.coerceAtLeast(0),
            positionMs = player.currentPosition.coerceAtLeast(0L),
            wasPlaying = player.isPlaying,
            repeatMode = player.repeatMode,
            shuffleEnabled = player.shuffleModeEnabled
        )
        libraryPreferences.edit().putString("playback_snapshot", snapshot.encode()).apply()
    }

    // Restore the last selected SAF folder and rebuild the UI queue after Activity
    // recreation or process death. Preserve an already-running matching service queue.
    LaunchedEffect(player) {
        val restoreToken = ++libraryRestoreGeneration
        val savedTreeUri = libraryPreferences.getString("tree_uri", null)
        if (!savedTreeUri.isNullOrBlank()) {
            val snapshot = LibraryPlaybackSnapshot.decode(
                libraryPreferences.getString("playback_snapshot", null)
            )
            val restoredTracks = runCatching {
                withContext(Dispatchers.IO) {
                    scanAudioFolder(context, resolver, Uri.parse(savedTreeUri))
                }
            }.getOrElse { failure ->
                if (restoreToken == libraryRestoreGeneration) {
                    errorMessage = tx("بازیابی پوشه موسیقی ناموفق بود: ") + failure.message
                }
                emptyList()
            }
            if (restoreToken != libraryRestoreGeneration) return@LaunchedEffect
            if (restoredTracks.isNotEmpty()) {
                libraryTracks = restoredTracks
                songs = restoredTracks
                val restoredUris = restoredTracks.map { it.uri.toString() }
                val currentUris = (0 until player.mediaItemCount).mapNotNull { index ->
                    player.getMediaItemAt(index).localConfiguration?.uri?.toString()
                }
                val queueMatches = currentUris.size == restoredUris.size && currentUris == restoredUris
                if (!queueMatches) {
                    val startIndex = snapshot?.mediaItemIndex?.coerceIn(0, restoredTracks.lastIndex) ?: 0
                    player.repeatMode = snapshot?.repeatMode ?: Player.REPEAT_MODE_OFF
                    player.shuffleModeEnabled = snapshot?.shuffleEnabled ?: false
                    player.setMediaItems(
                        mediaItemsFor(restoredTracks),
                        startIndex,
                        snapshot?.positionMs?.coerceAtLeast(0L) ?: 0L
                    )
                    player.prepare()
                    if (snapshot?.wasPlaying == true) player.play() else player.pause()
                }
                selectedIndex = player.currentMediaItemIndex.coerceIn(0, restoredTracks.lastIndex)
                selectedName = restoredTracks[selectedIndex].title
                    ?.takeIf(String::isNotBlank) ?: restoredTracks[selectedIndex].name
                repeatMode = player.repeatMode
                positionMs = player.currentPosition.coerceAtLeast(0L)
                durationMs = player.duration.takeIf { it > 0L } ?: 0L
                errorMessage = null
            }
        } else if (player.mediaItemCount > 0) {
            // Recover the visible queue if it predates the saved-folder preference.
            val activeQueue = (0 until player.mediaItemCount).mapNotNull { index ->
                val item = player.getMediaItemAt(index)
                val uri = item.localConfiguration?.uri ?: return@mapNotNull null
                AudioTrack(
                    name = item.mediaMetadata.title?.toString() ?: uri.lastPathSegment.orEmpty(),
                    uri = uri,
                    artist = item.mediaMetadata.artist?.toString(),
                    album = item.mediaMetadata.albumTitle?.toString(),
                    title = item.mediaMetadata.title?.toString()
                )
            }
            if (activeQueue.isNotEmpty()) {
                libraryTracks = activeQueue
                songs = activeQueue
                selectedIndex = player.currentMediaItemIndex.coerceIn(0, activeQueue.lastIndex)
                selectedName = activeQueue[selectedIndex].title
                    ?.takeIf(String::isNotBlank) ?: activeQueue[selectedIndex].name
            }
        }
    }

    LaunchedEffect(player, songs.isNotEmpty()) {
        if (songs.isNotEmpty()) {
            while (true) {
                saveLibraryPlaybackSnapshot()
                delay(5_000)
            }
        }
    }

    // The playback service outlives this screen. If the screen is removed
    // (for example during Activity recreation), do not leave the service muted
    // or a LAN HTTP server streaming without an owner.
    val dlnaMuteApplied = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val latestDlnaPlaybackActive = rememberUpdatedState(dlnaPlaybackActive)
    val latestDlnaStreaming = rememberUpdatedState(dlnaStreaming)
    val latestDlnaServer = rememberUpdatedState(dlnaHttpServer)
    val latestDlnaRenderer = rememberUpdatedState(dlnaSelectedRenderer)
    val latestVolumeBeforeDlna = rememberUpdatedState(volumeBeforeDlna)
    val latestCastMediaServer = rememberUpdatedState(castMediaServer)
    DisposableEffect(Unit) {
        onDispose {
            latestCastMediaServer.value?.close()
        }
    }
    DisposableEffect(dlnaPcmTap, player) {
        onDispose {
            // Retire this screen's session first. A newer screen/session gets a
            // different token, so this best-effort SOAP Stop cannot stop its playback.
            val cleanupSessionId = advanceDlnaSession()
            val shouldStopRemote = latestDlnaPlaybackActive.value ||
                latestDlnaStreaming.value ||
                latestDlnaServer.value != null ||
                dlnaPcmTap.streamingEnabled ||
                dlnaMuteApplied.get()
            if (shouldStopRemote) {
                dlnaPcmTap.streamingEnabled = false
                dlnaPcmTap.clearStream()
                latestDlnaServer.value?.close()
                player.volume = latestVolumeBeforeDlna.value
                dlnaMuteApplied.set(false)
                latestDlnaRenderer.value?.let { renderer ->
                    service.dlnaSessionOwner.launchStop(cleanupSessionId) {
                        DlnaDiscovery.stop(renderer)
                    }
                }
            }
        }
    }

    // Restore the complete 64-band curve and DSP switches once, then persist
    // every subsequent edit locally so settings survive app restarts.
    LaunchedEffect(uiLanguage) {
        selectedArtist = null
        if (selectedIndex < 0) selectedName = tx("هنوز آهنگی انتخاب نشده")
        if (dlnaRenderers.isEmpty() && !dlnaSearching) {
            dlnaStatus = tx("گیرنده‌ای جست‌وجو نشده")
        }
    }

    LaunchedEffect(selectedIndex, songs, onlineAlbumArtEnabled) {
        val track = songs.getOrNull(selectedIndex)
        albumArtBitmap = null
        if (track != null) {
            albumArtBitmap = AlbumArtRepository.load(
                context = context,
                mediaUri = track.uri,
                album = track.album,
                artist = track.artist,
                allowOnlineLookup = onlineAlbumArtEnabled
            )?.asImageBitmap()
        }
    }
    LaunchedEffect(selectedIndex, songs, onlineArtistMatchingEnabled) {
        val track = songs.getOrNull(selectedIndex) ?: return@LaunchedEffect
        val uriKey = track.uri.toString()
        val cachedArtist = artistIdentityPreferences.getString(uriKey, null)
        if (!cachedArtist.isNullOrBlank()) {
            val previousArtist = ArtistNameResolver.resolve(
                track.artist, track.name, tx("هنرمند نامشخص"), uiLanguage
            )
            if (selectedArtist == previousArtist) selectedArtist = cachedArtist
            artistOverrides = artistOverrides + (uriKey to cachedArtist)
        } else if (onlineArtistMatchingEnabled) {
            val matchedArtist = AlbumArtRepository.lookupArtist(track.title, track.name)
            if (!matchedArtist.isNullOrBlank()) {
                artistIdentityPreferences.edit().putString(uriKey, matchedArtist).apply()
                val previousArtist = ArtistNameResolver.resolve(
                    track.artist, track.name, tx("هنرمند نامشخص"), uiLanguage
                )
                if (selectedArtist == previousArtist) selectedArtist = matchedArtist
                artistOverrides = artistOverrides + (uriKey to matchedArtist)
            }
        }
    }

    LaunchedEffect(dspPreferences, dsp) {
        runCatching {
            val snapshot = DspSettingsSnapshot.decode(
                dspPreferences.getString("dsp_snapshot_v2", null),
                dsp.bandCount
            )
            if (snapshot != null) {
                eqEnabled = snapshot.eqEnabled
                preampDb = snapshot.preampDb
                compressorEnabled = snapshot.compressorEnabled
                compressorThresholdDb = snapshot.compressorThresholdDb
                compressorRatio = snapshot.compressorRatio
                limiterEnabled = snapshot.limiterEnabled
                limiterCeilingDb = snapshot.limiterCeilingDb
                selectedEqPreset = snapshot.selectedPreset
                dsp.setBands(snapshot.bands)
            } else {
                // One-time migration from the previous format. Never apply a
                // partial/corrupt curve: either all bands validate or none do.
                DspSettingsSnapshot.decodeLegacyBands(
                    dspPreferences.getString("eq_bands_v1", null),
                    dsp.bandCount
                )?.let(dsp::setBands)
            }
            dsp.enabled = eqEnabled
            dsp.updatePreampDb(preampDb)
            dsp.updateCompressor(compressorThresholdDb, compressorRatio, compressorEnabled)
            dsp.updateLimiter(limiterCeilingDb, limiterEnabled)
            eqSettings = dsp.bandSettings(selectedEqBand.coerceIn(0, dsp.bandCount - 1))
        }
        dspSettingsLoaded = true
    }

    LaunchedEffect(
        dspSettingsLoaded, eqEnabled, preampDb, compressorEnabled,
        compressorThresholdDb, compressorRatio, limiterEnabled,
        limiterCeilingDb, selectedEqPreset, selectedEqBand, eqSettings
    ) {
        if (dspSettingsLoaded) {
            val bands = (0 until dsp.bandCount).map(dsp::bandSettings)
            val snapshot = DspSettingsSnapshot(
                eqEnabled = eqEnabled,
                preampDb = preampDb,
                compressorEnabled = compressorEnabled,
                compressorThresholdDb = compressorThresholdDb,
                compressorRatio = compressorRatio,
                limiterEnabled = limiterEnabled,
                limiterCeilingDb = limiterCeilingDb,
                selectedPreset = selectedEqPreset,
                bands = bands
            )
            val encodedBands = bands.joinToString(";") { band ->
                "${band.frequencyHz},${band.gainDb},${band.q}"
            }
            dspPreferences.edit()
                .putString("dsp_snapshot_v2", snapshot.encode())
                // Keep legacy keys readable by the previous app version.
                .putBoolean("eq_enabled", eqEnabled)
                .putFloat("preamp_db", preampDb)
                .putBoolean("compressor_enabled", compressorEnabled)
                .putFloat("compressor_threshold_db", compressorThresholdDb)
                .putFloat("compressor_ratio", compressorRatio)
                .putBoolean("limiter_enabled", limiterEnabled)
                .putFloat("limiter_ceiling_db", limiterCeilingDb)
                .putString("selected_preset", selectedEqPreset)
                .putString("eq_bands_v1", encodedBands)
                .apply()
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                saveLibraryPlaybackSnapshot()
            }

            override fun onPlaybackStateChanged(state: Int) {
                isReady = state == Player.STATE_READY

                if (isReady) {
                    durationMs = player.duration.coerceAtLeast(0L)
                }

                if (state == Player.STATE_ENDED) {
                    // The renderer may still be consuming PCM already written to TCP.
                    // The HTTP server signals completion only after its queue drains.
                    positionMs = durationMs
                }
                saveLibraryPlaybackSnapshot()
            }

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int
            ) {
                val previousIndex = selectedIndex
                val nextIndex = player.currentMediaItemIndex
                if (previousIndex in songs.indices && previousIndex != nextIndex &&
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                ) {
                    recordArtistEvent(songs.getOrNull(previousIndex), ListeningEvent.COMPLETED)
                }
                selectedIndex = nextIndex
                if (nextIndex in songs.indices) {
                    recordArtistEvent(songs.getOrNull(nextIndex), ListeningEvent.PLAYED)
                }
                if (selectedIndex in songs.indices) {
                    selectedName = songs[selectedIndex].title?.takeIf(String::isNotBlank) ?: songs[selectedIndex].name
                }
                positionMs = 0L
                saveLibraryPlaybackSnapshot()
                // Each playlist item gets a distinct HTTP resource. A transition
                // invalidates the old PCM epoch, activates the new URL, then asks
                // the renderer to open it. This deliberately does not assume that
                // the renderer supports SetNextAVTransportURI.
                if ((dlnaStreaming || dlnaPlaybackActive) &&
                    selectedIndex >= 0 && selectedIndex != dlnaCurrentTrackIndex
                ) {
                    dlnaPcmTap.discardQueuedPackets()
                    dlnaCurrentTrackIndex = selectedIndex
                    val transitionId = ++dlnaTrackTransitionGeneration
                    val nextTrack = songs.getOrNull(selectedIndex)
                    val server = dlnaHttpServer
                    val renderer = dlnaSelectedRenderer
                    val sessionId = dlnaSessionGeneration
                    if (nextTrack != null && server != null && renderer != null) {
                        coroutineScope.launch {
                            dlnaCommandController.withTransition(
                                sessionId,
                                transitionId,
                                { service.dlnaSessionOwner.currentSessionId() },
                                { dlnaTrackTransitionGeneration }
                            ) {
                            try {
                                // Rapid skips are coalesced: only the newest transition
                                // may issue SOAP commands or publish the active resource.
                                if (transitionId != dlnaTrackTransitionGeneration ||
                                    sessionId != dlnaSessionGeneration
                                ) return@withTransition

                                val resource = withContext(Dispatchers.IO) {
                                    server.reserveTrack(
                                        generation = dlnaPcmTap.currentPacketGeneration(),
                                        metadata = "",
                                        mimeType = dlnaCurrentTrackResource?.mimeType ?: "audio/wav"
                                    )
                                }
                                if (transitionId != dlnaTrackTransitionGeneration ||
                                    sessionId != dlnaSessionGeneration
                                ) return@withTransition
                                check(server.activateTrack(resource.path)) {
                                    "Could not activate next DLNA track"
                                }
                                val mediaUrl = server.mediaUrl(resource)
                                val metadata = buildDlnaDidlMetadata(
                                    mediaUrl = mediaUrl,
                                    mimeType = resource.mimeType,
                                    title = nextTrack.title?.takeIf(String::isNotBlank) ?: nextTrack.name,
                                    artist = nextTrack.artist,
                                    album = nextTrack.album
                                )
                                if (transitionId != dlnaTrackTransitionGeneration ||
                                    sessionId != dlnaSessionGeneration
                                ) return@withTransition
                                DlnaDiscovery.setAvTransportUri(renderer, mediaUrl, metadata)
                                if (transitionId != dlnaTrackTransitionGeneration ||
                                    sessionId != dlnaSessionGeneration
                                ) return@withTransition
                                DlnaDiscovery.play(renderer)
                                if (transitionId == dlnaTrackTransitionGeneration &&
                                    sessionId == dlnaSessionGeneration
                                ) {
                                    dlnaCurrentTrackResource = resource
                                    dlnaStatus = tx("آهنگ بعدی روی گیرنده فعال شد")
                                }
                            } catch (failure: Exception) {
                                if (failure is CancellationException) throw failure
                                if (dlnaSessionGeneration == sessionId &&
                                    transitionId == dlnaTrackTransitionGeneration
                                ) {
                                    advanceDlnaSession()
                                    dlnaPlaybackActive = false
                                    dlnaStreaming = false
                                    dlnaPcmTap.streamingEnabled = false
                                    dlnaPcmTap.clearStream()
                                    dlnaHttpServer?.close()
                                    dlnaHttpServer = null
                                    dlnaCurrentTrackResource = null
                                    dlnaCurrentTrackIndex = -1
                                    player.volume = volumeBeforeDlna
                                    dlnaMuteApplied.set(false)
                                    dlnaStatus = tx("ادامهٔ پخش DLNA ناموفق بود: ${failure.message}")
                                    runCatching { DlnaDiscovery.stop(renderer) }
                                }
                            }
                        }
                    }
                }
            }
            }

            override fun onPlayerError(error: PlaybackException) {
                errorMessage = tx("خطا در پخش: ${error.errorCodeName}")
                isPlaying = false
                if (dlnaStreaming || dlnaPlaybackActive) {
                    // A decoder/player failure invalidates the live PCM source.
                    // Restore local volume immediately instead of leaving a stale
                    // renderer session playing silence or holding the phone muted.
                    advanceDlnaSession()
                    val stoppedSessionId = dlnaSessionGeneration
                    dlnaStreaming = false
                    dlnaPlaybackActive = false
                    dlnaRemotePaused = false
                    dlnaPcmTap.streamingEnabled = false
                    dlnaPcmTap.clearStream()
                    dlnaHttpServer?.close()
                    dlnaHttpServer = null
                    player.volume = volumeBeforeDlna
                    dlnaMuteApplied.set(false)
                    dlnaStatus = tx("خطای پخش باعث توقف ارسال DLNA شد؛ صدای گوشی بازیابی شد")
                    dlnaSelectedRenderer?.let { renderer ->
                        coroutineScope.launch {
                            runCatching { dlnaCommandController.stop(stoppedSessionId, { service.dlnaSessionOwner.currentSessionId() }) { DlnaDiscovery.stop(renderer) } }
                        }
                    }
                }
            }
        }

        player.addListener(listener)

        onDispose {
            saveLibraryPlaybackSnapshot()
            player.removeListener(listener)
            // Playback engine and PCM tap are owned by NovaPlaybackService.
            // Disposing the Compose screen must not terminate background playback.
        }
    }

    DisposableEffect(dlnaHttpServer) {
        val serverToClose = dlnaHttpServer
        onDispose { serverToClose?.close() }
    }

    // Detect queue overflow independently of the HTTP socket writer. A slow
    // renderer must never leave the phone muted while its TCP write is stalled.
    LaunchedEffect(dlnaStreaming, dlnaPlaybackActive) {
        while (dlnaStreaming || dlnaPlaybackActive) {
            if (dlnaPcmTap.hasOverflowed()) {
                val renderer = dlnaSelectedRenderer
                advanceDlnaSession()
                val stoppedSessionId = dlnaSessionGeneration
                dlnaPlaybackActive = false
                dlnaRemotePaused = false
                dlnaStreaming = false
                dlnaPcmTap.streamingEnabled = false
                dlnaPcmTap.clearStream()
                dlnaHttpServer?.close()
                dlnaHttpServer = null
                player.volume = volumeBeforeDlna
                dlnaMuteApplied.set(false)
                dlnaStatus = tx("سرعت دریافت گیرنده کافی نبود؛ پخش محلی بازیابی شد")
                if (renderer != null) {
                    coroutineScope.launch {
                        runCatching { dlnaCommandController.stop(stoppedSessionId, { service.dlnaSessionOwner.currentSessionId() }) { DlnaDiscovery.stop(renderer) } }
                    }
                }
                break
            }
            delay(200)
        }
    }

    // Pause at zero media volume and resume only if this monitor caused the pause.
    LaunchedEffect(player, audioManager) {
        while (true) {
            val mediaVolume = runCatching {
                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            }.getOrDefault(1)
            if (mediaVolume == 0 && !dlnaPlaybackActive && !dlnaStreaming) {
                if (player.isPlaying) {
                    pausedByZeroVolume = true
                    player.pause()
                }
            } else if (mediaVolume > 0) {
                if (pausedByZeroVolume) {
                    pausedByZeroVolume = false
                    player.play()
                }
                if (dlnaPausedByZeroVolume) {
                    dlnaPausedByZeroVolume = false
                    if (dlnaPlaybackActive) {
                        val sessionId = dlnaSessionGeneration
                        dlnaSelectedRenderer?.let { renderer ->
                            coroutineScope.launch {
                                runCatching {
                                    dlnaCommandController.resume(sessionId, { service.dlnaSessionOwner.currentSessionId() }) {
                                        if (dlnaPlaybackActive) DlnaDiscovery.play(renderer)
                                    }
                                }.onFailure { dlnaStatus = tx("ادامهٔ خودکار DLNA ناموفق بود: ${it.message}") }
                            }
                        }
                    }
                }
            }
            delay(200)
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
            val scanToken = ++libraryRestoreGeneration
            errorMessage = null
            coroutineScope.launch {
                runCatching {
                    resolver.takePersistableUriPermission(
                        folderUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    withContext(Dispatchers.IO) {
                        scanAudioFolder(context, resolver, folderUri)
                    }
                }.onSuccess { foundSongs ->
                    if (scanToken != libraryRestoreGeneration) return@launch
                    if (foundSongs.isEmpty()) {
                        errorMessage = tx("هیچ فایل صوتی در این پوشه پیدا نشد")
                    } else {
                        errorMessage = null
                        libraryPreferences.edit().putString("tree_uri", folderUri.toString()).apply()
                        pausedByZeroVolume = false
                        libraryTracks = foundSongs
                        songs = foundSongs
                        selectedArtist = null
                        selectedIndex = 0
                        selectedName = foundSongs[0].title?.takeIf(String::isNotBlank)
                            ?: foundSongs[0].name
                        player.setMediaItems(mediaItemsFor(foundSongs))
                        player.prepare()
                        player.play()
                    }
                }.onFailure { failure ->
                    errorMessage = tx("خطا در خواندن پوشه: ") + failure.message
                }
            }
        }
    }

    val importPlaylistPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { playlistUri ->
            coroutineScope.launch {
                runCatching {
                    val playlistText = withContext(Dispatchers.IO) {
                        resolver.openInputStream(playlistUri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                            ?: error("Unable to read playlist")
                    }
                    val available = libraryTracks.associateBy { it.uri.toString() }
                    val references = M3uPlaylistCodec.parse(playlistText)
                    val matched = M3uPlaylistCodec.matchToLibrary(references, available.keys)
                        .mapNotNull(available::get)
                    check(matched.isNotEmpty()) {
                        tx("هیچ‌کدام از آهنگ‌های این فهرست در پوشهٔ فعلی پیدا نشد")
                    }
                    matched
                }.onSuccess { matched ->
                    songs = matched
                    selectedArtist = null
                    selectedIndex = 0
                    selectedName = matched.first().title?.takeIf(String::isNotBlank) ?: matched.first().name
                    player.setMediaItems(mediaItemsFor(matched))
                    player.prepare()
                    player.play()
                    errorMessage = null
                }.onFailure { failure ->
                    errorMessage = tx("بارگذاری فهرست پخش ناموفق بود: ") + (failure.message ?: "")
                }
            }
        }
    }

    val exportPlaylistPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/x-mpegurl")
    ) { uri: Uri? ->
        uri?.let { destination ->
            coroutineScope.launch {
                runCatching {
                    val playlist = M3uPlaylistCodec.write(
                        songs.map { track ->
                            M3uPlaylistCodec.Entry(
                                reference = track.uri.toString(),
                                title = track.title?.takeIf(String::isNotBlank) ?: track.name,
                                artist = track.artist
                            )
                        }
                    )
                    withContext(Dispatchers.IO) {
                        resolver.openOutputStream(destination)?.bufferedWriter(Charsets.UTF_8)?.use {
                            it.write(playlist)
                        } ?: error("Unable to create playlist file")
                    }
                }.onSuccess {
                    errorMessage = null
                }.onFailure { failure ->
                    errorMessage = tx("ذخیرهٔ فهرست پخش ناموفق بود: ") + (failure.message ?: "")
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides if (uiLanguage == "fa" || uiLanguage == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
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
        if (showCreatePlaylistDialog) {
            AlertDialog(
                onDismissRequest = { showCreatePlaylistDialog = false; playlistError = null },
                title = { Text(tx("ساخت فهرست پخش")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (isPlaylistSelectionMode) {
                                if (uiLanguage == "fa") "فقط آهنگ‌هایی که انتخاب کرده‌ای در این فهرست ذخیره می‌شوند." else "Only the tracks you selected will be saved in this playlist."
                            } else tx("یک نام برای فهرست انتخاب کن. آهنگ‌های کتابخانهٔ فعلی ذخیره می‌شوند."),
                            color = Color(0xFFABB3C7)
                        )
                        OutlinedTextField(value = playlistNameInput, onValueChange = { playlistNameInput = it; playlistError = null }, singleLine = true, label = { Text(tx("نام فهرست")) }, modifier = Modifier.fillMaxWidth())
                        playlistError?.let { Text(it, color = Color(0xFFFF8B8B), fontSize = 12.sp) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val name = playlistNameInput.trim()
                        when {
                            name.isBlank() -> playlistError = tx("نام فهرست را وارد کن")
                            libraryTracks.isEmpty() -> playlistError = tx("ابتدا یک کتابخانهٔ موسیقی انتخاب کن")
                            isPlaylistSelectionMode && selectedPlaylistTrackUris.isEmpty() -> playlistError = if (uiLanguage == "fa") "حداقل یک آهنگ انتخاب کن" else "Select at least one track"
                            savedPlaylists.any { it.name.equals(name, ignoreCase = true) } -> playlistError = tx("این نام قبلاً استفاده شده است")
                            else -> {
                                val chosenUris = if (isPlaylistSelectionMode) {
                                    PlaylistTrackSelection.resolve(
                                        libraryTracks.map { it.uri.toString() },
                                        selectedPlaylistTrackUris
                                    )
                                } else libraryTracks.map { it.uri.toString() }
                                persistSavedPlaylists(savedPlaylists + SavedMusicPlaylist(name, chosenUris))
                                playlistNameInput = ""; playlistError = null; showCreatePlaylistDialog = false
                                isPlaylistSelectionMode = false
                                selectedPlaylistTrackUris = emptySet()
                                selectedLibraryCollection = "playlists"
                            }
                        }
                    }) { Text(tx("ذخیره")) }
                },
                dismissButton = { TextButton(onClick = { showCreatePlaylistDialog = false; playlistError = null }) { Text(tx("انصراف")) } }
            )
        }
        if (showRenamePlaylistDialog) {
            AlertDialog(
                onDismissRequest = { showRenamePlaylistDialog = false; renamePlaylistIndex = -1; playlistError = null },
                title = { Text(tx("تغییر نام فهرست")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = playlistNameInput, onValueChange = { playlistNameInput = it; playlistError = null }, singleLine = true, label = { Text(tx("نام جدید")) }, modifier = Modifier.fillMaxWidth())
                        playlistError?.let { Text(it, color = Color(0xFFFF8B8B), fontSize = 12.sp) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val name = playlistNameInput.trim()
                        val index = renamePlaylistIndex
                        when {
                            index !in savedPlaylists.indices -> { showRenamePlaylistDialog = false; renamePlaylistIndex = -1 }
                            name.isBlank() -> playlistError = tx("نام فهرست را وارد کن")
                            savedPlaylists.withIndex().any { it.index != index && it.value.name.equals(name, ignoreCase = true) } -> playlistError = tx("این نام قبلاً استفاده شده است")
                            else -> {
                                persistSavedPlaylists(savedPlaylists.mapIndexed { itemIndex, item -> if (itemIndex == index) item.copy(name = name) else item })
                                showRenamePlaylistDialog = false; renamePlaylistIndex = -1; playlistError = null
                            }
                        }
                    }) { Text(tx("ذخیره")) }
                },
                dismissButton = { TextButton(onClick = { showRenamePlaylistDialog = false; renamePlaylistIndex = -1; playlistError = null }) { Text(tx("انصراف")) } }
            )
        }
        if (showBenchmarkDialog) {
            val benchmarkTitle = when (uiLanguage) {
                "fa" -> "بنچمارک دستگاه صوتی"
                "ru" -> "Тест аудиоустройств"
                "ar" -> "اختبار أجهزة الصوت"
                else -> "Audio device benchmark"
            }
            AlertDialog(
                onDismissRequest = { showBenchmarkDialog = false },
                title = { Text(benchmarkTitle) },
                text = {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            when (uiLanguage) {
                                "fa" -> "اطلاعات مسیرهای خروجی که اندروید اعلام می‌کند:"
                                "ru" -> "Сведения о выходах, сообщаемые Android:"
                                "ar" -> "معلومات مخارج الصوت التي يعلنها Android:"
                                else -> "Output route details reported by Android:"
                            },
                            color = Mint,
                            fontWeight = FontWeight.Bold
                        )
                        if (benchmarkRoutes.isEmpty()) {
                            Text(when (uiLanguage) {
                                "fa" -> "دستگاه خروجی جداگانه‌ای شناسایی نشد."
                                "ru" -> "Отдельные выходные устройства не обнаружены."
                                "ar" -> "لم يتم العثور على أجهزة إخراج منفصلة."
                                else -> "No separate output device detected."
                            })
                        }
                        benchmarkRoutes.forEach { route ->
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF171B29)).padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(route.name, color = Color.White, fontWeight = FontWeight.Bold)
                                Text(localizedAudioRouteType(route.type, uiLanguage), color = Mint, fontSize = 12.sp)
                                val notReported = when (uiLanguage) {
                                    "fa" -> "گزارش نشده"
                                    "ru" -> "Не сообщается"
                                    "ar" -> "غير مُعلن"
                                    else -> "Not reported"
                                }
                                val ratesLabel = when (uiLanguage) { "fa" -> "نرخ نمونه"; "ru" -> "Частоты дискретизации"; "ar" -> "معدلات أخذ العينات"; else -> "Sample rates" }
                                val formatsLabel = when (uiLanguage) { "fa" -> "قالب‌ها"; "ru" -> "Форматы"; "ar" -> "التنسيقات"; else -> "Formats" }
                                val channelsLabel = when (uiLanguage) { "fa" -> "کانال‌ها"; "ru" -> "Каналы"; "ar" -> "القنوات"; else -> "Channels" }
                                val rateUnit = when (uiLanguage) { "fa" -> "کیلوهرتز"; "ru" -> "кГц"; "ar" -> "كيلوهرتز"; else -> "kHz" }
                                Text("$ratesLabel: " + (route.sampleRates.takeIf { it.isNotEmpty() }?.joinToString { "${it / 1000.0} $rateUnit" } ?: notReported), fontSize = 11.sp)
                                Text("$formatsLabel: " + (route.encodings.takeIf { it.isNotEmpty() }?.joinToString() ?: notReported), fontSize = 11.sp)
                                Text("$channelsLabel: " + (route.channelCounts.takeIf { it.isNotEmpty() }?.joinToString() ?: notReported), fontSize = 11.sp)
                                Text(
                                    when (uiLanguage) {
                                        "fa" -> "وضعیت: فقط اطلاعات اعلام‌شده توسط اندروید"
                                        "ru" -> "Статус: только данные, сообщаемые Android"
                                        "ar" -> "الحالة: بيانات Android المعلنة فقط"
                                        else -> "Status: Android-reported metadata only"
                                    },
                                    color = Violet, fontWeight = FontWeight.SemiBold, fontSize = 12.sp
                                )
                                Text(
                                    when (uiLanguage) {
                                        "fa" -> "فرمت فعالِ مذاکره‌شده و کیفیت صوتی اندازه‌گیری‌شده مشخص نیست."
                                        "ru" -> "Активный согласованный формат и измеренное качество звука неизвестны."
                                        "ar" -> "تنسيق التفاوض النشط وجودة الصوت المقاسة غير معروفين."
                                        else -> route.evidenceNote
                                    },
                                    color = Color(0xFF9BA4BA), fontSize = 10.sp
                                )
                            }
                        }
                        Divider(color = Color(0xFF34384A))
                        Text(
                            when (uiLanguage) {
                                "fa" -> "پروتکل‌های اعلام‌شده گیرنده‌های DLNA:"
                                "ru" -> "Протоколы, объявленные DLNA-приёмниками:"
                                "ar" -> "البروتوكولات المُعلنة من أجهزة DLNA:"
                                else -> "DLNA receiver-advertised protocols:"
                            },
                            color = Mint, fontWeight = FontWeight.Bold
                        )
                        if (benchmarkScanningDlna) {
                            CircularProgressIndicator()
                        } else if (benchmarkDlnaRenderers.isEmpty()) {
                            Text(when (uiLanguage) {
                                "fa" -> "هنوز جست‌وجو نشده است."
                                "ru" -> "Поиск ещё не выполнялся."
                                "ar" -> "لم يبدأ البحث بعد."
                                else -> "Not scanned yet."
                            }, fontSize = 12.sp)
                        }
                        benchmarkDlnaRenderers.forEach { renderer ->
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF171B29)).padding(10.dp)) {
                                Text(renderer.friendlyName, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(
                                    localizedDlnaSinkEvidenceNote(uiLanguage),
                                    color = Color(0xFF9BA4BA), fontSize = 10.sp
                                )
                                Text(
                                    renderer.sinkProtocols.joinToString("\n") { "${it.protocol} / ${it.contentFormat} / ${it.additionalInfo}" }
                                        .ifBlank { "No sink protocol details reported" },
                                    color = Color(0xFFB9C1D2), fontSize = 10.sp
                                )
                            }
                        }
                        Text(
                            localizedBenchmarkLimitNote(uiLanguage),
                            color = Color(0xFFFFC979), fontSize = 11.sp
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        benchmarkRoutes = AudioDeviceBenchmark.inspect(context)
                    }) { Text(when (uiLanguage) { "fa" -> "به‌روزرسانی" "ru" -> "Обновить" "ar" -> "تحديث" else -> "Refresh" }) }
                },
                dismissButton = {
                    Row {
                        TextButton(
                            enabled = !benchmarkScanningDlna,
                            onClick = {
                                coroutineScope.launch {
                                    benchmarkScanningDlna = true
                                    runCatching { DlnaDiscovery.discover(context) }
                                        .onSuccess { benchmarkDlnaRenderers = it }
                                    benchmarkScanningDlna = false
                                }
                            }
                        ) { Text(when (uiLanguage) { "fa" -> "جستجوی DLNA" "ru" -> "Поиск DLNA" "ar" -> "بحث DLNA" else -> "Scan DLNA" }) }
                        TextButton(onClick = { showBenchmarkDialog = false }) { Text(when (uiLanguage) { "fa" -> "بستن" "ru" -> "Закрыть" "ar" -> "إغلاق" else -> "Close" }) }
                    }
                },
                containerColor = Panel,
                titleContentColor = Color.White,
                textContentColor = Color(0xFFE5E7EF)
            )
        }

        if (showAmbientVisualizer) {
            AmbientVisualizerDialog(
                processor = service.ambientVisualizer,
                isPlaying = isPlaying,
                onDismiss = { showAmbientVisualizer = false }
            )
        }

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
                
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 18.dp)
                    .padding(bottom = if (selectedMainTab == "player") 88.dp else 154.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "NOVA AI",
                            color = Mint,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 2.4.sp
                        )
                        Text(
                            when (selectedMainTab) {
                                "library" -> tx("کتابخانه موسیقی")
                                "player" -> tx("در حال پخش")
                                "equalizer" -> tx("اکولایزر و پردازش صدا")
                                "outputs" -> tx("خروجی صدا")
                                else -> tx("تنظیمات")
                            },
                            color = Color.White,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Smart Music & DLNA Player",
                            color = Color(0xFF8993AA),
                            fontSize = 10.sp,
                            letterSpacing = .5.sp
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = Violet.copy(alpha = .18f),
                        modifier = Modifier.size(46.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("♫", color = Mint, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }


                if (selectedMainTab == "settings") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1C2435)),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            if (uiLanguage == "fa") "تنظیمات برنامه" else "App preferences",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (uiLanguage == "fa") "زبان، ظاهر و قابلیت‌های اختیاری Nova AI را مدیریت کن." else "Manage language, appearance and optional Nova AI features.",
                            color = Color(0xFF9BA4BA),
                            fontSize = 11.sp
                        )
                    }
                }

                OutlinedButton(
                    onClick = { showAmbientVisualizer = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(tx("نورپردازی واکنشی"))
                }

                Box {
                    OutlinedButton(onClick = { languageMenuExpanded = true }) {
                        Text(when (uiLanguage) {
                            "fa" -> "تنظیمات • زبان: فارسی"
                            "ru" -> "Настройки • Язык: Русский"
                            "ar" -> "الإعدادات • اللغة: العربية"
                            else -> "Settings • Language: English"
                        })
                    }
                    DropdownMenu(
                        expanded = languageMenuExpanded,
                        onDismissRequest = { languageMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(when (uiLanguage) {
                                    "fa" -> "زبان گوشی (فارسی)"
                                    "ru" -> "Язык телефона (Русский)"
                                    "ar" -> "لغة الهاتف (العربية)"
                                    else -> "Device language (English)"
                                })
                            },
                            onClick = { saveLanguageChoice("system") }
                        )
                        DropdownMenuItem(
                            text = { Text("English") },
                            onClick = {
                                saveLanguageChoice("en")
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("فارسی") },
                            onClick = {
                                saveLanguageChoice("fa")
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Русский") },
                            onClick = {
                                saveLanguageChoice("ru")
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("العربية") },
                            onClick = {
                                saveLanguageChoice("ar")
                            }
                        )
                    }
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Panel),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(tx("دریافت آنلاین تصویر جلد آلبوم"), color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (uiLanguage == "fa") "نام آلبوم و هنرمند برای یافتن جلد به MusicBrainz فرستاده می‌شود." else "Album and artist names are sent to MusicBrainz to find artwork.",
                                    color = Color(0xFF9BA4BA),
                                    fontSize = 10.sp
                                )
                            }
                            Switch(
                                checked = onlineAlbumArtEnabled,
                                onCheckedChange = {
                                    onlineAlbumArtEnabled = it
                                    onlineFeaturePreferences.edit().putBoolean("online_album_art", it).apply()
                                }
                            )
                        }
                        Divider(color = Color(0xFF343241))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(tx("تطبیق آنلاین هنرمند"), color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (uiLanguage == "fa") "فقط عنوان آهنگ یا نام فایل برای تطبیق ارسال می‌شود، نه فایل صوتی." else "Only the track title or filename is sent for matching, never the audio file.",
                                    color = Color(0xFF9BA4BA),
                                    fontSize = 10.sp
                                )
                            }
                            Switch(
                                checked = onlineArtistMatchingEnabled,
                                onCheckedChange = {
                                    onlineArtistMatchingEnabled = it
                                    onlineFeaturePreferences.edit().putBoolean("online_artist_matching", it).apply()
                                }
                            )
                        }
                    }
                }

                OutlinedButton(onClick = {
                    benchmarkRoutes = AudioDeviceBenchmark.inspect(context)
                    showBenchmarkDialog = true
                }) {
                    Text(when (uiLanguage) {
                        "fa" -> "بنچمارک دستگاه صوتی"
                        "ru" -> "Тест аудиоустройств"
                        "ar" -> "اختبار أجهزة الصوت"
                        else -> "Audio benchmark"
                    })
                }

                OutlinedButton(
                    onClick = {
                        showSpecialProfiles = true
                        assistantMessage = ""
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (uiLanguage == "fa") "✦ بخش ویژه: دستیار و یادگیری سلیقه" else "✦ Special: Assistant & Taste Learning")
                }

                }

                // Google Cast SDK owns receiver discovery and the route picker lifecycle.
                // The button establishes/selects a Cast session; media handoff is a separate stage.
                val castContext = remember(context) {
                    runCatching {
                        com.google.android.gms.cast.framework.CastContext.getSharedInstance(context)
                    }.getOrNull()
                }
                // Use the Cast SDK's route provider directly. The stock MediaRouteButton
                // constructs an AppCompat controller using the host Activity theme, which
                // can resolve a transparent background in Compose-hosted activities.
                val castMediaRouter = remember(context) {
                    androidx.mediarouter.media.MediaRouter.getInstance(context)
                }
                val castRouteSelector = remember(context) {
                    androidx.mediarouter.media.MediaRouteSelector.Builder()
                        .addControlCategory(
                            com.google.android.gms.cast.CastMediaControlIntent.categoryForCast(
                                context.getString(R.string.cast_receiver_app_id)
                            )
                        )
                        .build()
                }
                var availableCastRoutes by remember {
                    mutableStateOf(emptyList<androidx.mediarouter.media.MediaRouter.RouteInfo>())
                }
                val refreshCastRoutes = remember(castMediaRouter, castRouteSelector) {
                    {
                        availableCastRoutes = castMediaRouter.routes.filter { route ->
                            route.isEnabled && route.matchesSelector(castRouteSelector)
                        }
                    }
                }
                DisposableEffect(castMediaRouter, castRouteSelector, selectedMainTab) {
                    if (selectedMainTab != "outputs") {
                        availableCastRoutes = emptyList()
                        onDispose { }
                    } else {
                        val callback = object : androidx.mediarouter.media.MediaRouter.Callback() {
                            override fun onRouteAdded(
                                router: androidx.mediarouter.media.MediaRouter,
                                route: androidx.mediarouter.media.MediaRouter.RouteInfo
                            ) = refreshCastRoutes()

                            override fun onRouteRemoved(
                                router: androidx.mediarouter.media.MediaRouter,
                                route: androidx.mediarouter.media.MediaRouter.RouteInfo
                            ) = refreshCastRoutes()

                            override fun onRouteChanged(
                                router: androidx.mediarouter.media.MediaRouter,
                                route: androidx.mediarouter.media.MediaRouter.RouteInfo
                            ) = refreshCastRoutes()

                            override fun onRouteSelected(
                                router: androidx.mediarouter.media.MediaRouter,
                                route: androidx.mediarouter.media.MediaRouter.RouteInfo,
                                reason: Int
                            ) = refreshCastRoutes()

                            override fun onRouteUnselected(
                                router: androidx.mediarouter.media.MediaRouter,
                                route: androidx.mediarouter.media.MediaRouter.RouteInfo,
                                reason: Int
                            ) = refreshCastRoutes()
                        }
                        castMediaRouter.addCallback(
                            castRouteSelector,
                            callback,
                            androidx.mediarouter.media.MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN
                        )
                        refreshCastRoutes()
                        onDispose { castMediaRouter.removeCallback(callback) }
                    }
                }
                LaunchedEffect(castContext, castMediaServer) {
                    if (castMediaServer == null || castContext == null) {
                        castPositionMs = 0L
                        castDurationMs = 0L
                        castIsSeeking = false
                    } else {
                        while (true) {
                            val remote = castContext.sessionManager.currentCastSession?.remoteMediaClient
                            if (remote != null) {
                                castDurationMs = remote.getStreamDuration().coerceAtLeast(0L)
                                if (!castIsSeeking) {
                                    castPositionMs = remote.getApproximateStreamPosition()
                                        .coerceIn(0L, castDurationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
                                }
                            }
                            delay(500L)
                        }
                    }
                }
                val onCastSessionEnded = rememberUpdatedState {
                    castRequestGeneration++
                    castDspExporter.cancel()
                    castExporting = false
                    castExportProgress = -1
                    castMediaServer?.close()
                    castMediaServer = null
                    castExportFile?.delete()
                    castExportFile = null
                    castStatus = tx("اتصال Chromecast قطع شد")
                }
                LaunchedEffect(castExporting, castDspExporter) {
                    while (castExporting) {
                        castDspExporter.progressPercent()?.let { castExportProgress = it }
                        delay(500L)
                    }
                }
                // DisposableEffect's onDispose keeps the values captured when the
                // effect was installed. Read the latest state so resources created
                // later in the Cast session are also released when this screen leaves.
                val latestCastMediaServer = rememberUpdatedState(castMediaServer)
                val latestCastExportFile = rememberUpdatedState(castExportFile)
                DisposableEffect(castDspExporter) {
                    onDispose {
                        castDspExporter.close()
                        latestCastMediaServer.value?.close()
                        latestCastExportFile.value?.delete()
                    }
                }
                val onCastSessionStartFailed = rememberUpdatedState {
                    castStatus = tx("اتصال Chromecast ناموفق بود")
                }
                DisposableEffect(castContext) {
                    val manager = castContext?.sessionManager
                    if (manager == null) {
                        onDispose { }
                    } else {
                        val listener = object : com.google.android.gms.cast.framework.SessionManagerListener<com.google.android.gms.cast.framework.CastSession> {
                            override fun onSessionStarting(session: com.google.android.gms.cast.framework.CastSession) = Unit
                            override fun onSessionStarted(session: com.google.android.gms.cast.framework.CastSession, sessionId: String) = Unit
                            override fun onSessionStartFailed(session: com.google.android.gms.cast.framework.CastSession, error: Int) {
                                onCastSessionStartFailed.value()
                            }
                            override fun onSessionEnding(session: com.google.android.gms.cast.framework.CastSession) = Unit
                            override fun onSessionEnded(session: com.google.android.gms.cast.framework.CastSession, error: Int) {
                                onCastSessionEnded.value()
                            }
                            override fun onSessionResuming(session: com.google.android.gms.cast.framework.CastSession, sessionId: String) = Unit
                            override fun onSessionResumed(session: com.google.android.gms.cast.framework.CastSession, wasSuspended: Boolean) = Unit
                            override fun onSessionResumeFailed(session: com.google.android.gms.cast.framework.CastSession, error: Int) {
                                onCastSessionStartFailed.value()
                            }
                            override fun onSessionSuspended(session: com.google.android.gms.cast.framework.CastSession, reason: Int) = Unit
                        }
                        manager.addSessionManagerListener(
                            listener,
                            com.google.android.gms.cast.framework.CastSession::class.java
                        )
                        onDispose {
                            manager.removeSessionManagerListener(
                                listener,
                                com.google.android.gms.cast.framework.CastSession::class.java
                            )
                        }
                    }
                }
                if (castContext != null && selectedMainTab == "outputs") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            when (uiLanguage) {
                                "fa" -> "دستگاه‌های Chromecast"
                                "ru" -> "Устройства Chromecast"
                                "ar" -> "أجهزة Chromecast"
                                else -> "Chromecast devices"
                            },
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedButton(
                            onClick = refreshCastRoutes,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                when (uiLanguage) {
                                    "fa" -> "جست‌وجوی دوبارهٔ دستگاه‌ها"
                                    "ru" -> "Повторить поиск устройств"
                                    "ar" -> "إعادة البحث عن الأجهزة"
                                    else -> "Refresh device search"
                                }
                            )
                        }
                        if (availableCastRoutes.isEmpty()) {
                            Text(
                                when (uiLanguage) {
                                    "fa" -> "در حال جست‌وجوی گیرنده‌های سازگار در شبکهٔ Wi-Fi..."
                                    "ru" -> "Поиск совместимых устройств в сети Wi-Fi..."
                                    "ar" -> "جارٍ البحث عن الأجهزة المتوافقة عبر Wi-Fi..."
                                    else -> "Searching for compatible receivers on Wi-Fi..."
                                },
                                color = Color(0xFF9BA4BA),
                                fontSize = 12.sp
                            )
                        } else {
                            availableCastRoutes.forEach { route ->
                                OutlinedButton(
                                    onClick = { route.select() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        (if (route.isSelected) "✓ " else "") + route.name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        enabled = songs.getOrNull(selectedIndex) != null && !castExporting,
                        onClick = {
                            val track = songs.getOrNull(selectedIndex)
                            if (track == null) {
                                castStatus = tx("ابتدا یک آهنگ انتخاب کن")
                            } else {
                                val session = castContext.sessionManager.currentCastSession
                                val remote = session?.remoteMediaClient
                                if (remote == null) {
                                    castStatus = tx("ابتدا Chromecast را از فهرست دستگاه‌ها متصل کن")
                                } else {
                                    val requestId = ++castRequestGeneration
                                    castDspExporter.cancel()
                                    castMediaServer?.close()
                                    castMediaServer = null
                                    castExportFile?.delete()
                                    castExportFile = null
                                    castExporting = true
                                    castExportProgress = 0
                                    castStatus = tx("در حال اعمال تنظیمات DSP و آماده‌سازی آهنگ برای Chromecast...")
                                    val snapshot = DspSettingsSnapshot(
                                        eqEnabled = eqEnabled,
                                        preampDb = preampDb,
                                        compressorEnabled = compressorEnabled,
                                        compressorThresholdDb = compressorThresholdDb,
                                        compressorRatio = compressorRatio,
                                        limiterEnabled = limiterEnabled,
                                        limiterCeilingDb = limiterCeilingDb,
                                        selectedPreset = selectedEqPreset,
                                        bands = (0 until dsp.bandCount).map(dsp::bandSettings)
                                    )
                                    val output = File(
                                        context.cacheDir,
                                        "sadr-cast-${System.currentTimeMillis()}-$requestId.m4a"
                                    )
                                    castDspExporter.start(
                                        track.uri,
                                        output,
                                        snapshot,
                                        object : CastDspExporter.Callback {
                                            override fun onCompleted(outputFile: File) {
                                                if (requestId != castRequestGeneration) {
                                                    outputFile.delete()
                                                    return
                                                }
                                                castExporting = false
                                                castExportProgress = 100
                                                coroutineScope.launch {
                                                    val server = LocalMediaHttpServer(outputFile)
                                                    try {
                                                        val mediaUrl = withContext(Dispatchers.IO) {
                                                            server.start()
                                                        }
                                                        if (requestId != castRequestGeneration) {
                                                            server.close()
                                                            outputFile.delete()
                                                            return@launch
                                                        }
                                                        castMediaServer = server
                                                        castExportFile = outputFile
                                                        val metadata = com.google.android.gms.cast.MediaMetadata(
                                                            com.google.android.gms.cast.MediaMetadata.MEDIA_TYPE_MUSIC_TRACK
                                                        ).apply {
                                                            putString(
                                                                com.google.android.gms.cast.MediaMetadata.KEY_TITLE,
                                                                track.title?.takeIf { it.isNotBlank() } ?: track.name
                                                            )
                                                            track.artist?.takeIf { it.isNotBlank() }?.let {
                                                                putString(
                                                                    com.google.android.gms.cast.MediaMetadata.KEY_ARTIST,
                                                                    it
                                                                )
                                                            }
                                                            track.album?.takeIf { it.isNotBlank() }?.let {
                                                                putString(
                                                                    com.google.android.gms.cast.MediaMetadata.KEY_ALBUM_TITLE,
                                                                    it
                                                                )
                                                            }
                                                        }
                                                        val mediaInfo = com.google.android.gms.cast.MediaInfo.Builder(mediaUrl)
                                                            .setContentType("audio/mp4")
                                                            .setStreamType(com.google.android.gms.cast.MediaInfo.STREAM_TYPE_BUFFERED)
                                                            .setMetadata(metadata)
                                                            .build()
                                                        val request = com.google.android.gms.cast.MediaLoadRequestData.Builder()
                                                            .setMediaInfo(mediaInfo)
                                                            .setAutoplay(true)
                                                            .setCurrentTime(0L)
                                                            .build()
                                                        remote.load(request).setResultCallback { result ->
                                                            if (requestId != castRequestGeneration) {
                                                                server.close()
                                                                outputFile.delete()
                                                            } else if (result.status.isSuccess) {
                                                                castStatus = tx("نسخهٔ پردازش‌شده با DSP برای Chromecast ارسال شد")
                                                            } else {
                                                                server.close()
                                                                outputFile.delete()
                                                                if (castMediaServer === server) castMediaServer = null
                                                                if (castExportFile == outputFile) castExportFile = null
                                                                castStatus = tx("Chromecast فایل پردازش‌شده را نپذیرفت؛ قالب رسانه یا ارتباط شبکه را بررسی کن")
                                                            }
                                                        }
                                                    } catch (failure: Exception) {
                                                        server.close()
                                                        outputFile.delete()
                                                        if (castMediaServer === server) castMediaServer = null
                                                        if (castExportFile == outputFile) castExportFile = null
                                                        if (requestId == castRequestGeneration) {
                                                            castStatus = tx("ارسال فایل پردازش‌شده به Chromecast ناموفق بود") +
                                                                ": " + (failure.message ?: "unknown error")
                                                        }
                                                    }
                                                }
                                            }

                                            override fun onError(error: Exception) {
                                                if (requestId != castRequestGeneration) {
                                                    output.delete()
                                                    return
                                                }
                                                castExporting = false
                                                castExportProgress = -1
                                                output.delete()
                                                castStatus = tx("پردازش DSP برای Chromecast ناموفق بود") +
                                                    ": " + (error.message ?: "unknown error")
                                            }
                                        }
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            when (uiLanguage) {
                                "fa" -> "پردازش و پخش آهنگ روی Chromecast"
                                "ru" -> "Обработать и воспроизвести на Chromecast"
                                "ar" -> "معالجة وتشغيل على Chromecast"
                                else -> "Process and play on Chromecast"
                            }
                        )
                    }
                    if (castExporting) {
                        Text(
                            if (castExportProgress >= 0)
                                tx("در حال پردازش صدا:") + " $castExportProgress%"
                            else tx("در حال پردازش صدا برای Chromecast..."),
                            color = Mint,
                            fontSize = 12.sp
                        )
                        OutlinedButton(
                            onClick = {
                                castRequestGeneration++
                                castDspExporter.cancel()
                                castExporting = false
                                castExportProgress = -1
                                castStatus = tx("پردازش Chromecast لغو شد")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(tx("لغو پردازش")) }
                    }
                    if (castMediaServer != null) {
                        val castSliderMax = castDurationMs.coerceAtLeast(1L).toFloat()
                        Slider(
                            value = if (castIsSeeking) castSeekPreviewMs.coerceIn(0f, castSliderMax)
                                else castPositionMs.toFloat().coerceIn(0f, castSliderMax),
                            onValueChange = { value ->
                                castIsSeeking = true
                                castSeekPreviewMs = value
                            },
                            onValueChangeFinished = {
                                val target = castSeekPreviewMs.toLong().coerceIn(0L, castDurationMs)
                                val remote = castContext.sessionManager.currentCastSession?.remoteMediaClient
                                if (remote == null) {
                                    castStatus = tx("ابتدا Chromecast را از فهرست دستگاه‌ها متصل کن")
                                } else {
                                    remote.seek(target).setResultCallback { result ->
                                        castStatus = if (result.status.isSuccess) {
                                            tx("موقعیت پخش Chromecast تغییر کرد")
                                        } else {
                                            tx("جابه‌جایی زمان Chromecast ناموفق بود")
                                        }
                                    }
                                }
                                castPositionMs = target
                                castIsSeeking = false
                            },
                            enabled = castDurationMs > 0L,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(formatTime(if (castIsSeeking) castSeekPreviewMs.toLong() else castPositionMs), color = Color(0xFF9BA4BA), fontSize = 11.sp)
                            Text(formatTime(castDurationMs), color = Color(0xFF9BA4BA), fontSize = 11.sp)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val remote = castContext.sessionManager.currentCastSession?.remoteMediaClient
                                    if (remote == null) {
                                        castStatus = tx("ابتدا Chromecast را از فهرست دستگاه‌ها متصل کن")
                                    } else {
                                        remote.pause().setResultCallback { result ->
                                            castStatus = if (result.status.isSuccess) {
                                                tx("پخش Chromecast متوقف شد")
                                            } else {
                                                tx("توقف پخش Chromecast ناموفق بود")
                                            }
                                        }
                                    }
                                }
                            ) {
                                Text(when (uiLanguage) {
                                    "fa" -> "مکث"
                                    "ru" -> "Пауза"
                                    "ar" -> "إيقاف مؤقت"
                                    else -> "Pause"
                                })
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val remote = castContext.sessionManager.currentCastSession?.remoteMediaClient
                                    if (remote == null) {
                                        castStatus = tx("ابتدا Chromecast را از فهرست دستگاه‌ها متصل کن")
                                    } else {
                                        remote.play().setResultCallback { result ->
                                            castStatus = if (result.status.isSuccess) {
                                                tx("پخش Chromecast از سر گرفته شد")
                                            } else {
                                                tx("ادامه پخش Chromecast ناموفق بود")
                                            }
                                        }
                                    }
                                }
                            ) {
                                Text(when (uiLanguage) {
                                    "fa" -> "ادامه پخش"
                                    "ru" -> "Продолжить"
                                    "ar" -> "استئناف"
                                    else -> "Resume"
                                })
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                castRequestGeneration++
                                castDspExporter.cancel()
                                castExporting = false
                                castExportProgress = -1
                                runCatching {
                                    castContext.sessionManager.currentCastSession?.remoteMediaClient?.stop()
                                }
                                castMediaServer?.close()
                                castMediaServer = null
                                castExportFile?.delete()
                                castExportFile = null
                                castStatus = tx("ارسال Chromecast متوقف شد")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                when (uiLanguage) {
                                    "fa" -> "توقف Chromecast"
                                    "ru" -> "Остановить Chromecast"
                                    "ar" -> "إيقاف Chromecast"
                                    else -> "Stop Chromecast"
                                }
                            )
                        }
                    }
                    if (castStatus.isNotBlank()) {
                        Text(castStatus, color = Color(0xFF9BA4BA), fontSize = 12.sp)
                    }
                }

                if (selectedMainTab == "outputs") WifiDirectDiscoveryPanel(uiLanguage)

                if (selectedMainTab == "player") {
                if (showQueueScreen) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { showQueueScreen = false }) {
                            Text("‹  " + tx("بازگشت به پخش"), color = Violet)
                        }
                        Text(tx("صف پخش"), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "${player.mediaItemCount}",
                            color = Mint,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        tx("آهنگ‌های بارگذاری‌شده در پخش‌کننده"),
                        color = Color(0xFF9BA4BA),
                        fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    )
                    if (player.mediaItemCount == 0) {
                        Text(
                            tx("صف پخش خالی است؛ از کتابخانه یک آهنگ انتخاب کن."),
                            color = Color(0xFFB9C1D3),
                            modifier = Modifier.padding(vertical = 28.dp)
                        )
                    } else {
                        val queueDisplayOrder = remember(
                            player.currentMediaItemIndex,
                            player.mediaItemCount,
                            player.shuffleModeEnabled,
                            player.repeatMode,
                            player.currentTimeline
                        ) {
                            buildQueueDisplayOrder(player)
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            itemsIndexed(queueDisplayOrder) { queueIndex, mediaIndex ->
                                val mediaItem = player.getMediaItemAt(mediaIndex)
                                val mediaUri = mediaItem.localConfiguration?.uri?.toString()
                                val track = songs.firstOrNull { it.uri.toString() == mediaUri }
                                val title = mediaItem.mediaMetadata.title?.toString()
                                    ?.takeIf(String::isNotBlank)
                                    ?: track?.title?.takeIf(String::isNotBlank)
                                    ?: track?.name
                                    ?: mediaUri?.substringAfterLast('/')?.substringBefore('?')
                                    ?: tx("آهنگ ناشناس")
                                val artist = mediaItem.mediaMetadata.artist?.toString()
                                    ?.takeIf(String::isNotBlank)
                                    ?: track?.artist.orEmpty()
                                val isCurrent = mediaIndex == player.currentMediaItemIndex
                                Surface(
                                    onClick = {
                                        player.seekTo(mediaIndex, 0L)
                                        player.play()
                                        selectedIndex = songs.indexOfFirst { it.uri.toString() == mediaUri }
                                            .takeIf { it >= 0 } ?: selectedIndex
                                        selectedName = title
                                        showQueueScreen = false
                                    },
                                    color = if (isCurrent) Color(0xFF30294A) else Panel,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            if (isCurrent) "♫" else (queueIndex + 1).toString(),
                                            color = if (isCurrent) Mint else Color(0xFF8F91A5),
                                            fontSize = 14.sp,
                                            modifier = Modifier.width(30.dp)
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                title,
                                                color = if (isCurrent) Color.White else Color(0xFFE0DCEB),
                                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (artist.isNotBlank()) {
                                                Text(
                                                    artist,
                                                    color = Color(0xFF9BA4BA),
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (isCurrent) {
                                            Text(tx("در حال پخش"), color = Mint, fontSize = 10.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    FilledTonalButton(
                        onClick = { showQueueScreen = true },
                        enabled = player.mediaItemCount > 0
                    ) {
                        Text("☷  " + tx("صف پخش") + "  •  " + player.mediaItemCount)
                    }
                }
                val currentTrack = songs.getOrNull(selectedIndex)
                val currentTrackUri = currentTrack?.uri?.toString()
                val currentArtist = currentTrack?.artist?.takeIf { it.isNotBlank() }
                    ?: tx("هنرمند نامشخص")
                val currentAlbum = currentTrack?.album?.takeIf { it.isNotBlank() }

                // Album-art-first layout: square artwork, then a clearly grouped
                // title/artist block. Playback and DLNA callbacks remain untouched.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(26.dp))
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
                    if (albumArtBitmap != null) {
                        Image(
                            bitmap = albumArtBitmap!!,
                            contentDescription = selectedName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            Modifier
                                .size(156.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = .08f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("♫", color = Color.White, fontSize = 94.sp)
                        }
                    }
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(76.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color(0xB8000000))
                                )
                            )
                    )
                    Text(
                        "NOVA AI  •  NOW PLAYING",
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 16.dp, bottom = 14.dp),
                        color = Color.White.copy(alpha = .88f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.5.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            selectedName,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            currentArtist,
                            color = Mint,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (currentAlbum != null) {
                            Text(
                                currentAlbum,
                                color = Color(0xFF9BA4BA),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    HeartLikeButton(
                        liked = currentTrackUri != null && currentTrackUri in likedSongs,
                        enabled = currentTrackUri != null,
                        language = uiLanguage,
                        onToggle = {
                            val uri = currentTrackUri
                            if (uri != null) {
                                val wasLiked = uri in likedSongs
                                val updated = if (wasLiked) likedSongs - uri else likedSongs + uri
                                likedSongs = updated
                                likesPreferences.edit().putStringSet("liked_uris", updated).apply()
                                if (!wasLiked) recordArtistEvent(currentTrack, ListeningEvent.LIKED)
                            }
                        }
                    )
                }

                Text(
                    if (songs.isEmpty()) "NOVA AI • DLNA"
                    else tx("${songs.size} آهنگ در صف فعلی"),
                    color = Color(0xFF858EA4),
                    fontSize = 10.sp,
                    letterSpacing = 1.1.sp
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
                        val targetPosition = seekPreview.toLong()
                        player.seekTo(targetPosition)
                        positionMs = targetPosition
                        isSeeking = false
                        if (dlnaStreaming || dlnaPlaybackActive) {
                            // A seek invalidates the current HTTP response. Rebind the
                            // same track URL to the new PCM generation and make the
                            // renderer reopen it, rather than leaving it on a dead GET.
                            dlnaPcmTap.discardQueuedPackets()
                            val sessionId = dlnaSessionGeneration
                            coroutineScope.launch {
                                val server = dlnaHttpServer
                                val resource = dlnaCurrentTrackResource
                                val renderer = dlnaSelectedRenderer
                                val track = songs.getOrNull(selectedIndex)
                                if (server == null || resource == null || renderer == null || track == null ||
                                    dlnaSessionGeneration != sessionId || selectedIndex != dlnaCurrentTrackIndex
                                ) return@launch
                                runCatching {
                                    val mediaUrl = server.mediaUrl(resource)
                                    val metadata = buildDlnaDidlMetadata(
                                        mediaUrl = mediaUrl,
                                        mimeType = resource.mimeType,
                                        title = track.title?.takeIf(String::isNotBlank) ?: track.name,
                                        artist = track.artist,
                                        album = track.album
                                    )
                                    check(dlnaCommandController.seek(
                                        sessionId,
                                        { service.dlnaSessionOwner.currentSessionId() },
                                        setUri = {
                                            check(server.activateTrack(resource.path)) {
                                                "Could not reactivate DLNA track after seek"
                                            }
                                            DlnaDiscovery.setAvTransportUri(renderer, mediaUrl, metadata)
                                        },
                                        play = { DlnaDiscovery.play(renderer) }
                                    )) { "DLNA session expired during seek" }
                                    dlnaStatus = tx("جست‌وجوی زمانی روی گیرنده اعمال شد")
                                }.onFailure { failure ->
                                    if (dlnaSessionGeneration == sessionId) {
                                        advanceDlnaSession()
                                        dlnaPlaybackActive = false
                                        dlnaStreaming = false
                                        dlnaPcmTap.streamingEnabled = false
                                        dlnaPcmTap.clearStream()
                                        dlnaHttpServer?.close()
                                        dlnaHttpServer = null
                                        dlnaCurrentTrackResource = null
                                        dlnaCurrentTrackIndex = -1
                                        player.volume = volumeBeforeDlna
                                        dlnaMuteApplied.set(false)
                                        dlnaStatus = tx("جست‌وجوی گیرنده ناموفق بود: ${failure.message}")
                                        runCatching { DlnaDiscovery.stop(renderer) }
                                    }
                                }
                            }
                        }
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
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    FilledTonalIconButton(
                        onClick = { player.shuffleModeEnabled = !player.shuffleModeEnabled },
                        enabled = songs.isNotEmpty()
                    ) {
                        Icon(
                            Icons.Default.Shuffle,
                            contentDescription = tx("پخش تصادفی"),
                            tint = if (player.shuffleModeEnabled) Mint else Color.White
                        )
                    }

                    Spacer(Modifier.width(8.dp))

                    FilledIconButton(
                        onClick = {
                            if (player.currentPosition > 3000L || !player.hasPreviousMediaItem()) {
                                if (player.currentPosition > 3000L) recordArtistEvent(songs.getOrNull(selectedIndex), ListeningEvent.REPLAYED)
                                player.seekTo(0L)
                            } else {
                                recordArtistEvent(songs.getOrNull(selectedIndex), ListeningEvent.SKIPPED)
                                player.seekToPreviousMediaItem()
                            }
                        },
                        enabled = selectedIndex >= 0
                    ) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = tx("آهنگ قبلی"))
                    }

                    Spacer(Modifier.width(8.dp))

                    FilledIconButton(
                        onClick = {
                            // Keep the local decoder clock and remote renderer in sync.
                            pausedByZeroVolume = false
                            if (player.isPlaying) {
                                player.pause()
                                if (dlnaPlaybackActive) {
                                    dlnaRemotePaused = true
                                    dlnaSelectedRenderer?.let { renderer ->
                                        val sessionId = dlnaSessionGeneration
                                        coroutineScope.launch {
                                            runCatching {
                                                dlnaCommandController.pause(sessionId, { service.dlnaSessionOwner.currentSessionId() }) {
                                                    if (dlnaPlaybackActive) DlnaDiscovery.pause(renderer)
                                                }
                                            }.onFailure {
                                                if (dlnaSessionGeneration == sessionId) {
                                                    dlnaStatus = tx("مکث گیرنده ناموفق بود: ${it.message}")
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                player.play()
                                if (dlnaPlaybackActive) {
                                    dlnaRemotePaused = false
                                    dlnaSelectedRenderer?.let { renderer ->
                                        val sessionId = dlnaSessionGeneration
                                        coroutineScope.launch {
                                            runCatching {
                                                dlnaCommandController.resume(sessionId, { service.dlnaSessionOwner.currentSessionId() }) {
                                                    if (dlnaPlaybackActive) DlnaDiscovery.play(renderer)
                                                }
                                            }.onFailure {
                                                if (dlnaSessionGeneration == sessionId) {
                                                    dlnaStatus = tx("ادامهٔ پخش گیرنده ناموفق بود: ${it.message}")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        enabled = selectedIndex >= 0,
                        modifier = Modifier.size(58.dp)
                    ) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = tx("پخش یا مکث"),
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Spacer(Modifier.width(8.dp))

                    FilledIconButton(
                        onClick = {
                            recordArtistEvent(songs.getOrNull(selectedIndex), ListeningEvent.SKIPPED)
                            player.seekToNextMediaItem()
                        },
                        enabled = selectedIndex >= 0 &&
                            (player.shuffleModeEnabled || player.hasNextMediaItem())
                    ) {
                        Icon(Icons.Default.SkipNext, contentDescription = tx("آهنگ بعدی"))
                    }

                    Spacer(Modifier.width(8.dp))

                    FilledTonalIconButton(
                        onClick = {
                            player.repeatMode = when (player.repeatMode) {
                                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                else -> Player.REPEAT_MODE_OFF
                            }
                            repeatMode = player.repeatMode
                        },
                        enabled = songs.isNotEmpty()
                    ) {
                        Icon(
                            if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne
                            else Icons.Default.Repeat,
                            contentDescription = tx("تکرار"),
                            tint = if (repeatMode == Player.REPEAT_MODE_OFF) Color.White else Mint
                        )
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF171D2C),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            Triple("equalizer", "Graphic", tx("اکولایزر")),
                            Triple("outputs", "Network", tx("شبکه")),
                            Triple("settings", "Settings", tx("تنظیمات"))
                        ).forEach { (destination, symbol, label) ->
                            Surface(
                                onClick = {
                                    selectedMainTab = destination
                                    if (destination == "equalizer") showEqualizer = true
                                },
                                modifier = Modifier.weight(1f),
                                color = Color(0xFF242B3E),
                                shape = RoundedCornerShape(13.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        when (symbol) {
                                            "Graphic" -> "♫"
                                            "Network" -> "⇄"
                                            else -> "⚙"
                                        },
                                        color = Mint,
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        label,
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
                }

                }

                if (selectedMainTab == "library") {
                val libraryArtistCount = libraryTracks.map { track ->
                    artistOverrides[track.uri.toString()]
                        ?: ArtistNameResolver.resolve(track.artist, track.name, tx("هنرمند نامشخص"), uiLanguage)
                }.distinct().size
                val libraryAlbumCount = libraryTracks.mapNotNull { it.album?.takeIf(String::isNotBlank) }.distinct().size
                val libraryLikedCount = libraryTracks.count { it.uri.toString() in likedSongs }
                val libraryFolderCount = libraryTracks.map { it.folderPath }.distinct().size
                val libraryGenreCount = libraryTracks.mapNotNull { it.genre?.takeIf(String::isNotBlank) }.distinct().size

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    color = Color(0xFF1C2032)
                ) {
                    Column(
                        Modifier.padding(horizontal = 18.dp, vertical = 17.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                when (uiLanguage) {
                                    "fa" -> "کتابخانه شما"
                                    "ru" -> "Ваша медиатека"
                                    "ar" -> "مكتبتك الموسيقية"
                                    else -> "Your music library"
                                },
                                color = Color.White,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "NOVA • LIBRARY",
                                color = Mint,
                                fontSize = 9.sp,
                                letterSpacing = 1.4.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            when (uiLanguage) {
                                "fa" -> if (songs.isEmpty()) "برای شروع، پوشه موسیقی‌ات را انتخاب کن." else "موسیقی‌هایت مرتب و آماده پخش هستند."
                                "ru" -> if (songs.isEmpty()) "Выберите папку с музыкой, чтобы начать." else "Ваша музыка готова к воспроизведению."
                                "ar" -> if (songs.isEmpty()) "اختر مجلد الموسيقى للبدء." else "موسيقاك جاهزة للتشغيل."
                                else -> if (songs.isEmpty()) "Choose your music folder to get started." else "Your music is organized and ready to play."
                            },
                            color = Color(0xFFABB3C7),
                            fontSize = 12.sp
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    listOf(
                        Triple(libraryTracks.size.toString(), when (uiLanguage) { "fa" -> "آهنگ" "ru" -> "Треки" "ar" -> "مقاطع" else -> "Tracks" }, "♫"),
                        Triple(libraryArtistCount.toString(), when (uiLanguage) { "fa" -> "هنرمند" "ru" -> "Артисты" "ar" -> "فنانون" else -> "Artists" }, "♬"),
                        Triple(libraryAlbumCount.toString(), when (uiLanguage) { "fa" -> "آلبوم" "ru" -> "Альбомы" "ar" -> "ألبومات" else -> "Albums" }, "▤"),
                        Triple(libraryLikedCount.toString(), when (uiLanguage) { "fa" -> "پسندیده" "ru" -> "Избранное" "ar" -> "المفضلة" else -> "Liked" }, "♥")
                    ).forEach { metric ->
                        Surface(
                            modifier = Modifier.weight(1f).clickable {
                                selectedLibraryCollection = when (metric.second) {
                                    "Tracks", "آهنگ", "Треки", "مقاطع" -> "tracks"
                                    "Artists", "هنرمند", "Артисты", "فنانون" -> "artists"
                                    "Albums", "آلبوم", "Альбомы", "ألبومات" -> "albums"
                                    else -> "liked"
                                }
                                selectedArtist = null
                                selectedAlbum = null
                                selectedFolder = null
                                selectedGenre = null
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = if (
                                (selectedLibraryCollection == "tracks" && metric.third == "♫") ||
                                (selectedLibraryCollection == "artists" && metric.third == "♬") ||
                                (selectedLibraryCollection == "albums" && metric.third == "▤") ||
                                (selectedLibraryCollection == "liked" && metric.third == "♥")
                            ) Color(0xFF292542) else Color(0xFF151A29)
                        ) {
                            Column(
                                Modifier.padding(vertical = 12.dp, horizontal = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(metric.third, color = Violet, fontSize = 17.sp)
                                Text(metric.first, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                Text(metric.second, color = Color(0xFF9BA4BA), fontSize = 9.sp, maxLines = 1)
                            }
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    listOf(
                        Triple("folders", libraryFolderCount.toString(), tx("پوشه‌ها")),
                        Triple("genres", libraryGenreCount.toString(), tx("سبک‌های موسیقی")),
                        Triple("queue", player.mediaItemCount.toString(), tx("صف پخش")),
                        Triple("playlists", savedPlaylists.size.toString(), tx("فهرست‌های پخش"))
                    ).forEach { (key, count, label) ->
                        Surface(
                            onClick = {
                                if (key == "queue") {
                                    selectedMainTab = "player"
                                    showQueueScreen = true
                                } else {
                                    selectedLibraryCollection = key
                                    selectedArtist = null
                                    selectedAlbum = null
                                    selectedFolder = null
                                    selectedGenre = null
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(15.dp),
                            color = if (selectedLibraryCollection == key) Color(0xFF292542) else Color(0xFF151A29)
                        ) {
                            Column(Modifier.padding(vertical = 12.dp, horizontal = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(if (key == "folders") "▰" else if (key == "genres") "♫" else "☷", color = Violet, fontSize = 17.sp)
                                Text(count, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(label, color = Color(0xFF9BA4BA), fontSize = 10.sp, maxLines = 1)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(onClick = { picker.launch(null) }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                        Spacer(Modifier.width(7.dp))
                        Text(tx("انتخاب پوشه موسیقی"))
                    }
                    Spacer(Modifier.width(10.dp))
                    FilledIconButton(
                        onClick = {
                            pausedByZeroVolume = false
                            dlnaPausedByZeroVolume = false
                            if (dlnaPlaybackActive || dlnaStreaming) {
                                advanceDlnaSession()
                                val stoppedSessionId = dlnaSessionGeneration
                                dlnaStreaming = false
                                dlnaSelectedRenderer?.let { renderer ->
                                    coroutineScope.launch {
                                        runCatching { dlnaCommandController.stop(stoppedSessionId, { service.dlnaSessionOwner.currentSessionId() }) { DlnaDiscovery.stop(renderer) } }
                                    }
                                }
                                dlnaPlaybackActive = false
                                dlnaPcmTap.streamingEnabled = false
                                dlnaPcmTap.clearStream()
                                dlnaHttpServer?.close()
                                dlnaHttpServer = null
                                player.volume = volumeBeforeDlna
                                dlnaMuteApplied.set(false)
                            }
                            player.stop()
                            player.seekTo(0)
                            positionMs = 0L
                            isPlaying = false
                        },
                        enabled = selectedIndex >= 0
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = tx("توقف"))
                    }
                }

                if (songs.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                importPlaylistPicker.launch(
                                    arrayOf("audio/x-mpegurl", "audio/mpegurl", "application/vnd.apple.mpegurl", "text/plain", "application/octet-stream")
                                )
                            }
                        ) {
                            Text(
                                when (uiLanguage) {
                                    "fa" -> "باز کردن M3U"
                                    "ru" -> "Открыть M3U"
                                    "ar" -> "فتح M3U"
                                    else -> "Open M3U"
                                }
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = { exportPlaylistPicker.launch("Nova-AI-playlist.m3u") }
                        ) {
                            Text(
                                when (uiLanguage) {
                                    "fa" -> "ذخیره M3U"
                                    "ru" -> "Сохранить M3U"
                                    "ar" -> "حفظ M3U"
                                    else -> "Save M3U"
                                }
                            )
                        }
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
                        when (selectedLibraryCollection) {
                            "artists" -> if (uiLanguage == "fa") "هنرمندان" else "Artists"
                            "albums" -> if (uiLanguage == "fa") "آلبوم‌ها" else "Albums"
                            "liked" -> if (uiLanguage == "fa") "آهنگ‌های پسندیده" else "Liked tracks"
                            "folders" -> tx("پوشه‌ها")
                            "genres" -> tx("سبک‌های موسیقی")
                            else -> if (uiLanguage == "fa") "همه آهنگ‌ها" else "All tracks"
                        },
                        color = Mint,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().padding(top = 5.dp)
                    )

                    val artistGroups = libraryTracks.groupBy { track ->
                        artistOverrides[track.uri.toString()]
                            ?: ArtistNameResolver.resolve(track.artist, track.name, tx("هنرمند نامشخص"), uiLanguage)
                    }.toSortedMap()
                    val albumGroups = libraryTracks.filter { !it.album.isNullOrBlank() }.groupBy { it.album!!.trim() }.toSortedMap()
                    val folderGroups = libraryTracks.groupBy { it.folderPath.ifBlank { tx("پوشه اصلی") } }.toSortedMap()
                    val genreGroups = libraryTracks.filter { !it.genre.isNullOrBlank() }.groupBy { it.genre!!.trim() }.toSortedMap()

                    if (selectedLibraryCollection == "playlists") {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { playlistNameInput = ""; playlistError = null; showCreatePlaylistDialog = true }, modifier = Modifier.weight(1f)) { Text(tx("ساخت فهرست جدید")) }
                                OutlinedButton(
                                    onClick = {
                                        isPlaylistSelectionMode = true
                                        selectedPlaylistTrackUris = emptySet()
                                        selectedLibraryCollection = "tracks"
                                        selectedArtist = null; selectedAlbum = null; selectedFolder = null; selectedGenre = null
                                        searchQuery = ""
                                    },
                                    enabled = libraryTracks.isNotEmpty(),
                                    modifier = Modifier.weight(1f)
                                ) { Text(if (uiLanguage == "fa") "انتخاب آهنگ‌ها" else "Choose tracks") }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { exportPlaylistPicker.launch("Nova-AI.m3u") }, enabled = songs.isNotEmpty(), modifier = Modifier.weight(1f)) { Text(tx("خروجی M3U")) }
                                OutlinedButton(onClick = { importPlaylistPicker.launch(arrayOf("audio/x-mpegurl", "audio/mpegurl", "application/octet-stream", "text/plain")) }, modifier = Modifier.weight(1f)) { Text(tx("واردکردن M3U")) }
                            }
                        }
                    }

                    if (selectedLibraryCollection == "folders") {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            FilterChip(selected = selectedFolder == null, onClick = { selectedFolder = null }, label = { Text(tx("همه پوشه‌ها")) })
                            folderGroups.forEach { (folder, tracks) ->
                                FilterChip(selected = selectedFolder == folder, onClick = { selectedFolder = if (selectedFolder == folder) null else folder }, label = { Text("$folder (" + tracks.size + ")") })
                            }
                        }
                    }
                    if (selectedLibraryCollection == "genres") {
                        if (genreGroups.isEmpty()) {
                            Text(
                                tx("برای نمایش سبک‌ها، فایل‌ها باید برچسب Genre داشته باشند."),
                                color = Color(0xFF9BA4BA),
                                fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                            )
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                FilterChip(selected = selectedGenre == null, onClick = { selectedGenre = null }, label = { Text(tx("همه سبک‌ها")) })
                                genreGroups.forEach { (genre, tracks) ->
                                    FilterChip(selected = selectedGenre == genre, onClick = { selectedGenre = if (selectedGenre == genre) null else genre }, label = { Text("$genre (" + tracks.size + ")") })
                                }
                            }
                        }
                    }

                    if (selectedLibraryCollection == "artists") {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            FilterChip(selected = selectedArtist == null, onClick = { selectedArtist = null }, label = { Text(tx("همه")) })
                            artistGroups.forEach { (artist, tracks) ->
                                FilterChip(
                                    selected = selectedArtist == artist,
                                    onClick = { selectedArtist = if (selectedArtist == artist) null else artist },
                                    label = { Text(artist + " (" + tracks.size + ")") }
                                )
                            }
                        }
                    }
                    if (selectedLibraryCollection == "albums") {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            FilterChip(selected = selectedAlbum == null, onClick = { selectedAlbum = null }, label = { Text(if (uiLanguage == "fa") "همه آلبوم‌ها" else "All albums") })
                            albumGroups.forEach { (album, tracks) ->
                                FilterChip(
                                    selected = selectedAlbum == album,
                                    onClick = { selectedAlbum = if (selectedAlbum == album) null else album },
                                    label = { Text(album + " (" + tracks.size + ")") }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text(tx("جست‌وجوی آهنگ، خواننده یا آلبوم")) },
                        label = { Text(tx("جست‌وجو در کتابخانه")) }
                    )

                    val visibleSongs = if (selectedLibraryCollection == "playlists") emptyList() else libraryTracks.withIndex().filter { indexedTrack ->
                        val track = indexedTrack.value
                        val resolvedArtist = artistOverrides[track.uri.toString()]
                            ?: ArtistNameResolver.resolve(track.artist, track.name, tx("هنرمند نامشخص"), uiLanguage)
                        (selectedArtist == null || resolvedArtist == selectedArtist) &&
                            (selectedAlbum == null || track.album?.trim() == selectedAlbum) &&
                            (selectedFolder == null || track.folderPath.ifBlank { tx("پوشه اصلی") } == selectedFolder) &&
                            (selectedGenre == null || track.genre?.trim() == selectedGenre) &&
                            (selectedLibraryCollection != "liked" || track.uri.toString() in likedSongs) &&
                            (track.name.contains(searchQuery, ignoreCase = true) ||
                             resolvedArtist.contains(searchQuery, ignoreCase = true) ||
                             track.album.orEmpty().contains(searchQuery, ignoreCase = true))
                    }

                    if (isPlaylistSelectionMode && selectedLibraryCollection != "playlists") {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF20263A)).padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(
                                if (uiLanguage == "fa") "${selectedPlaylistTrackUris.size} آهنگ انتخاب شده" else "${selectedPlaylistTrackUris.size} tracks selected",
                                color = Mint, fontWeight = FontWeight.SemiBold, fontSize = 12.sp
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = { selectedPlaylistTrackUris = selectedPlaylistTrackUris + visibleSongs.map { it.value.uri.toString() } },
                                    modifier = Modifier.weight(1f)
                                ) { Text(if (uiLanguage == "fa") "انتخاب همهٔ نتایج" else "Select visible") }
                                OutlinedButton(
                                    onClick = { selectedPlaylistTrackUris = emptySet() },
                                    modifier = Modifier.weight(1f)
                                ) { Text(if (uiLanguage == "fa") "پاک‌کردن انتخاب" else "Clear") }
                                Button(
                                    onClick = { playlistNameInput = ""; playlistError = null; showCreatePlaylistDialog = true },
                                    enabled = selectedPlaylistTrackUris.isNotEmpty(),
                                    modifier = Modifier.weight(1f)
                                ) { Text(if (uiLanguage == "fa") "ساخت فهرست" else "Create") }
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (selectedLibraryCollection == "playlists") {
                            itemsIndexed(savedPlaylists) { playlistIndex, playlist ->
                                val availableTracks = playlist.trackUris.mapNotNull { uri -> libraryTracks.firstOrNull { it.uri.toString() == uri } }
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(playlist.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${availableTracks.size} / ${playlist.trackUris.size}  •  ${tx("آهنگ")}", color = Color(0xFF9BA4BA), fontSize = 11.sp)
                                    }
                                    TextButton(enabled = availableTracks.isNotEmpty(), onClick = {
                                        songs = availableTracks
                                        selectedIndex = 0
                                        selectedName = availableTracks.first().title?.takeIf(String::isNotBlank) ?: availableTracks.first().name
                                        player.setMediaItems(mediaItemsFor(availableTracks)); player.prepare(); player.play()
                                    }) { Text(tx("پخش")) }
                                    TextButton(onClick = { renamePlaylistIndex = playlistIndex; playlistNameInput = playlist.name; playlistError = null; showRenamePlaylistDialog = true }) { Text(tx("تغییر نام")) }
                                    TextButton(onClick = { persistSavedPlaylists(savedPlaylists.filterIndexed { index, _ -> index != playlistIndex }) }) { Text(tx("حذف"), color = Color(0xFFFF8B8B)) }
                                }
                            }
                            if (savedPlaylists.isEmpty()) item {
                                Text(tx("هنوز فهرست پخشی نساخته‌ای. از «ساخت فهرست جدید» شروع کن."), color = Color(0xFF9BA4BA), fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(16.dp))
                            }
                        } else {
                        itemsIndexed(visibleSongs) { _, indexedSong ->
                            val index = indexedSong.index
                            val song = indexedSong.value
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
                                        if (isPlaylistSelectionMode) {
                                            val uri = song.uri.toString()
                                            selectedPlaylistTrackUris = if (uri in selectedPlaylistTrackUris) selectedPlaylistTrackUris - uri else selectedPlaylistTrackUris + uri
                                        } else {
                                            songs = libraryTracks
                                            selectedIndex = index
                                            selectedName = song.title?.takeIf(String::isNotBlank) ?: song.name
                                            player.setMediaItems(mediaItemsFor(libraryTracks), index, 0L)
                                            player.prepare()
                                            player.play()
                                        }
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isPlaylistSelectionMode) {
                                    Checkbox(
                                        checked = song.uri.toString() in selectedPlaylistTrackUris,
                                        onCheckedChange = { checked ->
                                            val uri = song.uri.toString()
                                            selectedPlaylistTrackUris = if (checked) selectedPlaylistTrackUris + uri else selectedPlaylistTrackUris - uri
                                        },
                                        colors = CheckboxDefaults.colors(checkedColor = Mint)
                                    )
                                } else {
                                    Text(
                                        if (index == selectedIndex) "♫" else "♪",
                                        color = Mint,
                                        fontSize = 19.sp
                                    )
                                }

                                Spacer(Modifier.width(12.dp))

                                Column(Modifier.weight(1f)) {
                                    Text(
                                        song.title?.takeIf { it.isNotBlank() } ?: song.name,
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val subtitle = listOfNotNull(
                                        song.artist?.takeIf { it.isNotBlank() },
                                        song.album?.takeIf { it.isNotBlank() }
                                    ).joinToString(" • ")
                                    if (subtitle.isNotBlank()) {
                                        Text(
                                            subtitle,
                                            color = Color(0xFF9BA4BA),
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                if (index == selectedIndex) {
                                    Text(
                                        tx("در حال پخش"),
                                        color = Violet,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                        }
                    }
                }

                }

                if (selectedMainTab == "outputs") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1C2435)),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            if (uiLanguage == "fa") "مدیریت خروجی صدا" else "Audio output routing",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (uiLanguage == "fa") "گیرنده‌های شبکه و ارسال صدای پردازش‌شده را از این بخش کنترل کن." else "Discover network receivers and route processed audio from here.",
                            color = Color(0xFF9BA4BA),
                            fontSize = 11.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                color = Color(0xFF263D3A),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("DLNA", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                            Surface(
                                color = Color(0xFF292542),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Chromecast", color = Color(0xFFD4C8FF), fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        if (!dlnaSearching) {
                            dlnaSearching = true
                            dlnaStatus = tx("در حال جست‌وجوی گیرنده‌های شبکه...")
                            coroutineScope.launch {
                                runCatching { DlnaDiscovery.discover(context) }
                                    .onSuccess { found ->
                                        dlnaRenderers = found
                                        dlnaSelectedRenderer = null
                                        dlnaStatus = if (found.isEmpty()) tx("گیرنده DLNA پیدا نشد")
                                        else tx("${found.size} گیرنده پیدا شد")
                                    }
                                    .onFailure { error ->
                                        dlnaStatus = tx("خطای جست‌وجو: ${error.message}")
                                    }
                                dlnaSearching = false
                            }
                        }
                    },
                    enabled = !dlnaSearching,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (dlnaSearching) tx("در حال جست‌وجو...") else tx("جست‌وجوی گیرنده DLNA / سونی"))
                }
                Text(dlnaStatus, color = Mint, fontSize = 12.sp)
                dlnaRenderers.forEach { renderer ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Panel)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(renderer.friendlyName, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Sink formats: ${renderer.sinkProtocols.size}", color = Color(0xFF9BA4BA), fontSize = 11.sp)
                            Text(
                                if (dlnaSelectedRenderer?.location == renderer.location) tx("گیرندهٔ انتخاب‌شده") else tx("برای انتخاب گیرنده لمس کن"),
                                color = if (dlnaSelectedRenderer?.location == renderer.location) Mint else Color(0xFF9BA4BA),
                                fontSize = 10.sp
                            )
                            OutlinedButton(onClick = { dlnaSelectedRenderer = renderer }, modifier = Modifier.fillMaxWidth()) {
                                Text(tx("انتخاب این گیرنده"))
                            }
                            renderer.sinkProtocols.take(8).forEach { protocol ->
                                Text(protocol.contentFormat, color = Mint, fontSize = 10.sp)
                            }
                            if (renderer.sinkProtocols.isEmpty()) {
                                Text(tx("ConnectionManager / GetProtocolInfo در دسترس نبود یا Sink خالی بود."), color = Color(0xFFFFC078), fontSize = 10.sp)
                            }
                        }
                    }
                }

                if (dlnaSelectedRenderer != null) {
                    DlnaRoomCalibrationPanel(
                        renderer = dlnaSelectedRenderer!!,
                        dsp = dsp,
                        onApplied = {
                            selectedEqPreset = "custom"
                                    selectedCustomPresetName = ""
                                    dspPreferences.edit().remove("selected_custom_preset_name").apply()
                            eqSettings = dsp.bandSettings(selectedEqBand)
                        }
                    )
                    Text(
                        tx("در این مسیر، سیگنال پس از DSP به فرمت اعلام‌شده توسط گیرنده (WAV یا LPCM) تبدیل و روی شبکه فرستاده می‌شود. برای جلوگیری از صدای دوگانه، صدای محلی گوشی هنگام ارسال بی‌صدا می‌شود."),
                        color = Color(0xFF9BE3CE),
                        fontSize = 11.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        enabled = selectedIndex >= 0 && !dlnaStreaming && !dlnaPlaybackActive,
                        onClick = {
                            val renderer = dlnaSelectedRenderer
                            val track = songs.getOrNull(selectedIndex)
                            if (renderer != null && track != null) {
                                dlnaStreaming = true
                                val sessionId = advanceDlnaSession()
                                coroutineScope.launch {
                                    val streamFormat = selectDlnaStreamFormat(renderer.sinkProtocols)
                                    val streamMimeType = streamFormat?.mimeType.orEmpty()
                                    runCatching {
                                        check(streamFormat != null) {
                                            tx("گیرنده فرمت WAV یا LPCM شانزده‌بیتی ۴۸ کیلوهرتز استریو را اعلام نکرده است.")
                                        }
                                        dlnaHttpServer?.close()
                                        val isCurrentTrack = player.currentMediaItemIndex == selectedIndex
                                        val currentPosition = if (isCurrentTrack) {
                                            player.currentPosition.coerceAtLeast(0L)
                                        } else 0L
                                        val currentDuration = if (isCurrentTrack) player.duration else 0L
                                        // Stop the old decoder output before enabling the tap,
                                        // otherwise a few packets from the previous song can
                                        // enter the new song's WAV stream.
                                        player.pause()
                                        dlnaPcmTap.clearStream()
                                        pausedByZeroVolume = false
                                        dlnaPausedByZeroVolume = false
                                        volumeBeforeDlna = player.volume
                                        dlnaMuteApplied.set(true)
                                        player.volume = 0f
                                        dlnaPcmTap.streamingEnabled = true
                                        val startPosition = if (
                                            isCurrentTrack &&
                                            (currentDuration <= 0L || currentPosition < currentDuration)
                                        ) currentPosition else 0L
                                        // Live WAV length is finalized by decoder EOS, not estimated from track duration.
                                        val server = DlnaPerTrackPcmHttpServer(
                                            tap = dlnaPcmTap,
                                            onStreamCompleted = {
                                                coroutineScope.launch {
                                                    if (dlnaSessionGeneration != sessionId) return@launch
                                                    dlnaPcmTap.streamingEnabled = false
                                                    dlnaPcmTap.clearStream()
                                                    dlnaPlaybackActive = false
                                                    dlnaStreaming = false
                                                    dlnaHttpServer = null
                                                    dlnaCurrentTrackResource = null
                                                    dlnaCurrentTrackIndex = -1
                                                    player.volume = volumeBeforeDlna
                                                    dlnaMuteApplied.set(false)
                                                    dlnaStatus = tx("پخش صف در گیرنده به پایان رسید؛ صدای گوشی بازیابی شد")
                                                }
                                            },
                                            onStreamFailed = {
                                                // A disconnected renderer must not leave the phone muted.
                                                coroutineScope.launch {
                                                    if (dlnaSessionGeneration != sessionId) return@launch
                                                    dlnaPcmTap.streamingEnabled = false
                                                    dlnaPcmTap.clearStream()
                                                    dlnaPlaybackActive = false
                                                    dlnaStreaming = false
                                                    dlnaHttpServer = null
                                                    dlnaCurrentTrackResource = null
                                                    dlnaCurrentTrackIndex = -1
                                                    player.volume = volumeBeforeDlna
                                                    dlnaMuteApplied.set(false)
                                                    dlnaStatus = tx("ارتباط گیرنده قطع شد؛ پخش محلی بازیابی شد")
                                                    runCatching { runDlnaCommand(sessionId) { DlnaDiscovery.stop(renderer) } }
                                                }
                                            }
                                        )
                                        val mediaUrl = try {
                                            withContext(Dispatchers.IO) {
                                                server.start()
                                                val resource = server.reserveTrack(
                                                    generation = dlnaPcmTap.currentPacketGeneration(),
                                                    metadata = "",
                                                    mimeType = streamMimeType
                                                )
                                                check(server.activateTrack(resource.path)) {
                                                    "Could not activate initial DLNA track"
                                                }
                                                dlnaCurrentTrackResource = resource
                                                dlnaCurrentTrackIndex = selectedIndex
                                                server.mediaUrl(resource)
                                            }
                                        } catch (failure: Exception) {
                                            // withContext can report cancellation after start() has bound the socket.
                                            server.close()
                                            throw failure
                                        }
                                        if (dlnaSessionGeneration != sessionId) {
                                            server.close()
                                            error("DLNA session cancelled")
                                        }
                                        dlnaHttpServer = server
                                        player.seekTo(selectedIndex, startPosition)
                                        player.play()
                                        delay(700)
                                        check(dlnaSessionGeneration == sessionId) { "DLNA session cancelled" }
                                        val metadata = buildDlnaDidlMetadata(
                                            mediaUrl = mediaUrl,
                                            mimeType = streamMimeType,
                                            title = track.title?.takeIf(String::isNotBlank) ?: track.name,
                                            artist = track.artist,
                                            album = track.album
                                        )
                                        check(dlnaSessionGeneration == sessionId) {
                                            "DLNA session cancelled before renderer setup"
                                        }
                                        check(dlnaCommandController.start(
                                            sessionId,
                                            { service.dlnaSessionOwner.currentSessionId() },
                                            setUri = {
                                                check(dlnaSessionGeneration == sessionId) {
                                                    "DLNA session cancelled before renderer setup"
                                                }
                                                DlnaDiscovery.setAvTransportUri(renderer, mediaUrl, metadata)
                                            },
                                            play = {
                                                check(dlnaSessionGeneration == sessionId) {
                                                    "DLNA session cancelled before remote playback"
                                                }
                                                DlnaDiscovery.play(renderer)
                                            }
                                        )) { "DLNA session expired before transport command" }
                                    }.onSuccess {
                                        if (dlnaSessionGeneration == sessionId) {
                                            dlnaPlaybackActive = true
                                            dlnaPausedByZeroVolume = false
                                            dlnaStatus = tx("صدای پردازش‌شده با فرمت ${streamMimeType} برای ${renderer.friendlyName} ارسال شد؛ سازگاری واقعی باید روی گیرنده بررسی شود.")
                                        }
                                    }.onFailure { error ->
                                        if (dlnaSessionGeneration == sessionId) {
                                            dlnaPcmTap.streamingEnabled = false
                                            dlnaPcmTap.clearStream()
                                            dlnaHttpServer?.close()
                                            dlnaHttpServer = null
                                            dlnaCurrentTrackResource = null
                                            dlnaCurrentTrackIndex = -1
                                            player.volume = volumeBeforeDlna
                                            dlnaMuteApplied.set(false)
                                            dlnaStatus = tx("خطای پخش پردازش‌شده DLNA: ${error.message}")
                                        }
                                    }
                                    if (dlnaSessionGeneration == sessionId) {
                                        dlnaStreaming = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (dlnaStreaming) tx("در حال آماده‌سازی صدای پردازش‌شده...") else tx("ارسال صدای پردازش‌شده به گیرنده"))
                    }
                    if (dlnaPlaybackActive) {
                        OutlinedButton(
                            onClick = {
                                val renderer = dlnaSelectedRenderer
                                val shouldPause = !dlnaRemotePaused
                                dlnaRemotePaused = shouldPause
                                if (shouldPause) player.pause() else player.play()
                                val sessionId = dlnaSessionGeneration
                                coroutineScope.launch {
                                    renderer?.let {
                                        runCatching {
                                            if (shouldPause) {
                                                dlnaCommandController.pause(sessionId, { service.dlnaSessionOwner.currentSessionId() }) {
                                                    DlnaDiscovery.pause(it)
                                                }
                                            } else {
                                                dlnaCommandController.resume(sessionId, { service.dlnaSessionOwner.currentSessionId() }) {
                                                    DlnaDiscovery.play(it)
                                                }
                                            }
                                        }.onFailure { error ->
                                            if (dlnaSessionGeneration == sessionId) {
                                                dlnaStatus = tx("همگام‌سازی مکث/ادامه با گیرنده ناموفق بود: ${error.message}")
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (dlnaRemotePaused) tx("ادامهٔ پخش روی گیرنده") else tx("مکث پخش روی گیرنده"))
                        }
                        OutlinedButton(
                            onClick = {
                                val renderer = dlnaSelectedRenderer
                                // Invalidate callbacks before restoring local audio.
                                advanceDlnaSession()
                                val stoppedSessionId = dlnaSessionGeneration
                                // Restore local audio immediately; SOAP Stop is best-effort.
                                dlnaPlaybackActive = false
                                dlnaRemotePaused = false
                                dlnaPcmTap.streamingEnabled = false
                                dlnaPcmTap.clearStream()
                                dlnaHttpServer?.close()
                                dlnaHttpServer = null
                                player.volume = volumeBeforeDlna
                                dlnaMuteApplied.set(false)
                                dlnaStatus = tx("ارسال DLNA متوقف شد")
                                coroutineScope.launch {
                                    renderer?.let {
                                        runCatching { dlnaCommandController.stop(stoppedSessionId, { service.dlnaSessionOwner.currentSessionId() }) { DlnaDiscovery.stop(it) } }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(tx("توقف ارسال به گیرنده و بازگشت صدا به گوشی")) }
                    }
                }

                }

                if (selectedMainTab == "equalizer") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1C2435)),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (uiLanguage == "fa") "استودیوی تنظیم صدا" else "Sound shaping studio",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (uiLanguage == "fa") "۶۴ باند پارامتریک، پیش‌تنظیم‌ها و پردازش‌های پویا در یک فضای اختصاصی." else "64-band parametric EQ, presets and dynamics in one dedicated workspace.",
                            color = Color(0xFF9BA4BA),
                            fontSize = 11.sp
                        )
                    }
                }
                OutlinedButton(
                    onClick = { showEqualizer = !showEqualizer },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.GraphicEq, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (showEqualizer) tx("بستن پنل DSP") else tx("پنل DSP • پردازش صدا"))
                }

                if (helpTopic != null) {
                    val topic = helpTopic!!
                    val help = when (topic) {
                        "DSP" -> tx("DSP روشن، پردازش‌هایی مثل اکولایزر را روی صدای خروجی اعمال می‌کند. خاموش‌کردن آن پردازش را کنار می‌گذارد، اما پخش و اتصال را متوقف نمی‌کند.")
                        "Preamp" -> tx("Preamp سطح صدا را پیش از اکولایزر تنظیم می‌کند. وقتی باندها را تقویت می‌کنی، مقدار منفی فضای امن (Headroom) می‌سازد تا احتمال اعوجاج دیجیتال کمتر شود.")
                        "Frequency" -> tx("فرکانس مرکزی مشخص می‌کند کدام بخش صدا تغییر کند: پایین‌ها بیشتر با بیس، میانه‌ها با بدنهٔ ساز و صدای خواننده، و بالاها با درخشندگی مرتبط‌اند.")
                        "Gain" -> tx("Gain میزان تقویت یا تضعیف همان محدوده است. مثبت یعنی آن بخش بلندتر و منفی یعنی آرام‌تر. با تغییرهای کوچک شروع کن.")
                        "Q" -> tx("Q پهنای محدودهٔ تحت تأثیر را تعیین می‌کند. Q پایین‌تر محدودهٔ پهن‌تر و Q بالاتر تغییر باریک‌تر و متمرکزتری ایجاد می‌کند.")
                        "Presets" -> tx("پیش‌تنظیم‌ها منحنی‌های آماده و نقطهٔ شروع‌اند، نه نسخهٔ قطعی برای همهٔ هدفون‌ها. با Flat مقایسه کن و بر اساس گوش خودت انتخاب کن.")
                        else -> tx("Smart Tune در این نسخه بر اساس هدفی که انتخاب می‌کنی یک منحنی محلی پیشنهاد می‌دهد. صدای هدفون یا اتاق را اندازه‌گیری نمی‌کند و فایل موسیقی را به اینترنت نمی‌فرستد.")
                    }
                    AlertDialog(
                        onDismissRequest = { helpTopic = null },
                        title = { Text(tx("راهنمای $topic")) },
                        text = { Text(help) },
                        confirmButton = { TextButton(onClick = { helpTopic = null }) { Text(tx("متوجه شدم")) } }
                    )
                }
                if (pendingSmartPreset != null) {
                    val candidate = pendingSmartPreset!!
                    AlertDialog(
                        onDismissRequest = { pendingSmartPreset = null },
                        title = { Text(tx("پیشنهاد Smart Tune")) },
                        text = { Text(if (uiLanguage == "fa") "پیشنهاد: ${candidate.title}\n\n${candidate.description}\n\nاین پیشنهاد فقط اکولایزر را تغییر می‌دهد و Preamp را برای ایجاد فضای امن تنظیم می‌کند. مسیر خروجی، بلوتوث و DLNA دست‌نخورده می‌مانند. این تنظیم، اندازه‌گیری اختصاصی هدفون نیست." else tx("پیشنهاد Smart Tune") + ": ${presetTitle(candidate.id, candidate.title)}\n\n${tx(candidate.description)}\n\n" + when (uiLanguage) { "ru" -> "Меняется только эквалайзер и предусиление для запаса по уровню. Маршрутизация, Bluetooth и DLNA не меняются. Это не измерение наушников."; "ar" -> "يتم تغيير المعادل ومستوى Preamp فقط لإنشاء هامش صوتي. لا يتغير مسار الإخراج أو Bluetooth أو DLNA. هذا ليس قياسًا للسماعات."; else -> "This changes only the EQ and adjusts the preamp to create headroom. Output routing, Bluetooth and DLNA remain unchanged. This is not a headphone measurement." }) },
                        confirmButton = {
                            TextButton(onClick = {
                                preampDb = BuiltInEqPresets.applyWithHeadroom(candidate, dsp)
                                selectedEqBand = 0
                                eqSettings = dsp.bandSettings(0)
                                selectedEqPreset = candidate.id
                                pendingSmartPreset = null
                            }) { Text(tx("اعمال پیشنهاد")) }
                        },
                        dismissButton = { TextButton(onClick = { pendingSmartPreset = null }) { Text(tx("لغو")) } }
                    )
                }



                if (showEqualizer) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Panel)
                    ) {
                        Column(
                            Modifier.padding(16.dp).heightIn(max = 680.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(tx("DSP و اکولایزر پارامتریک ۶۴ بانده"), fontWeight = FontWeight.Bold)
                                    Text(tx("کنترل مستقیم هر پارامتر، با اسلایدر و ورود عددی دقیق"), color = Color(0xFF9BA4BA), fontSize = 10.sp)
                                }
                                Switch(
                                    checked = eqEnabled,
                                    onCheckedChange = { enabled ->
                                        dsp.enabled = enabled
                                        eqEnabled = enabled
                                    }
                                )
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(if (uiLanguage == "fa") "ReplayGain آلبوم" else "Album ReplayGain", fontWeight = FontWeight.SemiBold)
                                    Text(if (uiLanguage == "fa") "برای یکدست‌شدن بلندی آهنگ‌های هر آلبوم؛ در حالت خاموش، ReplayGain هر آهنگ استفاده می‌شود." else "Use album-wide loudness; when off, use each track’s ReplayGain.", color = Color(0xFF9BA4BA), fontSize = 10.sp)
                                }
                                Switch(
                                    checked = replayGainUseAlbum,
                                    onCheckedChange = { enabled ->
                                        replayGainUseAlbum = enabled
                                        dspPreferences.edit().putBoolean("replaygain_use_album", enabled).apply()
                                        val currentItem = player.currentMediaItem
                                        service.dsp.setReplayGainGain(
                                            ReplayGainMetadata.fromMediaId(currentItem?.mediaId).linearGain(useAlbumGain = enabled)
                                        )
                                    }
                                )
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(tx("پیش‌تنظیم اکولایزر"), fontWeight = FontWeight.SemiBold)
                                TextButton(onClick = { helpTopic = "Presets" }) { Text(tx("راهنما ⓘ")) }
                            }
                            Box {
                                OutlinedButton(onClick = { presetMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text("${BuiltInEqPresets.find(selectedEqPreset)?.let { presetTitle(it.id, it.title) } ?: selectedCustomPresetName.takeIf { selectedEqPreset == "custom" && it.isNotBlank() } ?: customPresetTitle()}  ▾")
                                }
                                DropdownMenu(expanded = presetMenuExpanded, onDismissRequest = { presetMenuExpanded = false }) {
                                    BuiltInEqPresets.all.forEach { preset ->
                                        DropdownMenuItem(
                                            text = { Column { Text(presetTitle(preset.id, preset.title), fontWeight = FontWeight.SemiBold); Text(tx(preset.description), fontSize = 10.sp, color = Color(0xFF9BA4BA)) } },
                                            onClick = {
                                                preampDb = BuiltInEqPresets.applyWithHeadroom(preset, dsp)
                                                selectedEqPreset = preset.id
                                                selectedCustomPresetName = ""
                                                dspPreferences.edit().remove("selected_custom_preset_name").apply()
                                                eqSettings = dsp.bandSettings(selectedEqBand)
                                                presetMenuExpanded = false
                                            }
                                        )
                                    }
                                    if (customEqPresets.isNotEmpty()) {
                                        Divider()
                                        customEqPresets.forEach { preset ->
                                            DropdownMenuItem(
                                                text = { Text("★ ${preset.name}", fontWeight = FontWeight.SemiBold) },
                                                onClick = {
                                                    dsp.setBands(preset.bands)
                                                    val safePreamp = (-dsp.estimateMaximumEqBoostDb()).coerceIn(-18f, 0f)
                                                    preampDb = safePreamp
                                                    dsp.updatePreampDb(safePreamp)
                                                    selectedEqPreset = "custom"
                                                    selectedCustomPresetName = preset.name
                                                    dspPreferences.edit().putString("selected_custom_preset_name", preset.name).apply()
                                                    eqSettings = dsp.bandSettings(selectedEqBand)
                                                    presetMenuExpanded = false
                                                },
                                                trailingIcon = {
                                                    TextButton(onClick = {
                                                        val updated = customEqPresets.filterNot { it.name == preset.name }
                                                        customEqPresets = updated
                                                        customPresetPreferences.edit()
                                                            .putStringSet("presets", updated.map(CustomEqPresetCodec::encode).toSet())
                                                            .apply()
                                                        if (selectedCustomPresetName == preset.name) {
                                                            selectedCustomPresetName = ""
                                    dspPreferences.edit().remove("selected_custom_preset_name").apply()
                                                            dspPreferences.edit().remove("selected_custom_preset_name").apply()
                                                        }
                                                    }) { Text("×") }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    customPresetName = ""
                                    customPresetError = null
                                    showSaveCustomPresetDialog = true
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (uiLanguage == "fa") "ذخیره منحنی فعلی به‌عنوان پیش‌تنظیم شخصی" else "Save current EQ as a custom preset")
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                    OutlinedButton(onClick = { smartMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("✦ Smart Tune") }
                                    DropdownMenu(expanded = smartMenuExpanded, onDismissRequest = { smartMenuExpanded = false }) {
                                        listOf(
                                            tx("متعادل") to "flat",
                                            tx("بیس قوی‌تر") to "bass_boost",
                                            tx("صدای خواننده واضح‌تر") to "vocal",
                                            tx("جزئیات و وضوح بیشتر") to "treble_clarity",
                                            tx("صدای نرم‌تر و کم‌تیزتر") to "soft",
                                            tx("راک") to "rock",
                                            tx("جاز") to "jazz",
                                            tx("کلاسیک") to "classical"
                                        ).forEach { (goal, presetId) ->
                                            DropdownMenuItem(text = { Text(goal) }, onClick = {
                                                pendingSmartPreset = BuiltInEqPresets.find(presetId)
                                                smartMenuExpanded = false
                                            })
                                        }
                                    }
                                }
                                TextButton(onClick = { helpTopic = "Smart Tune" }) { Text(tx("AI؟ ⓘ")) }
                            }
                            Text(tx("Smart Tune محلی است: بر اساس سلیقه‌ات منحنی پیشنهاد می‌دهد؛ صدای هدفون را اندازه‌گیری نمی‌کند."), color = Color(0xFF9BA4BA), fontSize = 10.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tx("پردازش DSP"), fontWeight = FontWeight.SemiBold)
                                TextButton(onClick = { helpTopic = "DSP" }) { Text(tx("این گزینه چه می‌کند؟ ⓘ")) }
                            }
                            DspParameterControl(
                                title = "Preamp / Headroom",
                                value = preampDb,
                                valueRange = -18f..6f,
                                unit = "dB",
                                decimals = 1,
                                enabled = eqEnabled,
                                onValueChange = { value ->
                                    preampDb = value
                                    dsp.updatePreampDb(value)
                                }
                            )
                            Text(tx("برای جلوگیری از کلیپ‌شدن هنگام تقویت باندها، Preamp را منفی کن."), color = Color(0xFF9BA4BA), fontSize = 10.sp)

                            Divider(color = Color(0xFF343241))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text(tx("کمپرسور (Compressor)"), fontWeight = FontWeight.SemiBold)
                                    Text(tx("اختلاف بلندی بخش‌های آرام و بلند را کمتر می‌کند؛ برای موسیقی همیشه لازم نیست."), color = Color(0xFF9BA4BA), fontSize = 10.sp)
                                }
                                Switch(checked = compressorEnabled, onCheckedChange = {
                                    compressorEnabled = it
                                    dsp.updateCompressor(compressorThresholdDb, compressorRatio, it)
                                })
                            }
                            DspParameterControl(
                                title = tx("آستانه کمپرسور"),
                                value = compressorThresholdDb,
                                valueRange = -36f..0f,
                                unit = "dB",
                                decimals = 1,
                                enabled = eqEnabled && compressorEnabled,
                                onValueChange = {
                                    compressorThresholdDb = it
                                    dsp.updateCompressor(it, compressorRatio, compressorEnabled)
                                }
                            )
                            DspParameterControl(
                                title = tx("نسبت فشرده‌سازی"),
                                value = compressorRatio,
                                valueRange = 1f..10f,
                                unit = ":1",
                                decimals = 1,
                                enabled = eqEnabled && compressorEnabled,
                                onValueChange = {
                                    compressorRatio = it
                                    dsp.updateCompressor(compressorThresholdDb, it, compressorEnabled)
                                }
                            )
                            Text(tx("نسبت ۲:۱ یعنی هر ۲ دسی‌بل افزایش ورودی بالاتر از آستانه، تقریباً ۱ دسی‌بل افزایش خروجی می‌شود. فشرده‌سازی زیاد می‌تواند پویایی موسیقی را کم کند."), color = Color(0xFF9BA4BA), fontSize = 10.sp)

                            Divider(color = Color(0xFF343241))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text(tx("محدودکنندهٔ قله (Peak Limiter)"), fontWeight = FontWeight.SemiBold)
                                    Text(tx("قله‌های نمونه را به سقف تعیین‌شده محدود می‌کند تا احتمال کلیپ دیجیتال کمتر شود."), color = Color(0xFF9BA4BA), fontSize = 10.sp)
                                }
                                Switch(checked = limiterEnabled, onCheckedChange = {
                                    limiterEnabled = it
                                    dsp.updateLimiter(limiterCeilingDb, it)
                                })
                            }
                            DspParameterControl(
                                title = tx("سقف خروجی"),
                                value = limiterCeilingDb,
                                valueRange = -6f..0f,
                                unit = "dBFS",
                                decimals = 1,
                                enabled = eqEnabled && limiterEnabled,
                                onValueChange = {
                                    limiterCeilingDb = it
                                    dsp.updateLimiter(it, limiterEnabled)
                                }
                            )
                            Text(tx("این نسخه محدودکنندهٔ قلهٔ نمونه‌ای دارد، نه True-Peak با oversampling و look-ahead. برای خروجی کاملاً بیت‌پرفکت باید پردازش‌ها خاموش باشند."), color = Color(0xFFFFC77A), fontSize = 10.sp)

                            Text(tx("انتخاب باند: ") + (selectedEqBand + 1) + tx(" از ۶۴"), color = Mint, fontSize = 12.sp)
                            Slider(
                                value = selectedEqBand.toFloat(),
                                onValueChange = { value ->
                                    selectedEqBand = value.toInt().coerceIn(0, 63)
                                    eqSettings = dsp.bandSettings(selectedEqBand)
                                },
                                valueRange = 0f..63f,
                                steps = 62
                            )
                            val updateEqFrequency: (Float) -> Unit = { frequency ->
                                val safeFrequency = frequency.coerceIn(20f, 20000f)
                                eqSettings = eqSettings.copy(frequencyHz = safeFrequency)
                                selectedEqPreset = "custom"
                                    selectedCustomPresetName = ""
                                    dspPreferences.edit().remove("selected_custom_preset_name").apply()
                                dsp.setBand(selectedEqBand, safeFrequency, eqSettings.gainDb, eqSettings.q)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tx("فرکانس مرکزی"), fontWeight = FontWeight.SemiBold)
                                TextButton(onClick = { helpTopic = "Frequency" }) { Text("ⓘ") }
                            }
                            DspParameterControl(
                                title = tx("فرکانس مرکزی"),
                                value = eqSettings.frequencyHz,
                                valueRange = 20f..20000f,
                                unit = "Hz",
                                decimals = 1,
                                enabled = eqEnabled,
                                sliderValue = frequencyToSlider(eqSettings.frequencyHz),
                                onSliderValue = { normalized -> updateEqFrequency(sliderToFrequency(normalized)) },
                                onValueChange = { updateEqFrequency(it) }
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tx("Gain / بهره"), fontWeight = FontWeight.SemiBold)
                                TextButton(onClick = { helpTopic = "Gain" }) { Text("ⓘ") }
                            }
                            DspParameterControl(
                                title = tx("Gain / بهره"),
                                value = eqSettings.gainDb,
                                valueRange = -12f..12f,
                                unit = "dB",
                                decimals = 1,
                                enabled = eqEnabled,
                                onValueChange = { value ->
                                    eqSettings = eqSettings.copy(gainDb = value)
                                    selectedEqPreset = "custom"
                                    selectedCustomPresetName = ""
                                    dspPreferences.edit().remove("selected_custom_preset_name").apply()
                                    dsp.setBand(selectedEqBand, eqSettings.frequencyHz, value, eqSettings.q)
                                }
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tx("Q / پهنای باند"), fontWeight = FontWeight.SemiBold)
                                TextButton(onClick = { helpTopic = "Q" }) { Text("ⓘ") }
                            }
                            DspParameterControl(
                                title = tx("Q / پهنای باند"),
                                value = eqSettings.q,
                                valueRange = 0.1f..10f,
                                unit = "",
                                decimals = 2,
                                enabled = eqEnabled,
                                onValueChange = { value ->
                                    eqSettings = eqSettings.copy(q = value)
                                    selectedEqPreset = "custom"
                                    selectedCustomPresetName = ""
                                    dspPreferences.edit().remove("selected_custom_preset_name").apply()
                                    dsp.setBand(selectedEqBand, eqSettings.frequencyHz, eqSettings.gainDb, value)
                                }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    for (i in 0 until dsp.bandCount) {
                                        val band = dsp.bandSettings(i)
                                        dsp.setBand(i, band.frequencyHz, 0f, band.q)
                                    }
                                    eqSettings = dsp.bandSettings(selectedEqBand)
                                    selectedEqPreset = "custom"
                                    selectedCustomPresetName = ""
                                    dspPreferences.edit().remove("selected_custom_preset_name").apply()
                                }) { Text(tx("صفر کردن بهره همه باندها")) }
                                OutlinedButton(onClick = {
                                    val band = dsp.bandSettings(selectedEqBand)
                                    dsp.setBand(selectedEqBand, band.frequencyHz, 0f, 1f)
                                    eqSettings = dsp.bandSettings(selectedEqBand)
                                    selectedEqPreset = "custom"
                                    selectedCustomPresetName = ""
                                    dspPreferences.edit().remove("selected_custom_preset_name").apply()
                                }) { Text(tx("بازنشانی باند")) }
                            }
                            Text(
                                tx("فرکانس، بهره و Q برای هر باند مستقل است. پردازش روی صدای PCM انجام می‌شود."),
                                color = Color(0xFF9BA4BA),
                                fontSize = 10.sp
                            )
                        }
                    }
                }

                }

                if (showSaveCustomPresetDialog) {
                    AlertDialog(
                        onDismissRequest = { showSaveCustomPresetDialog = false },
                        title = { Text(if (uiLanguage == "fa") "ذخیره پیش‌تنظیم شخصی" else "Save custom preset") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    if (uiLanguage == "fa") "نامی برای منحنی فعلی ۶۴ بانده انتخاب کن. فرکانس، Gain و Q همهٔ باندها ذخیره می‌شوند."
                                    else "Name this 64-band curve. Frequency, gain and Q for every band will be saved."
                                )
                                OutlinedTextField(
                                    value = customPresetName,
                                    onValueChange = { customPresetName = it.take(60); customPresetError = null },
                                    singleLine = true,
                                    label = { Text(if (uiLanguage == "fa") "نام پیش‌تنظیم" else "Preset name") },
                                    isError = customPresetError != null
                                )
                                if (customPresetError != null) {
                                    Text(customPresetError!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                val name = customPresetName.trim()
                                if (!CustomEqPresetCodec.isValidName(name)) {
                                    customPresetError = if (uiLanguage == "fa") "نام باید بین ۱ تا ۴۰ نویسه باشد." else "Name must contain 1 to 40 characters."
                                } else {
                                    val preset = CustomEqPreset(
                                        name,
                                        (0 until dsp.bandCount).map(dsp::bandSettings)
                                    )
                                    val updated = (customEqPresets.filterNot { it.name.equals(name, ignoreCase = true) } + preset)
                                        .sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
                                    customPresetPreferences.edit()
                                        .putStringSet("presets", updated.map(CustomEqPresetCodec::encode).toSet())
                                        .apply()
                                    customEqPresets = updated
                                    selectedEqPreset = "custom"
                                    selectedCustomPresetName = name
                                    dspPreferences.edit().putString("selected_custom_preset_name", name).apply()
                                    showSaveCustomPresetDialog = false
                                }
                            }) { Text(if (uiLanguage == "fa") "ذخیره" else "Save") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showSaveCustomPresetDialog = false }) {
                                Text(if (uiLanguage == "fa") "انصراف" else "Cancel")
                            }
                        }
                    )
                }
                if (showSpecialProfiles) {
                    AlertDialog(
                        onDismissRequest = { showSpecialProfiles = false },
                        title = { Text(if (uiLanguage == "fa") "بخش ویژه هوشمند" else "Special Intelligence") },
                        text = {
                            Column(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                Text(
                                    if (uiLanguage == "fa")
                                        "دستیار و یادگیری سلیقه کاملاً روی گوشی اجرا می‌شوند. صدا و تاریخچه به سرور فرستاده نمی‌شود."
                                    else "Assistant and taste learning run locally. Audio and listening history are not uploaded.",
                                    color = Color(0xFF9BA4BA), fontSize = 11.sp
                                )
                                Text(if (uiLanguage == "fa") "دستیار صوتی و متنی" else "Voice and text assistant", fontWeight = FontWeight.SemiBold)
                                OutlinedTextField(
                                    value = assistantCommandText,
                                    onValueChange = { assistantCommandText = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    label = { Text(if (uiLanguage == "fa") "مثلاً آهنگ بعدی یا جستجو ابی" else "e.g. next or search Ebi") }
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            voiceInputTarget = "command"
                                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, uiLanguage)
                                                .putExtra(RecognizerIntent.EXTRA_PROMPT, if (uiLanguage == "fa") "فرمانت را بگو" else "Speak a command")
                                            runCatching { voiceInputLauncher.launch(intent) }
                                                .onFailure { assistantMessage = if (uiLanguage == "fa") "سرویس تشخیص گفتار در دسترس نیست؛ فرمان را تایپ کن." else "Speech recognition is unavailable; type the command." }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text(if (uiLanguage == "fa") "🎙 گفتن فرمان" else "🎙 Speak") }
                                    Button(
                                        onClick = {
                                            when (val command = OfflineAssistantParser.parse(assistantCommandText)) {
                                                OfflineAssistantCommand.Play -> { player.play(); assistantMessage = if (uiLanguage == "fa") "پخش ادامه یافت" else "Playback resumed" }
                                                OfflineAssistantCommand.Pause -> { player.pause(); assistantMessage = if (uiLanguage == "fa") "پخش مکث شد" else "Playback paused" }
                                                OfflineAssistantCommand.Stop -> { player.stop(); assistantMessage = if (uiLanguage == "fa") "پخش متوقف شد" else "Playback stopped" }
                                                OfflineAssistantCommand.Next -> { recordArtistEvent(songs.getOrNull(selectedIndex), ListeningEvent.SKIPPED); player.seekToNextMediaItem(); assistantMessage = if (uiLanguage == "fa") "آهنگ بعدی" else "Next track" }
                                                OfflineAssistantCommand.Previous -> { recordArtistEvent(songs.getOrNull(selectedIndex), ListeningEvent.SKIPPED); player.seekToPreviousMediaItem(); assistantMessage = if (uiLanguage == "fa") "آهنگ قبلی" else "Previous track" }
                                                OfflineAssistantCommand.LikeCurrent -> {
                                                    val uri = songs.getOrNull(selectedIndex)?.uri?.toString()
                                                    if (uri == null) assistantMessage = if (uiLanguage == "fa") "آهنگی انتخاب نشده" else "No track selected"
                                                    else if (uri !in likedSongs) {
                                                        likedSongs = likedSongs + uri
                                                        likesPreferences.edit().putStringSet("liked_uris", likedSongs).apply()
                                                        recordArtistEvent(songs.getOrNull(selectedIndex), ListeningEvent.LIKED)
                                                        assistantMessage = if (uiLanguage == "fa") "به علاقه‌مندی‌ها اضافه شد" else "Added to likes"
                                                    } else assistantMessage = if (uiLanguage == "fa") "این آهنگ قبلاً پسندیده شده" else "Already liked"
                                                }
                                                OfflineAssistantCommand.OpenSpecial -> assistantMessage = if (uiLanguage == "fa") "همین حالا در بخش ویژه هستی" else "You are already in Special"
                                                is OfflineAssistantCommand.Search -> {
                                                    searchQuery = command.query
                                                    assistantMessage = if (uiLanguage == "fa") "جست‌وجو: ${command.query}" else "Search: ${command.query}"
                                                }
                                                is OfflineAssistantCommand.Unknown -> assistantMessage = if (uiLanguage == "fa") "این فرمان هنوز پشتیبانی نمی‌شود؛ می‌توانی آهنگ بعدی، قبلی، پخش، مکث یا جست‌وجو را بگویی." else "That command is not supported yet. Try play, pause, next, previous, or search."
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text(if (uiLanguage == "fa") "اجرا" else "Run") }
                                }
                                if (assistantMessage.isNotBlank()) Text(assistantMessage, color = Mint, fontSize = 11.sp)

                                Divider()
                                Text(if (uiLanguage == "fa") "یادگیری سلیقه شنیداری" else "Listening taste", fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (uiLanguage == "fa") "با انتخاب‌های زیر به پلیر یاد بده چه صدایی را بیشتر می‌پسندی:"
                                    else "Teach the player which tonal balance you prefer:",
                                    color = Color(0xFF9BA4BA), fontSize = 10.sp
                                )
                                val feedbackButtons = listOf(
                                    ToneFeedback.MORE_BASS to if (uiLanguage == "fa") "بیس بیشتر" else "More bass",
                                    ToneFeedback.LESS_BASS to if (uiLanguage == "fa") "بیس کمتر" else "Less bass",
                                    ToneFeedback.CLEARER_VOCALS to if (uiLanguage == "fa") "وکال واضح‌تر" else "Clearer vocals",
                                    ToneFeedback.MORE_DETAIL to if (uiLanguage == "fa") "جزئیات بیشتر" else "More detail",
                                    ToneFeedback.WARMER to if (uiLanguage == "fa") "صدای گرم‌تر" else "Warmer",
                                    ToneFeedback.LESS_TREBLE to if (uiLanguage == "fa") "تریبل نرم‌تر" else "Softer treble"
                                )
                                feedbackButtons.chunked(2).forEach { pair ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        pair.forEach { (feedback, label) ->
                                            OutlinedButton(
                                                onClick = { updateTasteProfile { it.feedback(feedback) } },
                                                modifier = Modifier.weight(1f)
                                            ) { Text(label, fontSize = 10.sp) }
                                        }
                                    }
                                }
                                Text(
                                    if (uiLanguage == "fa")
                                        "خواننده‌های محبوب بر اساس پخش، کامل‌شنیدن و لایک: " +
                                            (tasteProfile.favoriteArtists(5).joinToString { "${it.artist} (${it.plays})" }.ifBlank { "هنوز داده‌ای ثبت نشده" })
                                    else
                                        "Favorite artists: " + tasteProfile.favoriteArtists(5).joinToString { "${it.artist} (${it.plays})" }.ifBlank { "No listening data yet" },
                                    color = Color(0xFFB9C1D3), fontSize = 10.sp
                                )

                                Divider()
                                Text(if (uiLanguage == "fa") "پروفایل شخصی خواننده" else "Personal artist profile", fontWeight = FontWeight.SemiBold)
                                OutlinedTextField(
                                    value = artistNameInput,
                                    onValueChange = { artistNameInput = it.take(40) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    label = { Text(if (uiLanguage == "fa") "نام خواننده را بنویس یا بگو" else "Type or speak an artist name") }
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            voiceInputTarget = "artist"
                                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, uiLanguage)
                                                .putExtra(RecognizerIntent.EXTRA_PROMPT, if (uiLanguage == "fa") "نام خواننده را بگو" else "Speak an artist name")
                                            runCatching { voiceInputLauncher.launch(intent) }
                                                .onFailure { assistantMessage = if (uiLanguage == "fa") "تشخیص گفتار در دسترس نیست؛ نام را تایپ کن." else "Speech recognition unavailable; type the name." }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text(if (uiLanguage == "fa") "🎙 نام خواننده" else "🎙 Artist name") }
                                    Button(
                                        onClick = {
                                            val name = artistNameInput.trim()
                                            if (!CustomEqPresetCodec.isValidName(name)) {
                                                assistantMessage = if (uiLanguage == "fa") "نام خواننده باید بین ۱ تا ۴۰ نویسه باشد." else "Artist name must be 1 to 40 characters."
                                            } else {
                                                val frequencies = (0 until dsp.bandCount).map { dsp.bandSettings(it).frequencyHz }
                                                val profile = PersonalArtistEqGenerator.generate(name, frequencies, tasteProfile.tone)
                                                val updated = (personalArtistProfiles.filterNot { it.name.equals(name, true) } + profile)
                                                    .sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
                                                personalArtistPreferences.edit()
                                                    .putStringSet("profiles", updated.map(CustomEqPresetCodec::encode).toSet())
                                                    .apply()
                                                personalArtistProfiles = updated
                                                dsp.setBands(profile.bands)
                                                val safePreamp = (-dsp.estimateMaximumEqBoostDb()).coerceIn(-18f, 0f)
                                                preampDb = safePreamp
                                                dsp.updatePreampDb(safePreamp)
                                                selectedEqPreset = "custom"
                                                selectedCustomPresetName = name
                                                dspPreferences.edit().putString("selected_custom_preset_name", name).apply()
                                                eqSettings = dsp.bandSettings(selectedEqBand)
                                                assistantMessage = if (uiLanguage == "fa") "پروفایل شخصی $name ساخته و اعمال شد. می‌توانی ۶۴ باند را تغییر بدهی و دوباره ذخیره کنی." else "Personal profile for $name created and applied. Edit the 64 bands and save again."
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text(if (uiLanguage == "fa") "ساخت پروفایل" else "Create profile") }
                                }
                                personalArtistProfiles.forEach { profile ->
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(profile.name, color = Color.White, modifier = Modifier.weight(1f), fontSize = 12.sp)
                                        TextButton(onClick = {
                                            dsp.setBands(profile.bands)
                                            val safePreamp = (-dsp.estimateMaximumEqBoostDb()).coerceIn(-18f, 0f)
                                            preampDb = safePreamp
                                            dsp.updatePreampDb(safePreamp)
                                            selectedEqPreset = "custom"
                                            selectedCustomPresetName = profile.name
                                            dspPreferences.edit().putString("selected_custom_preset_name", profile.name).apply()
                                            eqSettings = dsp.bandSettings(selectedEqBand)
                                            assistantMessage = if (uiLanguage == "fa") "پروفایل ${profile.name} اعمال شد" else "Applied ${profile.name}"
                                        }) { Text(if (uiLanguage == "fa") "اعمال" else "Apply") }
                                        TextButton(onClick = {
                                            val currentBands = (0 until dsp.bandCount).map(dsp::bandSettings)
                                            val edited = CustomEqPreset(profile.name, currentBands)
                                            val updated = personalArtistProfiles.map { if (it.name == profile.name) edited else it }
                                            personalArtistPreferences.edit()
                                                .putStringSet("profiles", updated.map(CustomEqPresetCodec::encode).toSet())
                                                .apply()
                                            personalArtistProfiles = updated
                                            assistantMessage = if (uiLanguage == "fa") "تنظیم فعلی برای ${profile.name} ذخیره شد" else "Saved current EQ for ${profile.name}"
                                        }) { Text(if (uiLanguage == "fa") "ذخیره فعلی" else "Save EQ") }
                                        TextButton(onClick = {
                                            val updated = personalArtistProfiles.filterNot { it.name == profile.name }
                                            personalArtistPreferences.edit()
                                                .putStringSet("profiles", updated.map(CustomEqPresetCodec::encode).toSet())
                                                .apply()
                                            personalArtistProfiles = updated
                                        }) { Text("×") }
                                    }
                                }
                                if (personalArtistProfiles.isEmpty()) {
                                    Text(
                                        if (uiLanguage == "fa") "هنوز پروفایل خواننده‌ای نساخته‌ای. فهرست عمومی عمداً خالی است."
                                        else "No artist profiles yet. The general release intentionally starts empty.",
                                        color = Color(0xFF9BA4BA), fontSize = 10.sp
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showSpecialProfiles = false }) {
                                Text(if (uiLanguage == "fa") "بستن" else "Close")
                            }
                        }
                    )
                }
                if (showFirstRunLanguageChoice) {
                    AlertDialog(
                        onDismissRequest = { },
                        title = { Text(languageSetupText("title")) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(languageSetupText("message"))
                                Button(
                                    onClick = { saveLanguageChoice("system") },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(languageSetupText("device")) }
                                OutlinedButton(
                                    onClick = { saveLanguageChoice("en") },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(languageSetupText("english")) }
                                OutlinedButton(
                                    onClick = {
                                        showFirstRunLanguageChoice = false
                                        showCustomLanguageChoice = true
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(languageSetupText("custom")) }
                            }
                        },
                        confirmButton = { }
                    )
                }
                if (showCustomLanguageChoice) {
                    AlertDialog(
                        onDismissRequest = { saveLanguageChoice("system") },
                        title = { Text(languageSetupText("custom")) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "en" to "English",
                                    "fa" to "فارسی",
                                    "ru" to "Русский",
                                    "ar" to "العربية"
                                ).forEach { (code, label) ->
                                    OutlinedButton(
                                        onClick = { saveLanguageChoice(code) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text(label) }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { saveLanguageChoice("system") }) {
                                Text(languageSetupText("later"))
                            }
                        }
                    )
                }
                if (selectedMainTab == "settings") Text(
                    tx("پخش فایل محلی • خروجی اندروید و بلوتوث"),
                    color = Color(0xFF8993AA),
                    fontSize = 10.sp
                )
            }

            Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Night)
            ) {
                if (selectedMainTab != "player") {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        color = Panel,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(selectedName, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                Text(if (isPlaying) tx("در حال پخش") else tx("آماده پخش"), color = Color(0xFF9BA4BA), fontSize = 10.sp)
                            }
                            FilledIconButton(
                                onClick = { if (isPlaying) player.pause() else if (isReady) player.play() },
                                enabled = isReady,
                                modifier = Modifier.size(42.dp)
                            ) {
                                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (isPlaying) tx("مکث") else tx("پخش"))
                            }
                        }
                    }
                }
                NavigationBar(containerColor = Night, tonalElevation = 0.dp) {
                    NavigationBarItem(selected = selectedMainTab == "library", onClick = { selectedMainTab = "library" }, icon = { Text("▦") }, label = { Text(tx("کتابخانه")) })
                    NavigationBarItem(selected = selectedMainTab == "player", onClick = { selectedMainTab = "player" }, icon = { Text("♫") }, label = { Text(tx("پخش")) })
                    NavigationBarItem(selected = selectedMainTab == "equalizer", onClick = { selectedMainTab = "equalizer"; showEqualizer = true }, icon = { Icon(Icons.Default.GraphicEq, contentDescription = null) }, label = { Text("DSP") })
                    NavigationBarItem(selected = selectedMainTab == "outputs", onClick = { selectedMainTab = "outputs" }, icon = { Text("⇄") }, label = { Text(tx("شبکه")) })
                    NavigationBarItem(selected = selectedMainTab == "settings", onClick = { selectedMainTab = "settings" }, icon = { Text("⚙") }, label = { Text(tx("تنظیمات")) })
                }
            }
        }
    }
    }
}


@Composable
private fun HeartLikeButton(
    liked: Boolean,
    enabled: Boolean,
    language: String,
    onToggle: () -> Unit
) {
    var burstKey by remember { mutableIntStateOf(0) }
    val heartScale by animateFloatAsState(
        targetValue = if (liked) 1.22f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = 420f),
        label = "like-heart-scale"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(76.dp),
            contentAlignment = Alignment.Center
        ) {
            if (burstKey > 0) {
                repeat(10) { index ->
                    key(burstKey, index) {
                        val progress = remember(burstKey, index) { Animatable(0f) }
                        LaunchedEffect(burstKey, index) {
                            progress.animateTo(
                                1f,
                                animationSpec = tween(
                                    durationMillis = 760,
                                    delayMillis = index * 16,
                                    easing = androidx.compose.animation.core.FastOutSlowInEasing
                                )
                            )
                        }
                        val angle = -PI / 2.0 + index * (2.0 * PI / 10.0) +
                            ((index % 3) - 1) * 0.18
                        val distance = 34f + (index % 3) * 8f
                        val p = progress.value
                        Text(
                            text = "♥",
                            color = if (index % 2 == 0) Color(0xFFFF4F83) else Color(0xFFFF8CB1),
                            fontSize = (12 + index % 3 * 3).sp,
                            modifier = Modifier
                                .offset(
                                    x = (cos(angle) * distance * p).dp,
                                    y = (sin(angle) * distance * p).dp
                                )
                                .graphicsLayer {
                                    alpha = 1f - p
                                    scaleX = 0.55f + p * 0.55f
                                    scaleY = 0.55f + p * 0.55f
                                    rotationZ = (index * 23f) * p
                                }
                        )
                    }
                }
            }
            Text(
                text = if (liked) "♥" else "♡",
                color = if (liked) Color(0xFFFF477E) else Color(0xFFD5C9E8),
                fontSize = 42.sp,
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = heartScale
                        scaleY = heartScale
                    }
                    .clickable(enabled = enabled) {
                        if (!liked) burstKey++
                        onToggle()
                    }
            )
        }
        Text(
            text = when (language) {
                "fa" -> if (liked) "پسندیدم" else "لایک آهنگ"
                "ru" -> if (liked) "Нравится" else "Нравится трек"
                "ar" -> if (liked) "أعجبني" else "إعجاب بالمقطع"
                else -> if (liked) "Liked" else "Like track"
            },
            color = if (liked) Color(0xFFFF8CB1) else Color(0xFFB9B2C9),
            fontSize = 12.sp,
            modifier = Modifier.clickable(enabled = enabled) {
                if (!liked) burstKey++
                onToggle()
            }
        )
    }
}


@Composable
private fun DspParameterControl(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    unit: String,
    decimals: Int,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    sliderValue: Float = value,
    onSliderValue: ((Float) -> Unit)? = null
) {
    var typedValue by remember { mutableStateOf(String.format(java.util.Locale.US, "%.${decimals}f", value)) }
    var isTyping by remember { mutableStateOf(false) }
    LaunchedEffect(value, isTyping) {
        if (!isTyping) {
            typedValue = String.format(java.util.Locale.US, "%.${decimals}f", value)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF090B12))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, color = Color(0xFFE7E1F5), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = typedValue,
                    onValueChange = { text ->
                        isTyping = true
                        typedValue = text
                        text.toFloatOrNull()?.takeIf { it.isFinite() && it in valueRange }?.let(onValueChange)
                    },
                    modifier = Modifier.width(104.dp).onFocusChanged { focus ->
                        if (!focus.isFocused && isTyping) {
                            isTyping = false
                            typedValue = String.format(java.util.Locale.US, "%.${decimals}f", value)
                        }
                    },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = Color.White,
                        fontSize = 13.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Mint,
                        unfocusedBorderColor = Color(0xFF454052),
                        focusedContainerColor = Color(0xFF151521),
                        unfocusedContainerColor = Color(0xFF151521),
                        cursorColor = Mint
                    )
                )
                if (unit.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(unit, color = Color(0xFF9BA4BA), fontSize = 10.sp)
                }
            }
        }
        Slider(
            value = if (onSliderValue == null) value.coerceIn(valueRange) else sliderValue.coerceIn(0f, 1f),
            onValueChange = { raw ->
                if (onSliderValue == null) onValueChange(raw) else onSliderValue(raw)
            },
            valueRange = if (onSliderValue == null) valueRange else 0f..1f,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = Mint,
                activeTrackColor = Violet,
                inactiveTrackColor = Color(0xFF343241),
                disabledThumbColor = Color(0xFF666273),
                disabledActiveTrackColor = Color(0xFF514A63)
            )
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(String.format(java.util.Locale.US, "%.${decimals}f", valueRange.start), color = Color(0xFF777F93), fontSize = 9.sp)
            Text(String.format(java.util.Locale.US, "%.${decimals}f", valueRange.endInclusive), color = Color(0xFF777F93), fontSize = 9.sp)
        }
    }
}

private fun scanAudioFolder(
    context: Context,
    resolver: ContentResolver,
    treeUri: Uri
): List<AudioTrack> {
    val result = mutableListOf<AudioTrack>()
    val pendingDirectories = java.util.ArrayDeque<Pair<String, String>>()
    val visitedDirectories = mutableSetOf<String>()
    val seenAudioDocuments = mutableSetOf<String>()
    pendingDirectories.addLast(DocumentsContract.getTreeDocumentId(treeUri) to "")

    val columns = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME
    )

    // Query one directory at a time. Never open a child-directory cursor while its
    // parent cursor is still active; some SAF providers cannot handle nested queries.
    while (pendingDirectories.isNotEmpty()) {
        val (documentId, relativeFolder) = pendingDirectories.removeFirst()
        if (!visitedDirectories.add(documentId)) continue

        try {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                documentId
            )
            resolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
                val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val mimeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (idColumn < 0 || mimeColumn < 0 || nameColumn < 0) return@use

                while (cursor.moveToNext()) {
                    val id = cursor.getString(idColumn)?.takeIf { it.isNotBlank() } ?: continue
                    val mime = cursor.getString(mimeColumn).orEmpty()
                    val name = cursor.getString(nameColumn).orEmpty()

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (id !in visitedDirectories) {
                            val childPath = if (relativeFolder.isBlank()) name else "$relativeFolder/$name"
                            pendingDirectories.addLast(id to childPath)
                        }
                        continue
                    }
                    if (name.isBlank() || !seenAudioDocuments.add(id)) continue
                    if (!AudioFileDiscovery.isAudioCandidate(name, mime)) continue

                    val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                    val tags = readAudioTags(context, fileUri, name)
                    result.add(
                        AudioTrack(
                            name = name,
                            uri = fileUri,
                            artist = tags.artist,
                            album = tags.album,
                            title = tags.title,
                            genre = tags.genre,
                            folderPath = relativeFolder.ifBlank { txFolderName(treeUri) },
                            replayGain = tags.replayGain
                        )
                    )
                }
            }
        } catch (error: Exception) {
            // SAF providers can revoke access or fail one directory independently.
            // Keep scanning other queued folders instead of losing the whole library.
            android.util.Log.w(
                "NovaAudioLibrary",
                "Skipping inaccessible SAF directory (" + error.javaClass.simpleName + ")"
            )
        }
    }

    return result.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
}



private fun txFolderName(treeUri: Uri): String =
    DocumentsContract.getTreeDocumentId(treeUri).substringAfter(':').substringAfterLast('/').ifBlank { "Music" }

private data class AudioTags(
    val title: String?,
    val artist: String?,
    val album: String?,
    val genre: String? = null,
    val replayGain: ReplayGainMetadata = ReplayGainMetadata()
)

private fun readAudioTags(context: Context, uri: Uri, displayName: String): AudioTags {
    val mediaTags = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            AudioTags(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
            )
        } finally {
            retriever.release()
        }
    }.getOrElse { AudioTags(null, null, null, null) }
    val replayGain = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ReplayGainTagReader.read(stream, displayName)
        } ?: ReplayGainMetadata()
    }.getOrDefault(ReplayGainMetadata())
    return mediaTags.copy(replayGain = replayGain)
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

private fun buildQueueDisplayOrder(player: Player): List<Int> {
    val count = player.mediaItemCount
    if (count <= 0) return emptyList()

    val current = player.currentMediaItemIndex
    if (current !in 0 until count) return (0 until count).toList()

    // In normal and shuffle playback, follow Media3's actual timeline order,
    // starting with the currently playing item. This avoids presenting the
    // library's natural order as if it were the active shuffled queue.
    if (player.repeatMode != Player.REPEAT_MODE_ONE && !player.currentTimeline.isEmpty) {
        val timeline = player.currentTimeline
        val ordered = mutableListOf<Int>()
        val visited = mutableSetOf<Int>()
        var index = current
        while (index in 0 until count && visited.add(index)) {
            ordered.add(index)
            index = timeline.getNextWindowIndex(
                index,
                player.repeatMode,
                player.shuffleModeEnabled
            )
        }
        if (ordered.size == count) return ordered
        // A defensive fallback for unusual or partially populated timelines.
        return ordered + (0 until count).filterNot { it in visited }
    }

    // Repeat-one has no distinct next item; retain a useful full-queue view,
    // placing the current track first without implying a different play order.
    return listOf(current) + (0 until count).filter { it != current }
}

private fun formatTime(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1000L
    return "%d:%02d".format(
        totalSeconds / 60L,
        totalSeconds % 60L
    )
}


private fun frequencyToSlider(frequencyHz: Float): Float {
    return (kotlin.math.ln(frequencyHz.coerceIn(20f, 20000f) / 20f) / kotlin.math.ln(1000f)).coerceIn(0f, 1f)
}

private fun sliderToFrequency(value: Float): Float {
    return 20f * kotlin.math.exp(kotlin.math.ln(1000f) * value.coerceIn(0f, 1f))
}

private fun formatFrequency(frequencyHz: Float): String {
    return if (frequencyHz >= 1000f) String.format("%.2f kHz", frequencyHz / 1000f)
    else String.format("%.0f Hz", frequencyHz)
}


@Composable
private fun WifiDirectDiscoveryPanel(uiLanguage: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val manager = remember(context) {
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? android.net.wifi.p2p.WifiP2pManager
    }
    val channel = remember(manager) {
        manager?.initialize(context, context.mainLooper, null)
    }
    var peers by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    val permission = if (android.os.Build.VERSION.SDK_INT >= 33) {
        android.Manifest.permission.NEARBY_WIFI_DEVICES
    } else {
        android.Manifest.permission.ACCESS_FINE_LOCATION
    }

    DisposableEffect(manager, channel) {
        if (manager == null || channel == null) {
            onDispose { }
        } else {
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(receiverContext: Context, intent: android.content.Intent) {
                    if (intent.action == android.net.wifi.p2p.WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION) {
                        if (receiverContext.checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            status = if (uiLanguage == "fa") "مجوز دستگاه‌های نزدیک لازم است" else "Nearby devices permission is required"
                            return
                        }
                        runCatching {
                            manager.requestPeers(channel) { list ->
                                peers = list.deviceList.map { device ->
                                    val state = when (device.status) {
                                        android.net.wifi.p2p.WifiP2pDevice.AVAILABLE -> "Available"
                                        android.net.wifi.p2p.WifiP2pDevice.INVITED -> "Invited"
                                        android.net.wifi.p2p.WifiP2pDevice.CONNECTED -> "Connected"
                                        android.net.wifi.p2p.WifiP2pDevice.FAILED -> "Failed"
                                        else -> "Unavailable"
                                    }
                                    "${device.deviceName.ifBlank { device.deviceAddress }} • $state"
                                }
                                if (peers.isEmpty()) {
                                    status = if (uiLanguage == "fa") "دستگاهی پیدا نشد" else "No Wi-Fi Direct peers found"
                                }
                            }
                        }.onFailure {
                            status = it.message ?: "Unable to read Wi-Fi Direct peers"
                        }
                    }
                }
            }
            val filter = android.content.IntentFilter(
                android.net.wifi.p2p.WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION
            )
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter)
            }
            onDispose {
                runCatching { context.unregisterReceiver(receiver) }
            }
        }
    }

    val startDiscovery: () -> Unit = {
        if (manager == null || channel == null) {
            status = if (uiLanguage == "fa") "این گوشی از Wi-Fi Direct پشتیبانی نمی‌کند" else "Wi-Fi Direct is unavailable on this phone"
        } else {
            runCatching {
                manager.discoverPeers(channel, object : android.net.wifi.p2p.WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        status = if (uiLanguage == "fa") "جست‌وجوی دستگاه‌های Wi-Fi Direct آغاز شد" else "Wi-Fi Direct discovery started"
                    }

                    override fun onFailure(reason: Int) {
                        status = (if (uiLanguage == "fa") "شروع جست‌وجو ناموفق بود، کد: " else "Discovery failed, code: ") + reason
                    }
                })
            }.onFailure {
                status = it.message ?: "Wi-Fi Direct discovery failed"
            }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startDiscovery()
        else status = if (uiLanguage == "fa") "مجوز دستگاه‌های نزدیک داده نشد" else "Nearby devices permission denied"
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        OutlinedButton(onClick = {
            if (context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                startDiscovery()
            } else {
                permissionLauncher.launch(permission)
            }
        }) {
            Text(
                when (uiLanguage) {
                    "fa" -> "جست‌وجوی Wi-Fi Direct"
                    "ru" -> "Поиск Wi-Fi Direct"
                    "ar" -> "البحث عن Wi-Fi Direct"
                    else -> "Scan Wi-Fi Direct"
                }
            )
        }
        if (status.isNotBlank()) {
            Text(status, color = Color(0xFFB9C1D3), fontSize = 11.sp)
        }
        peers.forEach { peer ->
            Text(peer, color = Color.White, fontSize = 12.sp)
        }
        Text(
            when (uiLanguage) {
                "fa" -> "Wi-Fi Direct فقط دستگاه‌های همتا را پیدا می‌کند؛ برای پخش صدا، دستگاه مقصد باید پروتکل دریافت سازگار داشته باشد."
                "ru" -> "Wi-Fi Direct находит устройства; для передачи звука приёмнику нужен совместимый аудиопротокол."
                "ar" -> "يعثر Wi-Fi Direct على الأجهزة فقط؛ يحتاج تشغيل الصوت إلى بروتوكول استقبال متوافق."
                else -> "Wi-Fi Direct discovers peers only. Audio playback still requires a compatible receiver protocol."
            },
            color = Color(0xFF8F9AAF),
            fontSize = 10.sp
        )
    }
}


private data class SavedMusicPlaylist(val name: String, val trackUris: List<String>)

private object SavedPlaylistCodec {
    fun encode(playlists: List<SavedMusicPlaylist>): String {
        val root = org.json.JSONArray()
        playlists.forEach { playlist ->
            val tracks = org.json.JSONArray()
            playlist.trackUris.forEach(tracks::put)
            root.put(org.json.JSONObject().put("name", playlist.name).put("tracks", tracks))
        }
        return root.toString()
    }

    fun decode(encoded: String?): List<SavedMusicPlaylist> {
        if (encoded.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = org.json.JSONArray(encoded)
            buildList {
                for (index in 0 until root.length()) {
                    val item = root.optJSONObject(index) ?: continue
                    val name = item.optString("name").trim()
                    val tracksJson = item.optJSONArray("tracks") ?: continue
                    val tracks = buildList {
                        for (trackIndex in 0 until tracksJson.length()) tracksJson.optString(trackIndex).takeIf { it.isNotBlank() }?.let(::add)
                    }
                    if (name.isNotBlank() && tracks.isNotEmpty()) add(SavedMusicPlaylist(name, tracks.distinct()))
                }
            }
        }.getOrDefault(emptyList())
    }
}
