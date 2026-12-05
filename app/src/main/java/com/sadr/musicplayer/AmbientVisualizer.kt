package com.sadr.musicplayer

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.delay
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Read-only post-DSP audio analysis. PCM passes through unchanged; this processor
 * never blocks the playback thread and is shared by local, Bluetooth and DLNA routes.
 */
@UnstableApi
class AmbientVisualizerAudioProcessor : AudioProcessor {
    companion object {
        private const val FFT_SIZE = 512
        private const val BAND_COUNT = 32
    }

    private var inputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var reusableOutputBuffer: ByteBuffer? = null
    private var ended = false
    private var sampleRate = 48_000
    private var channelCount = 2
    private val frame = FloatArray(FFT_SIZE)
    private val real = DoubleArray(FFT_SIZE)
    private val imaginary = DoubleArray(FFT_SIZE)
    private val window = DoubleArray(FFT_SIZE) { index ->
        0.5 - 0.5 * cos(2.0 * PI * index / (FFT_SIZE - 1))
    }
    private var framePosition = 0
    @Volatile private var analysisEnabled = false
    @Volatile private var analysisGeneration = 0L
    private var observedAnalysisGeneration = 0L
    @Volatile private var publishedBands = FloatArray(BAND_COUNT)

    /**
     * FFT analysis is opt-in while the visualizer UI is visible. The processor
     * remains in the audio chain as a transparent pass-through when disabled.
     */
    fun setAnalysisEnabled(enabled: Boolean) {
        if (analysisEnabled == enabled) return
        analysisEnabled = enabled
        analysisGeneration++
        if (!enabled) publishedBands = FloatArray(BAND_COUNT)
    }
    private var bandRanges = Array(BAND_COUNT) { 1..1 }

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        if (inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount !in 1..8) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        inputFormat = inputAudioFormat
        outputFormat = inputAudioFormat
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        val binHz = sampleRate.toDouble() / FFT_SIZE
        val minHz = 40.0
        val maxHz = minOf(12_000.0, sampleRate * 0.45)
        bandRanges = Array(BAND_COUNT) { band ->
            val low = minHz * (maxHz / minHz).let { ratio ->
                kotlin.math.exp(ln(ratio) * band / BAND_COUNT)
            }
            val high = minHz * (maxHz / minHz).let { ratio ->
                kotlin.math.exp(ln(ratio) * (band + 1) / BAND_COUNT)
            }
            val first = (low / binHz).toInt().coerceAtLeast(1)
            val last = (high / binHz).toInt().coerceAtLeast(first).coerceAtMost(FFT_SIZE / 2)
            first..last
        }
        resetAnalysis()
        return outputFormat
    }

    override fun isActive(): Boolean = outputFormat != AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val source = inputBuffer.duplicate().order(inputBuffer.order())
        val bytesPerSample = if (inputFormat.encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val bytesPerFrame = bytesPerSample * channelCount
        if (bytesPerFrame <= 0 || source.remaining() % bytesPerFrame != 0) {
            val copy = obtainBuffer(inputBuffer.remaining())
            copy.put(inputBuffer).flip()
            outputBuffer = copy
            return
        }
        val generation = analysisGeneration
        if (generation != observedAnalysisGeneration) {
            // Fence partial FFT frames across every enable/disable transition,
            // including a rapid close/reopen with no audio buffer in between.
            framePosition = 0
            observedAnalysisGeneration = generation
            if (!analysisEnabled) publishedBands = FloatArray(BAND_COUNT)
        }
        if (analysisEnabled) {
            while (source.remaining() >= bytesPerFrame) {
                var mono = 0f
                repeat(channelCount) {
                    val sample = if (inputFormat.encoding == C.ENCODING_PCM_FLOAT) {
                        source.float.let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f }
                    } else source.short.toFloat() / 32768f
                    mono += sample
                }
                frame[framePosition++] = mono / channelCount
                if (framePosition == FFT_SIZE) {
                    analyzeFrame()
                    framePosition = 0
                }
            }
        } else {
            // Discard any partial analysis frame so reopening the visualizer
            // never combines audio from before and after the disabled interval.
            framePosition = 0
        }
        val copy = obtainBuffer(inputBuffer.remaining())
        copy.put(inputBuffer).flip()
        outputBuffer = copy
    }

    private fun analyzeFrame() {
        for (index in 0 until FFT_SIZE) {
            real[index] = frame[index] * window[index]
            imaginary[index] = 0.0
        }
        fft()
        val next = FloatArray(BAND_COUNT)
        for (band in 0 until BAND_COUNT) {
            var peak = 0.0
            for (bin in bandRanges[band]) {
                val magnitude = sqrt(real[bin] * real[bin] + imaginary[bin] * imaginary[bin]) *
                    (2.0 / FFT_SIZE)
                if (magnitude > peak) peak = magnitude
            }
            // Gentle expansion makes quiet passages visible without changing audio.
            next[band] = (20.0 * log10(peak + 1e-5) + 60.0).div(48.0)
                .toFloat().coerceIn(0f, 1f)
        }
        publishedBands = next
    }

    private fun fft() {
        var j = 0
        for (i in 1 until FFT_SIZE) {
            var bit = FFT_SIZE shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val r = real[i]; real[i] = real[j]; real[j] = r
                val im = imaginary[i]; imaginary[i] = imaginary[j]; imaginary[j] = im
            }
        }
        var length = 2
        while (length <= FFT_SIZE) {
            val angle = -2.0 * PI / length
            val stepReal = cos(angle)
            val stepImaginary = sin(angle)
            var start = 0
            while (start < FFT_SIZE) {
                var wr = 1.0
                var wi = 0.0
                val half = length / 2
                for (offset in 0 until half) {
                    val even = start + offset
                    val odd = even + half
                    val oddReal = real[odd] * wr - imaginary[odd] * wi
                    val oddImaginary = real[odd] * wi + imaginary[odd] * wr
                    real[odd] = real[even] - oddReal
                    imaginary[odd] = imaginary[even] - oddImaginary
                    real[even] += oddReal
                    imaginary[even] += oddImaginary
                    val nextWr = wr * stepReal - wi * stepImaginary
                    wi = wr * stepImaginary + wi * stepReal
                    wr = nextWr
                }
                start += length
            }
            length = length shl 1
        }
    }

    private fun obtainBuffer(size: Int): ByteBuffer {
        var buffer = reusableOutputBuffer
        if (buffer == null || buffer.capacity() < size || buffer.hasRemaining()) {
            buffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
            reusableOutputBuffer = buffer
        }
        buffer.clear()
        return buffer
    }

    fun snapshot(): FloatArray = publishedBands.copyOf()

    private fun resetAnalysis() {
        framePosition = 0
        publishedBands = FloatArray(BAND_COUNT)
    }

    override fun getOutput(): ByteBuffer {
        val result = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return result
    }

    override fun queueEndOfStream() { ended = true }
    override fun isEnded(): Boolean = ended && reusableOutputBuffer?.hasRemaining() != true
    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        reusableOutputBuffer = null
        ended = false
        resetAnalysis()
    }
    override fun reset() {
        flush()
        inputFormat = AudioProcessor.AudioFormat.NOT_SET
        outputFormat = AudioProcessor.AudioFormat.NOT_SET
    }
}

