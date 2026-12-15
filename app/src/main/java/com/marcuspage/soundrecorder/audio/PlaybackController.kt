package com.marcuspage.soundrecorder.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import com.marcuspage.soundrecorder.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Plays one recording at a time and reports progress to the UI.
 *
 * A single [MediaPlayer] is reused; switching to another recording releases the
 * previous one so only one file is ever open.
 */
class PlaybackController(context: Context) {

    data class State(
        val uri: Uri? = null,
        val isPlaying: Boolean = false,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
    ) {
        val progress: Float
            get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val messages: SharedFlow<Int> = _messages.asSharedFlow()

    private var player: MediaPlayer? = null
    private var progressJob: Job? = null

    /** Starts, pauses or resumes [uri] depending on what is currently playing. */
    fun toggle(uri: Uri, durationHintMs: Long) {
        val current = player
        if (current != null && _state.value.uri == uri) {
            if (current.isPlaying) {
                current.pause()
                stopProgressUpdates()
                _state.update { it.copy(isPlaying = false) }
            } else {
                current.start()
                startProgressUpdates()
                _state.update { it.copy(isPlaying = true) }
            }
            return
        }
        play(uri, durationHintMs)
    }

    fun stop() {
        releasePlayer()
        _state.value = State()
    }

    fun release() {
        releasePlayer()
        scope.cancel()
    }

    private fun play(uri: Uri, durationHintMs: Long) {
        releasePlayer()
        val newPlayer = MediaPlayer()
        try {
            newPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            newPlayer.setDataSource(appContext, uri)
            newPlayer.setOnCompletionListener {
                stopProgressUpdates()
                _state.update { it.copy(isPlaying = false, positionMs = it.durationMs) }
            }
            newPlayer.setOnErrorListener { _, _, _ ->
                handleFailure(newPlayer)
                true
            }
            newPlayer.prepare()
            newPlayer.start()
        } catch (exception: Exception) {
            runCatching { newPlayer.release() }
            _state.value = State()
            _messages.tryEmit(R.string.error_playback_failed)
            return
        }

        player = newPlayer
        val durationMs = newPlayer.duration.takeIf { it > 0 }?.toLong() ?: durationHintMs
        _state.value = State(uri = uri, isPlaying = true, positionMs = 0L, durationMs = durationMs)
        startProgressUpdates()
    }

    private fun handleFailure(failedPlayer: MediaPlayer) {
        if (player === failedPlayer) {
            releasePlayer()
            _state.value = State()
        } else {
            runCatching { failedPlayer.release() }
        }
        _messages.tryEmit(R.string.error_playback_failed)
    }

    private fun startProgressUpdates() {
        stopProgressUpdates()
        progressJob = scope.launch {
            while (true) {
                delay(PROGRESS_INTERVAL_MS)
                val active = player ?: break
                val position = runCatching { active.currentPosition.toLong() }.getOrDefault(0L)
                _state.update { it.copy(positionMs = position) }
            }
        }
    }

    private fun stopProgressUpdates() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun releasePlayer() {
        stopProgressUpdates()
        runCatching { player?.release() }
        player = null
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 250L
    }
}
