package com.bodytempgage.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ReleaseNotesTest {

    private val body = """
        <!-- notes:en -->
        ## What's new

        - Fixed the scan.

        <!-- notes:ru -->
        ## Что нового

        - Исправлено сканирование.

        <!-- notes:end -->
        ## Downloads

        - phone.apk
    """.trimIndent()

    @Test
    fun `picks the requested language without heading or downloads`() {
        assertEquals("- Исправлено сканирование.", ReleaseNotes.localized(body, "ru"))
        assertEquals("- Fixed the scan.", ReleaseNotes.localized(body, "en"))
    }

    @Test
    fun `falls back to English for other languages`() {
        assertEquals("- Fixed the scan.", ReleaseNotes.localized(body, "de"))
    }

    @Test
    fun `body without markers is shown as is`() {
        assertEquals("Some notes", ReleaseNotes.localized("  Some notes\n", "ru"))
        assertEquals("", ReleaseNotes.localized("", "ru"))
    }
}
