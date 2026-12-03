package com.sadr.musicplayer

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Runs complete, repeatable DLNA microphone measurements.
 *
 * Each position gets a fresh finite pink-noise stream. The returned response
 * is relative to the phone microphone and room, never an absolute SPL reading.
 * The caller remains responsible for requesting RECORD_AUDIO at runtime.
 */
data class DlnaRoomCalibrationResult(
    val measuredByPositionDb: List<DoubleArray>,
    val averagedResponseDb: DoubleArray,
    val correctionDb: DoubleArray,
    val sampleRate: Int,
    val positionsMeasured: Int
)

class DlnaRoomCalibrationSession(
    private val renderer: DlnaRenderer,
    private val sampleRate: Int = 48_000,
    private val captureSeconds: Int = 8,
    private val settleSeconds: Int = 2,
    private val startupDelayMs: Long = 1_200L,
    private val noiseDurationSeconds: Int = 18,
    private val noiseLevel: Double = 0.12
) {
    init {
        require(sampleRate in setOf(44_100, 48_000))
        require(captureSeconds in 4..20)
        require(settleSeconds in 0..5)
        require(startupDelayMs in 0L..5_000L)
        require(noiseDurationSeconds in 14..30)
        require(noiseLevel in 0.02..0.20)
    }

    suspend fun measure(
        context: Context,
        positions: Int = 1,
        targetDb: DoubleArray = RoomCalibrationAnalyzer.flatTarget(),
        onPositionStarted: (Int, Int) -> Unit = { _, _ -> }
    ): DlnaRoomCalibrationResult {
        require(positions in 1..5) { "Choose between one and five microphone positions" }
        require(targetDb.size == RoomCalibrationAnalyzer.octaveBandCentersHz.size)
        require(targetDb.all(Double::isFinite))
        check(DlnaCalibrationTransport.supportsPcmWav(renderer)) {
            "گیرنده انتخاب‌شده پخش WAV را اعلام نکرده است"
        }

        val measurements = ArrayList<DoubleArray>(positions)
        repeat(positions) { index ->
            currentCoroutineContext().ensureActive()
            onPositionStarted(index + 1, positions)
            val transport = DlnaCalibrationTransport(
                renderer = renderer,
                source = CalibrationPcmSource(
                    durationSeconds = noiseDurationSeconds,
                    level = noiseLevel
                )
            )
            try {
                transport.start()
                // Give the renderer time to open the HTTP stream and begin its
                // fade-in before AudioRecord's settling window starts.
                delay(startupDelayMs)
                val samples = withContext(Dispatchers.IO) {
                    RoomCalibrationRecorder.record(
                        context = context.applicationContext,
                        seconds = captureSeconds,
                        sampleRate = sampleRate,
                        settleSeconds = settleSeconds
                    )
                }
                currentCoroutineContext().ensureActive()
                // Reject invalid captures before FFT so silence or clipping can
                // never be mistaken for a room-response curve.
                RoomCalibrationCaptureQuality.requireUsable(samples, index + 1)
                measurements += RoomCalibrationAnalyzer.analyze(samples, sampleRate)
            } finally {
                withContext(NonCancellable) {
                    transport.stop()
                }
            }
        }

        val averaged = RoomCalibrationAnalyzer.averageMeasurements(measurements)
        val corrections = RoomCalibrationAnalyzer.corrections(averaged, targetDb)
        return DlnaRoomCalibrationResult(
            measuredByPositionDb = measurements.map(DoubleArray::copyOf),
            averagedResponseDb = averaged,
            correctionDb = corrections,
            sampleRate = sampleRate,
            positionsMeasured = measurements.size
        )
    }
}