@UnstableApi
@Composable
fun AmbientVisualizerDialog(
    processor: AmbientVisualizerAudioProcessor,
    isPlaying: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val cameraManager = remember(context) {
        context.getSystemService(android.content.Context.CAMERA_SERVICE) as CameraManager
    }
    val flashCameraId = remember(cameraManager) {
        runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull()
    }
    var levels by remember { mutableStateOf(FloatArray(32)) }
    val latestLevels by androidx.compose.runtime.rememberUpdatedState(levels)
    var flashEnabled by remember { mutableStateOf(false) }
    var flashAvailable by remember { mutableStateOf(flashCameraId != null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        flashEnabled = granted && flashCameraId != null
        if (!granted) flashAvailable = false
    }

    DisposableEffect(processor) {
        processor.setAnalysisEnabled(true)
        onDispose { processor.setAnalysisEnabled(false) }
    }

    LaunchedEffect(processor, isPlaying) {
        while (true) {
            levels = if (isPlaying) processor.snapshot() else FloatArray(32)
            delay(40)
        }
    }

    LaunchedEffect(flashEnabled, flashCameraId) {
        val id = flashCameraId
        if (!flashEnabled || id == null ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        ) {
            if (id != null) runCatching { cameraManager.setTorchMode(id, false) }
        } else {
            var torchOn = false
            while (true) {
                val bass = latestLevels.take(8).maxOrNull() ?: 0f
                val next = if (torchOn) bass > 0.30f else bass > 0.48f
                if (next != torchOn) {
                    runCatching { cameraManager.setTorchMode(id, next) }
                    torchOn = next
                }
                delay(350)
            }
        }
    }

    DisposableEffect(cameraManager, flashCameraId) {
        onDispose {
            flashCameraId?.let { id -> runCatching { cameraManager.setTorchMode(id, false) } }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF080B17))
        ) {
            Column(
                Modifier.fillMaxSize().padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("نورپردازی واکنشی", color = Color.White, style = MaterialTheme.typography.titleLarge)
                        Text("تحلیل زندهٔ صدای پردازش‌شدهٔ خروجی", color = Color(0xFF9BA4BA), fontSize = 11.sp)
                    }
                    TextButton(onClick = onDismiss) { Text("بستن") }
                }
                Box(
                    Modifier.fillMaxWidth().weight(1f).background(
                        Brush.radialGradient(
                            listOf(Color(0xFF31265F), Color(0xFF101A32), Color(0xFF080B17))
                        ),
                        shape = RoundedCornerShape(24.dp)
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(Modifier.fillMaxSize().padding(18.dp)) {
                        val count = levels.size
                        val gap = size.width * 0.008f
                        val barWidth = (size.width - gap * (count - 1)) / count
                        levels.forEachIndexed { index, level ->
                            val height = (size.height * (0.08f + level * 0.82f)).coerceAtLeast(5f)
                            val hue = 190f + index * 3.2f
                            drawRoundRect(
                                color = Color.hsv(hue % 360f, 0.72f, 0.95f, 0.35f + level * 0.65f),
                                topLeft = androidx.compose.ui.geometry.Offset(index * (barWidth + gap), (size.height - height) / 2f),
                                size = androidx.compose.ui.geometry.Size(barWidth, height),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f)
                            )
                        }
                        val energy = levels.average().toFloat().coerceIn(0f, 1f)
                        drawCircle(
                            color = Color(0xFF69D8D0).copy(alpha = 0.06f + energy * 0.18f),
                            radius = size.minDimension * (0.16f + energy * 0.18f),
                            center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f),
                            style = Stroke(width = 3.dp.toPx())
                        )
                    }
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("فلش هماهنگ با ضرب‌آهنگ", color = Color.White)
                            Text(
                                if (flashAvailable) "نور چشمک‌زن؛ در صورت حساسیت به نور یا سابقهٔ تشنج خاموش نگه دار."
                                else "فلش یا مجوز دوربین در دسترس نیست.",
                                color = Color(0xFF9BA4BA), fontSize = 10.sp
                            )
                        }
                        Switch(
                            checked = flashEnabled,
                            enabled = flashAvailable,
                            onCheckedChange = { enabled ->
                                if (!enabled) flashEnabled = false
                                else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                    flashEnabled = true
                                } else permissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        )
                    }
                    Text(
                        if (isPlaying) "در حال دریافت سیگنال موسیقی" else "برای واکنش زنده، موسیقی را پخش کن",
                        color = Color(0xFF69D8D0), fontSize = 11.sp
                    )
                    Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("بازگشت به پخش‌کننده") }
                }
            }
        }
    }
}
