package com.marcuspage.soundrecorder.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marcuspage.soundrecorder.R
import com.marcuspage.soundrecorder.audio.PlaybackController
import com.marcuspage.soundrecorder.audio.RecorderEngine
import com.marcuspage.soundrecorder.data.Recording
import com.marcuspage.soundrecorder.data.ThemeMode
import com.marcuspage.soundrecorder.ui.theme.RecordRed
import com.marcuspage.soundrecorder.util.formatDate
import com.marcuspage.soundrecorder.util.formatDuration
import com.marcuspage.soundrecorder.util.formatFileSize

/**
 * The whole app UI: a recording control panel on top, the list of saved
 * recordings below, and a theme switch in the app bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecorderScreen(
    viewModel: RecorderViewModel,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val recorderState by viewModel.recorderState.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val isTrimming by viewModel.isTrimming.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var microphoneGranted by remember { mutableStateOf(context.hasMicrophonePermission()) }
    var renameTarget by remember { mutableStateOf<Recording?>(null) }
    var deleteTarget by remember { mutableStateOf<Recording?>(null) }
    var trimTarget by remember { mutableStateOf<Recording?>(null) }
    var trimRequested by remember { mutableStateOf(false) }
    var showExitDialog by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val granted = results[Manifest.permission.RECORD_AUDIO] == true
        microphoneGranted = granted
        if (granted) viewModel.startRecording()
    }

    // Permission can also be granted (or revoked) in system settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        microphoneGranted = context.hasMicrophonePermission()
        viewModel.refreshRecordings()
    }

    LaunchedEffect(resources) {
        viewModel.messages.collect { messageRes ->
            snackbarHostState.showSnackbar(resources.getString(messageRes))
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            RecorderTopBar(
                themeMode = themeMode,
                onThemeSelected = viewModel::setThemeMode,
                onExit = {
                    // Leaving the screen never stops a recording: the service
                    // keeps capturing until STOP is pressed.
                    if (recorderState.isActive) showExitDialog = true else onExit()
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
        ) {
            RecorderControls(
                state = recorderState,
                microphoneGranted = microphoneGranted,
                onRecord = {
                    if (microphoneGranted) {
                        viewModel.startRecording()
                    } else {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.RECORD_AUDIO,
                                Manifest.permission.POST_NOTIFICATIONS,
                            ),
                        )
                    }
                },
                onPause = viewModel::pauseRecording,
                onResume = viewModel::resumeRecording,
                onStop = viewModel::stopRecording,
            )

            HorizontalDivider()

            RecordingsSection(
                recordings = recordings,
                isLoading = isLoading,
                playbackState = playbackState,
                onPlayToggle = viewModel::togglePlayback,
                onTrim = { trimTarget = it },
                onRename = { renameTarget = it },
                onShare = { context.shareRecording(it) },
                onDelete = { deleteTarget = it },
            )
        }
    }

    renameTarget?.let { target ->
        RenameDialog(
            initialName = target.title,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                viewModel.rename(target, newName)
                renameTarget = null
            },
        )
    }

    deleteTarget?.let { target ->
        DeleteDialog(
            recording = target,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                viewModel.delete(target)
                deleteTarget = null
            },
        )
    }

    trimTarget?.let { target ->
        TrimDialog(
            recording = target,
            isSaving = isTrimming,
            onDismiss = { if (!isTrimming) trimTarget = null },
            onConfirm = { startMs, endMs ->
                trimRequested = true
                viewModel.trim(target, startMs, endMs)
            },
        )
    }

    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            title = { Text(text = stringResource(R.string.exit_dialog_title)) },
            text = { Text(text = stringResource(R.string.exit_dialog_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExitDialog = false
                        onExit()
                    },
                ) {
                    Text(text = stringResource(R.string.exit_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showExitDialog = false }) {
                    Text(text = stringResource(R.string.action_cancel))
                }
            },
        )
    }

    // Keep the dialog (and its progress row) up until the cut is written.
    LaunchedEffect(isTrimming, trimRequested) {
        if (trimRequested && !isTrimming) {
            trimTarget = null
            trimRequested = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecorderTopBar(
    themeMode: ThemeMode,
    onThemeSelected: (ThemeMode) -> Unit,
    onExit: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var exitMenuExpanded by remember { mutableStateOf(false) }

    TopAppBar(
        title = { Text(text = stringResource(R.string.app_name)) },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
        ),
        actions = {
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_theme),
                        contentDescription = stringResource(R.string.action_theme),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    ThemeMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(text = stringResource(mode.labelRes())) },
                            onClick = {
                                onThemeSelected(mode)
                                menuExpanded = false
                            },
                            trailingIcon = {
                                if (mode == themeMode) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_check),
                                        contentDescription = null,
                                    )
                                }
                            },
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { exitMenuExpanded = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = stringResource(R.string.action_more),
                    )
                }
                DropdownMenu(
                    expanded = exitMenuExpanded,
                    onDismissRequest = { exitMenuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(text = stringResource(R.string.exit_action)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_exit),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            exitMenuExpanded = false
                            onExit()
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun RecorderControls(
    state: RecorderEngine.State,
    microphoneGranted: Boolean,
    onRecord: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = formatDuration(state.elapsedMs),
            style = MaterialTheme.typography.displayMedium.copy(fontFamily = FontFamily.Monospace),
            color = if (state.isActive) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = stringResource(
                when (state.status) {
                    RecorderEngine.Status.RECORDING -> R.string.status_recording
                    RecorderEngine.Status.PAUSED -> R.string.status_paused
                    RecorderEngine.Status.IDLE -> R.string.status_idle
                },
            ),
            style = MaterialTheme.typography.labelLarge,
            color = if (state.status == RecorderEngine.Status.RECORDING) {
                RecordRed
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )

        Spacer(modifier = Modifier.height(20.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            if (state.isActive) {
                IconButton(
                    onClick = { if (state.isPaused) onResume() else onPause() },
                    modifier = Modifier.size(56.dp),
                ) {
                    Icon(
                        painter = painterResource(
                            if (state.isPaused) R.drawable.ic_play else R.drawable.ic_pause,
                        ),
                        contentDescription = stringResource(
                            if (state.isPaused) R.string.action_resume else R.string.action_pause,
                        ),
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            RecordButton(state = state, onClick = { if (state.isActive) onStop() else onRecord() })
        }

        if (!microphoneGranted) {
            Spacer(modifier = Modifier.height(20.dp))
            PermissionCard(onRequest = onRecord)
        }
    }
}

@Composable
private fun RecordButton(
    state: RecorderEngine.State,
    onClick: () -> Unit,
) {
    val pulse by animateFloatAsState(
        targetValue = if (state.status == RecorderEngine.Status.RECORDING) {
            1f + state.amplitude * 0.12f
        } else {
            1f
        },
        label = "recordButtonPulse",
    )

    FilledIconButton(
        onClick = onClick,
        modifier = Modifier
            .size(88.dp)
            .graphicsLayer {
                scaleX = pulse
                scaleY = pulse
            },
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = if (state.isActive) MaterialTheme.colorScheme.error else RecordRed,
            contentColor = Color.White,
        ),
    ) {
        Icon(
            painter = painterResource(if (state.isActive) R.drawable.ic_stop else R.drawable.ic_mic),
            contentDescription = stringResource(
                if (state.isActive) R.string.action_stop else R.string.action_record,
            ),
            modifier = Modifier.size(36.dp),
        )
    }
}

@Composable
private fun PermissionCard(onRequest: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_mic_off),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = stringResource(R.string.permission_title),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.permission_body),
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(onClick = onRequest) {
                Text(text = stringResource(R.string.permission_action))
            }
        }
    }
}

@Composable
private fun RecordingsSection(
    recordings: List<Recording>,
    isLoading: Boolean,
    playbackState: PlaybackController.State,
    onPlayToggle: (Recording) -> Unit,
    onTrim: (Recording) -> Unit,
    onRename: (Recording) -> Unit,
    onShare: (Recording) -> Unit,
    onDelete: (Recording) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.recordings_heading),
                style = MaterialTheme.typography.titleMedium,
            )
            if (recordings.isNotEmpty()) {
                Text(
                    text = pluralStringResource(
                        R.plurals.recordings_count,
                        recordings.size,
                        recordings.size,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        when {
            recordings.isNotEmpty() -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(items = recordings, key = { it.uri.toString() }) { recording ->
                    RecordingRow(
                        recording = recording,
                        isPlaying = playbackState.uri == recording.uri && playbackState.isPlaying,
                        progress = if (playbackState.uri == recording.uri) {
                            playbackState.progress
                        } else {
                            0f
                        },
                        onPlayToggle = { onPlayToggle(recording) },
                        onTrim = { onTrim(recording) },
                        onRename = { onRename(recording) },
                        onShare = { onShare(recording) },
                        onDelete = { onDelete(recording) },
                    )
                }
            }

            isLoading -> Unit

            else -> EmptyState()
        }
    }
}

@Composable
private fun RecordingRow(
    recording: Recording,
    isPlaying: Boolean,
    progress: Float,
    onPlayToggle: () -> Unit,
    onTrim: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    ListItem(
        supportingContent = {
            Column {
                Text(
                    text = stringResource(
                        R.string.recording_details,
                        formatDuration(recording.durationMs),
                        formatFileSize(recording.sizeBytes),
                        formatDate(recording.dateAddedSeconds),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (progress > 0f) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                }
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPlayToggle) {
                    Icon(
                        painter = painterResource(
                            if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                        ),
                        contentDescription = stringResource(
                            if (isPlaying) R.string.pause_playback else R.string.play_recording,
                        ),
                    )
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_more_vert),
                            contentDescription = stringResource(R.string.action_more),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.action_rename)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_edit),
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.trim_action)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_trim),
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onTrim()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.action_share)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_share),
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onShare()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.action_delete)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_delete),
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }
        },
    ) {
        Text(
            text = recording.title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_mic),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.empty_title),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun RenameDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.rename_dialog_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(text = stringResource(R.string.rename_dialog_label)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank(),
            ) {
                Text(text = stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun DeleteDialog(
    recording: Recording,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.delete_dialog_title)) },
        text = { Text(text = stringResource(R.string.delete_dialog_body, recording.title)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.delete_confirm),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_cancel))
            }
        },
    )
}

private fun ThemeMode.labelRes(): Int = when (this) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}

private fun Context.hasMicrophonePermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

private fun Context.shareRecording(recording: Recording) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "audio/mp4"
        putExtra(Intent.EXTRA_STREAM, recording.uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    startActivity(Intent.createChooser(intent, getString(R.string.action_share)))
}
