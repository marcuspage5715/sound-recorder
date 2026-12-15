package com.marcuspage.soundrecorder.audio

import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.annotation.StringRes
import com.marcuspage.soundrecorder.R
import com.marcuspage.soundrecorder.data.RecordingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
 * Owns the [MediaRecorder] and exposes the current recording as a [StateFlow].
 *
 * This is a process-wide singleton so the foreground service that keeps the
 * recording alive and the activity that draws the UI always read the same
 * state, even after the activity is recreated.
 */
object RecorderEngine {

    enum class Status { IDLE, RECORDING, PAUSED }

    data class State(
        val status: Status = Status.IDLE,
        val elapsedMs: Long = 0L,
        val amplitude: Float = 0f,
    ) {
        val isActive: Boolean get() = status != Status.IDLE
        val isPaused: Boolean get() = status == Status.PAUSED
    }

    /**
     * 48 kHz mono AAC-LC at 192 kbit/s in an MP4 container (`.m4a`). This is
     * transparent for speech and music, is playable on every platform, and
     * costs roughly 86 MB per hour, so long recordings stay manageable.
     */
    private const val SAMPLE_RATE_HZ = 48_000
    private const val BIT_RATE = 192_000
    private const val TICK_INTERVAL_MS = 100L
    private const val MAX_AMPLITUDE = 32_767f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val messages: SharedFlow<Int> = _messages.asSharedFlow()

    // Written under the synchronized methods below and read by the ticker
    // coroutine on a background dispatcher, so they must be volatile.
    @Volatile
    private var recorder: MediaRecorder? = null
    private var outputDescriptor: ParcelFileDescriptor? = null
    private var outputUri: Uri? = null
    private var ticker: Job? = null
    @Volatile
    private var segmentStartedAt = 0L
    @Volatile
    private var accumulatedMs = 0L

    /** Starts a new recording. Returns false if the microphone could not be opened. */
    @Synchronized
    fun start(context: Context): Boolean {
        if (_state.value.isActive) return false

        val repository = RecordingsRepository(context)
        val uri = repository.createPendingRecording()
        if (uri == null) {
            postMessage(R.string.error_cannot_create_file)
            return false
        }

        val descriptor = runCatching {
            context.contentResolver.openFileDescriptor(uri, "rw")
        }.getOrNull()
        if (descriptor == null) {
            repository.deleteBlocking(uri)
            postMessage(R.string.error_cannot_create_file)
            return false
        }

        val newRecorder = MediaRecorder(context)
        val prepared = runCatching {
            newRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(BIT_RATE)
                setAudioSamplingRate(SAMPLE_RATE_HZ)
                setOutputFile(descriptor.fileDescriptor)
                prepare()
                start()
            }
        }.isSuccess

        if (!prepared) {
            runCatching { newRecorder.release() }
            runCatching { descriptor.close() }
            repository.deleteBlocking(uri)
            postMessage(R.string.error_cannot_start)
            return false
        }

        this.recorder = newRecorder
        this.outputDescriptor = descriptor
        this.outputUri = uri
        segmentStartedAt = SystemClock.elapsedRealtime()
        accumulatedMs = 0L
        _state.value = State(status = Status.RECORDING)
        startTicker()
        return true
    }

    @Synchronized
    fun pause() {
        if (_state.value.status != Status.RECORDING) return
        if (runCatching { recorder?.pause() }.isFailure) return
        accumulatedMs += SystemClock.elapsedRealtime() - segmentStartedAt
        stopTicker()
        _state.update {
            it.copy(status = Status.PAUSED, elapsedMs = accumulatedMs, amplitude = 0f)
        }
    }

    @Synchronized
    fun resume() {
        if (_state.value.status != Status.PAUSED) return
        if (runCatching { recorder?.resume() }.isFailure) return
        segmentStartedAt = SystemClock.elapsedRealtime()
        _state.update { it.copy(status = Status.RECORDING) }
        startTicker()
    }

    /**
     * Stops the recording and publishes it. Returns the MediaStore URI of the
     * saved file, or null when nothing usable was captured.
     */
    @Synchronized
    fun stop(context: Context): Uri? {
        val active = recorder ?: return null
        recorder = null
        stopTicker()

        val stoppedCleanly = runCatching { active.stop() }.isSuccess
        runCatching { active.release() }
        runCatching { outputDescriptor?.close() }
        outputDescriptor = null

        val uri = outputUri
        val repository = RecordingsRepository(context)
        outputUri = null
        segmentStartedAt = 0L
        accumulatedMs = 0L

        var savedUri: Uri? = null
        when {
            uri == null -> Unit
            !stoppedCleanly -> {
                // MediaRecorder.stop() throws when no audio was written; the
                // half-written row must not be left behind.
                repository.deleteBlocking(uri)
                postMessage(R.string.error_recording_too_short)
            }
            else -> {
                repository.finalizeRecording(uri)
                savedUri = uri
            }
        }

        // Emitted last on purpose: the UI reloads the list when it sees IDLE,
        // and a recording that is still marked pending is filtered out of that
        // query, so publishing the row has to happen first.
        _state.value = State()
        return savedUri
    }

    fun postMessage(@StringRes messageRes: Int) {
        _messages.tryEmit(messageRes)
    }

    private fun startTicker() {
        stopTicker()
        ticker = scope.launch {
            while (true) {
                delay(TICK_INTERVAL_MS)
                val active = recorder ?: break
                val elapsedMs = accumulatedMs + (SystemClock.elapsedRealtime() - segmentStartedAt)
                val amplitude =
                    (runCatching { active.maxAmplitude }.getOrDefault(0) / MAX_AMPLITUDE)
                        .coerceIn(0f, 1f)
                _state.update { it.copy(elapsedMs = elapsedMs, amplitude = amplitude) }
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }
}
