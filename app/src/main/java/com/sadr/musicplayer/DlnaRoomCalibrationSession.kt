package com.sadr.musicplayer

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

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
    val positionsMeasured: Int,
    val repeatabilityRmsDb: List<Double> = emptyList()
)

class DlnaRoomCalibrationSession(
    private val renderer: DlnaRenderer,
    private val sampleRate: Int = 48_000,
    private val captureSeconds: Int = 8,
    private val settleSeconds: Int = 2,
    private val startupDelayMs: Long = 1_200L,
    private val noiseDurationSeconds: Int = 18,
    private val noiseLevel: Double = 0.12,
    private val repeatCaptures: Int = 2
) {
    init {
        require(sampleRate in setOf(44_100, 48_000))
        require(captureSeconds in 4..20)
        require(settleSeconds in 0..5)
        require(startupDelayMs in 0L..5_000L)
        require(noiseDurationSeconds in 14..30)
        require(noiseLevel in 0.02..0.20)
        require(repeatCaptures in 2..3)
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
        val repeatability = ArrayList<Double>(positions)
        repeat(positions) { index ->
            currentCoroutineContext().ensureActive()
            onPositionStarted(index + 1, positions)
            val repeatedCaptures = ArrayList<DoubleArray>(repeatCaptures)
            repeat(repeatCaptures) {
                currentCoroutineContext().ensureActive()
                val transport = DlnaCalibrationTransport(
                    renderer = renderer,
                    source = CalibrationPcmSource(
                        durationSeconds = noiseDurationSeconds,
                        level = noiseLevel
                    )
                )
                try {
                    transport.start()
                    // Restart the finite noise stream for each independent
                    // capture so both recordings include the same startup/fade behavior.
                    delay(startupDelayMs)
                    val samples = runInterruptible(Dispatchers.IO) {
                        RoomCalibrationRecorder.record(
                            context = context.applicationContext,
                            seconds = captureSeconds,
                            sampleRate = sampleRate,
                            settleSeconds = settleSeconds
                        )
                    }
                    currentCoroutineContext().ensureActive()
                    transport.checkStreamHealth()
                    RoomCalibrationCaptureQuality.requireUsable(samples, index + 1)
                    repeatedCaptures += RoomCalibrationAnalyzer.analyze(samples, sampleRate)
                    transport.checkStreamHealth()
                } finally {
                    withContext(NonCancellable) {
                        transport.stop()
                    }
                }
            }

            val stability = RoomCalibrationRepeatability.assess(repeatedCaptures)
            if (!stability.consistent) {
                throw RoomCalibrationRepeatabilityException(index + 1, stability.rmsDeviationDb)
            }
            measurements += stability.averagedResponseDb
            repeatability += stability.rmsDeviationDb
        }

        val averaged = RoomCalibrationAnalyzer.averageMeasurements(measurements)
        val corrections = RoomCalibrationAnalyzer.corrections(averaged, targetDb)
        return DlnaRoomCalibrationResult(
            measuredByPositionDb = measurements.map(DoubleArray::copyOf),
            averagedResponseDb = averaged,
            correctionDb = corrections,
            sampleRate = sampleRate,
            positionsMeasured = measurements.size,
            repeatabilityRmsDb = repeatability.toList()
        )
    }
}
