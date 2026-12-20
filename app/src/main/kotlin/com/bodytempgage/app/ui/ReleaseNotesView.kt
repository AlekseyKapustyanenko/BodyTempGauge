package com.bodytempgage.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import com.bodytempgage.app.R
import com.bodytempgage.app.update.VersionNotes
import com.bodytempgage.core.ReleaseNotes

/**
 * "What's new" for an update: the changelog of every version in [changes] (newest first),
 * in the app's language, in a scrollable box. Versions with no notes are left out.
 */
@Composable
fun ReleaseNotesView(changes: List<VersionNotes>, modifier: Modifier = Modifier) {
    val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0]
    val language = locale?.language ?: "en"
    val sections = changes
        .map { it.version to ReleaseNotes.localized(it.body, language) }
        .filter { it.second.isNotBlank() }
    if (sections.isEmpty()) return

    Column(
        modifier = modifier
            .heightIn(max = 280.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.update_whats_new), style = MaterialTheme.typography.titleSmall)
        for ((version, text) in sections) {
            if (sections.size > 1) {
                Text(stringResource(R.string.update_version_heading, version), style = MaterialTheme.typography.labelLarge)
            }
            Text(
                text = markdownToAnnotated(text),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val inline = Regex("""\*\*(.+?)\*\*|(?<![*\w])\*(?!\s)(.+?)(?<!\s)\*(?!\*)|`([^`]+)`|\[([^\]]+)]\([^)]*\)""")

/**
 * A small Markdown subset, enough for the changelog: headings, `-`/`*` list items, **bold**,
 * *italic*, `code` and [links](url) (shown as their text). Hard-wrapped lines of a paragraph
 * or list item are joined.
 */
internal fun markdownToAnnotated(markdown: String): AnnotatedString {
    // Join wrapped lines: a line continues the previous one unless it starts a new block.
    val blocks = mutableListOf<String>()
    for (raw in markdown.lines()) {
        val line = raw.trimEnd()
        val startsBlock = line.isBlank() || line.startsWith("#") ||
            line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ")
        if (startsBlock || blocks.isEmpty() || blocks.last().isBlank()) {
            blocks += line
        } else {
            blocks[blocks.lastIndex] = blocks.last() + " " + line.trim()
        }
    }

    return buildAnnotatedString {
        var first = true
        for (block in blocks) {
            if (block.isBlank()) continue
            if (!first) append('\n')
            first = false
            val trimmed = block.trimStart()
            when {
                trimmed.startsWith("#") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    appendInline(trimmed.trimStart('#').trim())
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    append("•  ")
                    appendInline(trimmed.substring(2).trim())
                }
                else -> appendInline(trimmed)
            }
        }
    }
}

private fun AnnotatedString.Builder.appendInline(text: String) {
    var pos = 0
    for (m in inline.findAll(text)) {
        append(text.substring(pos, m.range.first))
        val (bold, italic, code, link) = m.destructured
        when {
            bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendInline(bold) }
            italic.isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendInline(italic) }
            code.isNotEmpty() -> append(code)
            else -> append(link)
        }
        pos = m.range.last + 1
    }
    append(text.substring(pos))
}
