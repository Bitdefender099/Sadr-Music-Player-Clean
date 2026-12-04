@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")
package com.sadr.musicplayer

/**
 * Built-in equalizer starting points. Curves are intentionally conservative:
 * they are starting suggestions, not universal corrections for every headphone.
 */
data class EqPreset(
    val id: String,
    val title: String,
    val description: String,
    val anchorsDb: List<Pair<Float, Float>>
) {
    init {
        require(anchorsDb.size >= 2) { "An EQ preset needs at least two frequency anchors" }
        require(anchorsDb.all { (frequency, gain) -> frequency.isFinite() && frequency > 0f && gain.isFinite() }) {
            "EQ preset anchors must contain finite positive frequencies and finite gains"
        }
        require(anchorsDb.zipWithNext().all { (left, right) -> left.first < right.first }) {
            "EQ preset anchor frequencies must be strictly increasing"
        }
    }

    fun gainAt(frequencyHz: Float): Float {
        if (!frequencyHz.isFinite()) return 0f
        val f = frequencyHz.coerceAtLeast(20f)
        if (f <= anchorsDb.first().first) return anchorsDb.first().second
        if (f >= anchorsDb.last().first) return anchorsDb.last().second
        val upper = anchorsDb.indexOfFirst { it.first >= f }.coerceAtLeast(1)
        val (f0, g0) = anchorsDb[upper - 1]
        val (f1, g1) = anchorsDb[upper]
        val t = (kotlin.math.ln(f) - kotlin.math.ln(f0)) /
            (kotlin.math.ln(f1) - kotlin.math.ln(f0))
        return (g0 + (g1 - g0) * t).coerceIn(-6f, 6f)
    }
}

object BuiltInEqPresets {
    private fun curve(vararg points: Pair<Float, Float>) = points.toList()

