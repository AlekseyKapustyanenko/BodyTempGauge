package com.bodytempgage.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bodytempgage.app.R
import com.bodytempgage.app.update.UpdateManager
import com.bodytempgage.app.update.UpdateState

/** Release notes longer than this are cut; the full text is on the release page. */
private const val MAX_NOTES_CHARS = 2_000

/**
 * The "new version available" dialog and its download / failure follow-ups. Results of a
 * manual check that found nothing (or failed) are shown in Settings instead.
 */
@Composable
fun UpdateDialog(updates: UpdateManager) {
    val state by updates.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    when (val s = state) {
        is UpdateState.Available -> AlertDialog(
            onDismissRequest = { updates.later() },
            title = { Text(stringResource(R.string.update_available_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.update_available_text, s.release.version, updates.installedVersion))
                    val notes = s.release.notes.trim().let {
                        if (it.length > MAX_NOTES_CHARS) it.take(MAX_NOTES_CHARS) + "…" else it
                    }
                    if (notes.isNotEmpty()) {
                        Text(
                            text = notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .heightIn(max = 240.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { updates.install(s.release) }) {
                    Text(stringResource(R.string.update_install))
                }
            },
            // Two buttons in one slot: the dialog wraps them onto another line if needed.
            dismissButton = {
                TextButton(onClick = { updates.skip(s.release) }) {
                    Text(stringResource(R.string.update_skip))
                }
                TextButton(onClick = { updates.later() }) {
                    Text(stringResource(R.string.update_later))
                }
            },
        )

        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnClickOutside = false),
            title = { Text(stringResource(R.string.update_downloading, s.release.version)) },
            text = {
                val progress = s.progress
                if (progress != null) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { updates.dismiss() }) {
                    Text(stringResource(R.string.update_cancel))
                }
            },
        )

        is UpdateState.Failed -> {
            val release = s.release ?: return
            AlertDialog(
                onDismissRequest = { updates.dismiss() },
                title = { Text(stringResource(R.string.update_failed_title)) },
                text = { Text(stringResource(R.string.update_failed_text)) },
                confirmButton = {
                    TextButton(onClick = { updates.install(release) }) {
                        Text(stringResource(R.string.update_retry))
                    }
                },
                dismissButton = {
                    if (release.pageUrl.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                updates.dismiss()
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.pageUrl)))
                                }
                            },
                        ) {
                            Text(stringResource(R.string.update_open_page))
                        }
                    }
                    TextButton(onClick = { updates.dismiss() }) {
                        Text(stringResource(R.string.update_close))
                    }
                },
            )
        }

        is UpdateState.SignatureMismatch -> AlertDialog(
            onDismissRequest = { updates.dismiss() },
            title = { Text(stringResource(R.string.update_failed_title)) },
            text = { Text(stringResource(R.string.update_signature_mismatch, s.release.version)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        updates.dismiss()
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.release.pageUrl)))
                        }
                    },
                ) {
                    Text(stringResource(R.string.update_open_page))
                }
            },
            dismissButton = {
                TextButton(onClick = { updates.skip(s.release) }) {
                    Text(stringResource(R.string.update_skip))
                }
                TextButton(onClick = { updates.dismiss() }) {
                    Text(stringResource(R.string.update_close))
                }
            },
        )

        else -> Unit
    }
}
