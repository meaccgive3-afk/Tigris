package com.leslie.tvhome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseNotesTest {
    @Test fun stripsMarkdownAndBlankLines() {
        val out = Updates.cleanNotes("## What's new\r\n\r\n- **Wi-Fi** page\r\n- `RTL` fixes\r\n")
        assertEquals("What's new\nWi-Fi page\nRTL fixes", out)
    }
    @Test fun capsLength() { assertTrue(Updates.cleanNotes("x".repeat(5000)).length <= 600) }
}
