package com.marcuspage.soundrecorder.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.marcuspage.soundrecorder.R
import com.marcuspage.soundrecorder.audio.AudioTrimmer
import com.marcuspage.soundrecorder.audio.PlaybackController
import com.marcuspage.soundrecorder.audio.RecorderEngine
import com.marcuspage.soundrecorder.audio.RecorderService
import com.marcuspage.soundrecorder.data.Recording
import com.marcuspage.soundrecorder.data.RecordingsRepository
import com.marcuspage.soundrecorder.data.SettingsStore
import com.marcuspage.soundrecorder.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Holds the screen state: the recordings list, playback progress, the theme
 * preference and any message that should surface as a snackbar.
 */
class RecorderViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = RecordingsRepository(application)
    private val settings = SettingsStore(application)
    private val playback = PlaybackController(application)

    val recorderState: StateFlow<RecorderEngine.State> = RecorderEngine.state
    val playbackState: StateFlow<PlaybackController.State> = playback.state
    val themeMode: StateFlow<ThemeMode> = settings.themeMode

    private val _recordings = MutableStateFlow<List<Recording>>(emptyList())
    val recordings: StateFlow<List<Recording>> = _recordings.asStateFlow()

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isTrimming = MutableStateFlow(false)
    val isTrimming: StateFlow<Boolean> = _isTrimming.asStateFlow()

    private val _messages = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val messages: SharedFlow<Int> = _messages.asSharedFlow()

    init {
        viewModelScope.launch { RecorderEngine.messages.collect { _messages.emit(it) } }
        viewModelScope.launch { playback.messages.collect { _messages.emit(it) } }
        // A finished (or discarded) recording changes what is on disk.
        viewModelScope.launch {
            RecorderEngine.state
                .map { it.status }
                .distinctUntilChanged()
                .collect { status ->
                    if (status == RecorderEngine.Status.IDLE) refreshRecordings()
                }
        }
        refreshRecordings()
    }

    fun refreshRecordings() {
        viewModelScope.launch {
            _recordings.value = repository.loadRecordings()
            _isLoading.value = false
        }
    }

    fun startRecording() {
        playback.stop()
        RecorderService.start(getApplication())
    }

    fun pauseRecording() = RecorderService.pause(getApplication())

    fun resumeRecording() = RecorderService.resume(getApplication())

    fun stopRecording() = RecorderService.stop(getApplication())

    fun togglePlayback(recording: Recording) = playback.toggle(recording.uri, recording.durationMs)

    fun delete(recording: Recording) {
        viewModelScope.launch {
            if (playback.state.value.uri == recording.uri) playback.stop()
            val deleted = repository.delete(recording.uri)
            if (!deleted) _messages.emit(R.string.error_delete_failed)
            refreshRecordings()
        }
    }

    fun rename(recording: Recording, newName: String) {
        val trimmedName = newName.trim()
        if (trimmedName.isEmpty() || trimmedName == recording.title) return
        viewModelScope.launch {
            val renamed = repository.rename(recording.uri, trimmedName)
            if (!renamed) _messages.emit(R.string.error_rename_failed)
            refreshRecordings()
        }
    }

    /** Writes the chosen range to a new file; the original is left untouched. */
    fun trim(recording: Recording, startMs: Long, endMs: Long) {
        if (_isTrimming.value) return
        // Set synchronously so the dialog can show its progress state at once.
        _isTrimming.value = true
        viewModelScope.launch {
            val trimmed = withContext(Dispatchers.IO) {
                AudioTrimmer(getApplication()).trim(recording, startMs, endMs)
            }
            _isTrimming.value = false
            if (trimmed == null) _messages.emit(R.string.error_trim_failed)
            refreshRecordings()
        }
    }

    fun setThemeMode(mode: ThemeMode) = settings.setThemeMode(mode)

    override fun onCleared() {
        playback.release()
    }
}
