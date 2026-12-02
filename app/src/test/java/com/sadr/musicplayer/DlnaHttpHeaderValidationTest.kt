package com.sadr.musicplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaHttpHeaderValidationTest {
    @Test
    fun acceptsNormalHeadersAndEmptyValues() {
        listOf(
            "Host: 192.168.1.10:8080",
            "content-type: audio/wav",
            "transferMode.dlna.org: Streaming",
            "X-Empty:"
        ).forEach { assertTrue("Expected valid header: $it", isValidDlnaRequestHeader(it)) }
    }

    @Test
    fun rejectsMalformedNamesAndObsoleteFolding() {
        listOf(
            "",
            " Host: example",
            "\\tHost: example",
            ": missing-name",
            "Host : example",
            "Bad Header: value",
            "Bad@Name: value",
            "Missing colon",
            "Host"
        ).forEach { assertFalse("Expected invalid header: $it", isValidDlnaRequestHeader(it)) }
    }
}
