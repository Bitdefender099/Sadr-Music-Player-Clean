package com.sadr.musicplayer

/**
 * Reversible, single-session EQ preview. The UI can audition a calculated
 * correction before accepting it; closing/cancelling restores the exact gains.
 */
class RoomCalibrationEqPreview(
    currentBands: List<EqBandSettings>,
    private val setGains: (List<Float>) -> Unit,
    private val readCurrentGains: () -> List<Float> = { currentBands.map { it.gainDb } }
) {
    enum class State { READY, PREVIEWING, APPLIED, CANCELLED }

    private val originalGains = currentBands.map { it.gainDb }
    private var stateValue = State.READY
    val state: State get() = stateValue

    init {
        require(originalGains.isNotEmpty())
        require(originalGains.all(Float::isFinite))
    }

    fun preview(correctionDb: DoubleArray, bands: List<EqBandSettings>) {
        check(stateValue == State.READY || stateValue == State.PREVIEWING) {
            "EQ preview is no longer editable"
        }
        require(bands.size == originalGains.size)
        require(bands.map { it.gainDb } == originalGains) {
            "EQ bands changed during calibration preview"
        }
        require(readCurrentGains() == originalGains) {
            "Active EQ changed during calibration measurement"
        }
        val corrected = RoomCalibrationAnalyzer.correctedEqGains(bands, correctionDb)
        setGains(corrected)
        stateValue = State.PREVIEWING
    }

    /**
     * Preview an exact saved EQ curve. The current live curve is still snapshotted
     * so cancelling restores the user's settings from immediately before loading.
     */
    fun previewAbsolute(targetGainsDb: List<Float>, bands: List<EqBandSettings>) {
        check(stateValue == State.READY || stateValue == State.PREVIEWING) {
            "EQ preview is no longer editable"
        }
        require(bands.size == originalGains.size && targetGainsDb.size == originalGains.size)
        require(bands.map { it.gainDb } == originalGains) {
            "EQ bands changed during calibration profile loading"
        }
        require(readCurrentGains() == originalGains) {
            "Active EQ changed during calibration profile loading"
        }
        require(targetGainsDb.all(Float::isFinite))
        setGains(targetGainsDb.map { it.coerceIn(-12f, 12f) })
        stateValue = State.PREVIEWING
    }

    /** Keep the previewed curve as the active EQ curve. */
    fun apply() {
        check(stateValue == State.PREVIEWING) { "There is no active calibration preview" }
        stateValue = State.APPLIED
    }

    /** Restore the pre-calibration curve. Safe to call more than once. */
    fun cancel() {
        if (stateValue == State.CANCELLED) return
        check(stateValue != State.APPLIED) { "An applied calibration cannot be cancelled as a preview" }
        setGains(originalGains)
        stateValue = State.CANCELLED
    }

    fun originalGains(): List<Float> = originalGains.toList()
}
