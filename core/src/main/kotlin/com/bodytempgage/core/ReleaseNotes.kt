package com.bodytempgage.core

/**
 * Picks the user's language out of a GitHub release body written by
 * `scripts/release-notes.sh`: per-language sections between `<!-- notes:<lang> -->` markers,
 * ended by `<!-- notes:end -->` (what follows — downloads, auto-generated notes — is not
 * shown in the app). Each section starts with its own "What's new" heading, which is dropped.
 */
object ReleaseNotes {

    private val marker = Regex("""<!--\s*notes:([A-Za-z-]+)\s*-->""")

    /** The changes for [language] (ISO code, e.g. "ru"), falling back to English. */
    fun localized(body: String, language: String): String {
        val text = body.replace("\r\n", "\n")
        val matches = marker.findAll(text).toList()
        if (matches.isEmpty()) return text.trim()

        val sections = matches.mapIndexedNotNull { i, m ->
            val lang = m.groupValues[1].lowercase()
            if (lang == "end") return@mapIndexedNotNull null
            val end = matches.getOrNull(i + 1)?.range?.first ?: text.length
            lang to dropHeading(text.substring(m.range.last + 1, end))
        }.toMap()
        return sections[language.lowercase()] ?: sections["en"] ?: sections.values.firstOrNull().orEmpty()
    }

    private fun dropHeading(section: String): String {
        val lines = section.trim().lines()
        val body = if (lines.firstOrNull()?.startsWith("## ") == true) lines.drop(1) else lines
        return body.joinToString("\n").trim()
    }
}
