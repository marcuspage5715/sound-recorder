package com.marcuspage.soundrecorder.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.marcuspage.soundrecorder.R
import com.marcuspage.soundrecorder.data.Recording
import com.marcuspage.soundrecorder.util.formatDuration

/** Picks the part of a recording to keep; the cut is written as a new file. */
@Composable
fun TrimDialog(
    recording: Recording,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (startMs: Long, endMs: Long) -> Unit,
) {
    val durationMs = recording.durationMs.coerceAtLeast(MIN_DURATION_MS)
    var selection by remember(recording.uri) {
        mutableStateOf(0f..durationMs.toFloat())
    }

    val startMs = selection.start.toLong()
    val endMs = selection.endInclusive.toLong()
    val selectionIsValid = endMs - startMs >= MIN_SELECTION_MS

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(text = stringResource(R.string.trim_dialog_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = recording.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )

                // The value-based overload is deprecated in favour of
                // RangeSliderState, but it is the one whose gesture handling is
                // verified on device; the state overload is a follow-up.
                @Suppress("DEPRECATION")
                RangeSlider(
                    value = selection,
                    onValueChange = { selection = it },
                    valueRange = 0f..durationMs.toFloat(),
                    enabled = !isSaving,
                    modifier = Modifier.padding(top = 12.dp),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LabeledTime(label = stringResource(R.string.trim_start), value = startMs)
                    LabeledTime(label = stringResource(R.string.trim_end), value = endMs)
                    LabeledTime(
                        label = stringResource(R.string.trim_length),
                        value = (endMs - startMs).coerceAtLeast(0L),
                    )
                }

                Text(
                    text = stringResource(R.string.trim_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )

                if (isSaving) {
                    Row(
                        modifier = Modifier.padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.trim_saving),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(startMs, endMs) },
                enabled = selectionIsValid && !isSaving,
            ) {
                Text(text = stringResource(R.string.trim_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text(text = stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun LabeledTime(label: String, value: Long) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = formatDuration(value),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private const val MIN_DURATION_MS = 1_000L
private const val MIN_SELECTION_MS = 500L