    val all: List<EqPreset> = listOf(
        EqPreset("flat", "Flat / Neutral", "بدون تقویت یا تضعیف عمدی؛ مناسب برای شروع و مقایسه", curve(
            20f to 0f, 60f to 0f, 120f to 0f, 250f to 0f, 500f to 0f,
            1000f to 0f, 2500f to 0f, 5000f to 0f, 10000f to 0f, 20000f to 0f
        )),
        EqPreset("rock", "Rock", "کمی انرژی بیشتر در ضرب‌آهنگ و وضوح گیتار؛ با صدای ضبط‌شده هم فرق می‌کند", curve(
            20f to 1.5f, 60f to 2f, 120f to 1.5f, 250f to 0f, 500f to -0.5f,
            1000f to 0f, 2500f to 1f, 5000f to 1.5f, 10000f to 1f, 20000f to 0f
        )),
        EqPreset("pop", "Pop", "کمی برجستگی در بیس و وضوح وکال برای صدای پاپ", curve(
            20f to 1f, 60f to 1.5f, 120f to 1f, 250f to 0f, 500f to 0f,
            1000f to 0.5f, 2500f to 1f, 5000f to 1f, 10000f to 0.5f, 20000f to 0f
        )),
        EqPreset("jazz", "Jazz", "تغییر ملایم برای حفظ جزئیات سازها و گرمای صدا", curve(
            20f to 1f, 60f to 1f, 120f to 0.5f, 250f to 0f, 500f to 0.5f,
            1000f to 0.5f, 2500f to 0.5f, 5000f to 1f, 10000f to 1f, 20000f to 0.5f
        )),
        EqPreset("classical", "Classical", "متعادل و کم‌دستکاری؛ برای شنیدن طبیعی‌تر ارکستر و سازها", curve(
            20f to 0.5f, 60f to 0.5f, 120f to 0f, 250f to 0f, 500f to 0f,
            1000f to 0f, 2500f to 0.5f, 5000f to 0.5f, 10000f to 1f, 20000f to 0.5f
        )),
        EqPreset("hip_hop", "Hip-Hop", "بیس پررنگ‌تر؛ اگر صدا گل‌آلود شد مقدار بیس را کمتر کن", curve(
            20f to 2f, 60f to 2.5f, 120f to 2f, 250f to 0.5f, 500f to -0.5f,
            1000f to 0f, 2500f to 0.5f, 5000f to 0.5f, 10000f to 0f, 20000f to 0f
        )),
        EqPreset("electronic", "Electronic / EDM", "ضرب بیس و درخشش بالا کمی برجسته‌تر می‌شود", curve(
            20f to 2f, 60f to 2f, 120f to 1f, 250f to -0.5f, 500f to -0.5f,
            1000f to 0f, 2500f to 0.5f, 5000f to 1f, 10000f to 1.5f, 20000f to 1f
        )),
        EqPreset("acoustic", "Acoustic", "تأکید ملایم بر وضوح سیم‌ها و جزئیات سازهای آکوستیک", curve(
            20f to 0f, 60f to 0f, 120f to 0f, 250f to 0f, 500f to 0.5f,
            1000f to 0.5f, 2500f to 1f, 5000f to 1f, 10000f to 0.5f, 20000f to 0f
        )),
        EqPreset("vocal", "Vocal / Podcast", "کمی کاهش بمِ اضافی و برجستگی ملایم محدوده گفتار", curve(
            20f to -1f, 60f to -1f, 120f to -0.5f, 250f to -0.5f, 500f to 0f,
            1000f to 0.5f, 2500f to 1.5f, 5000f to 1f, 10000f to 0.5f, 20000f to 0f
        )),
        EqPreset("bass_boost", "Bass Boost", "افزایش کنترل‌شده بیس؛ ممکن است در بعضی هدفون‌ها جزئیات صدا را بپوشاند", curve(
            20f to 2f, 60f to 3f, 120f to 2.5f, 250f to 1f, 500f to 0f,
            1000f to 0f, 2500f to 0f, 5000f to 0f, 10000f to 0f, 20000f to 0f
        )),
        EqPreset("treble_clarity", "Treble Clarity", "کمی وضوح بیشتر در صداهای زیر؛ در صورت تیزی یا خستگی گوش استفاده نکن", curve(
            20f to 0f, 60f to 0f, 120f to 0f, 250f to 0f, 500f to 0f,
            1000f to 0f, 2500f to 0.5f, 5000f to 1f, 10000f to 1.5f, 20000f to 1f
        )),
        EqPreset("soft", "Lounge / Soft", "کاهش ملایم صداهای تیز برای شنیدن آرام‌تر", curve(
            20f to 0.5f, 60f to 0.5f, 120f to 0f, 250f to 0f, 500f to 0f,
            1000f to 0f, 2500f to -0.5f, 5000f to -1f, 10000f to -1f, 20000f to -1f
        )),
        // Artist-inspired starting curves, not measurements of an artist's masters.
        // Each is deliberately restrained so headroom remains manageable.
        EqPreset("artist_ebi", "Ebi • ابی", "گرمای ملایم بیس، بدنهٔ وکال و وضوح حضور؛ نقطهٔ شروع برای آثار ابی، نه تنظیم مرجع مسترینگ", curve(
            20f to 0.5f, 60f to 1.2f, 120f to 0.8f, 250f to -0.3f, 500f to -0.2f,
            1000f to 0.4f, 2500f to 1.2f, 5000f to 0.8f, 10000f to 0.4f, 20000f to 0f
        )),
        EqPreset("artist_moein", "Moein • معین", "تمرکز ملایم بر وضوح وکال و حفظ گرمای صدای میانی برای آثار معین", curve(
            20f to 0.3f, 60f to 0.8f, 120f to 0.5f, 250f to -0.4f, 500f to 0f,
            1000f to 0.7f, 2500f to 1.3f, 5000f to 0.6f, 10000f to 0.2f, 20000f to 0f
        )),
        EqPreset("artist_hayedeh", "Hayedeh • هایده", "بدنهٔ گرم وکال، با حضور کنترل‌شده و حفظ لطافت صدا برای آثار هایده", curve(
            20f to 0.5f, 60f to 0.8f, 120f to 0.7f, 250f to 0.3f, 500f to 0.2f,
            1000f to 0.5f, 2500f to 1.1f, 5000f to 0.5f, 10000f to 0.2f, 20000f to 0f
        )),
        EqPreset("artist_ghomayshi", "Ghomayshi • قمیشی", "کمی عمق و فضا در پایین‌ها و جزئیات ملایم در بالا برای آثار قمیشی", curve(
            20f to 0.8f, 60f to 1.1f, 120f to 0.5f, 250f to -0.5f, 500f to -0.2f,
            1000f to 0.2f, 2500f to 0.6f, 5000f to 0.9f, 10000f to 0.8f, 20000f to 0.2f
        )),
        EqPreset("artist_shadmehr", "Shadmehr • شادمهر", "بیس و انرژی پاپ کمی برجسته‌تر، بدون بالا بردن افراطی تریبل", curve(
            20f to 1f, 60f to 1.5f, 120f to 1f, 250f to -0.5f, 500f to -0.3f,
            1000f to 0.3f, 2500f to 1f, 5000f to 0.8f, 10000f to 0.4f, 20000f to 0f
        )),
        EqPreset("artist_yas", "Yas • یاس", "پایهٔ بیس کنترل‌شده و حضور شفاف گفتار برای آثار رپ؛ بدون ادعای تطبیق با هر ترک", curve(
            20f to 0.8f, 60f to 1.3f, 120f to 0.7f, 250f to -0.8f, 500f to -0.2f,
            1000f to 0.6f, 2500f to 1.4f, 5000f to 0.8f, 10000f to 0.2f, 20000f to 0f
        ))
    )

    fun find(id: String): EqPreset? = all.firstOrNull { it.id == id }

    /**
     * Applies only EQ gains. It intentionally does not alter routing, codecs,
     * sample rate, crossfade, or other playback settings.
     */
    fun apply(preset: EqPreset, processor: ParametricEqAudioProcessor) {
        val gains = (0 until processor.bandCount).map { index ->
            preset.gainAt(processor.bandSettings(index).frequencyHz)
        }
        processor.setBandGains(gains)
    }

    /**
     * Applies a preset and compensates for the estimated peak of the complete
     * cascaded EQ response, rather than looking at each band's gain in isolation.
     * The result is limited to the available -18 dB preamp range.
     */
    fun applyWithHeadroom(
        preset: EqPreset,
        processor: ParametricEqAudioProcessor
    ): Float {
        apply(preset, processor)
        val maximumResponseBoost = processor.estimateMaximumEqBoostDb()
        val safePreampDb = (-maximumResponseBoost).coerceIn(-18f, 0f)
        processor.updatePreampDb(safePreampDb)
        return safePreampDb
    }
}
