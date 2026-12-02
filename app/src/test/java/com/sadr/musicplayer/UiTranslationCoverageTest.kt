package com.sadr.musicplayer

import org.junit.Assert.assertTrue
import org.junit.Test

class UiTranslationCoverageTest {
    @Test
    fun russianAndArabicCoverEveryEnglishUiKey() {
        val missingRussian = englishUiText.keys - russianUiText.keys
        val missingArabic = englishUiText.keys - arabicUiText.keys

        assertTrue("Missing Russian UI translations: $missingRussian", missingRussian.isEmpty())
        assertTrue("Missing Arabic UI translations: $missingArabic", missingArabic.isEmpty())
    }
}
