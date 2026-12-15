package com.marcuspage.soundrecorder.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.marcuspage.soundrecorder.data.Recording
import com.marcuspage.soundrecorder.data.RecordingsRepository
import java.nio.ByteBuffer

/**
 * Cuts a section out of a recording without re-encoding.
 *
 * `MediaExtractor` reads the encoded AAC samples and `MediaMuxer` writes the
 * ones inside the chosen range into a new MP4 container. Because the samples
 * are copied byte for byte, the result is bit-identical to the original inside
 * the range, the operation is fast even on hour-long files, and no quality is
 * lost. The source file is never modified.
 */
class AudioTrimmer(private val context: Context) {

    /**
     * Writes the section between [startMs] and [endMs] of [source] into a new
     * recording and returns its URI, or null if the cut could not be made.
     */
    fun trim(source: Recording, startMs: Long, endMs: Long): Uri? {
        if (endMs - startMs < MIN_LENGTH_MS) return null

        val repository = RecordingsRepository(context)
        val outputUri = repository.createPendingRecording("${source.title} (trimmed)")
            ?: return null

        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        var outputDescriptor: ParcelFileDescriptor? = null

        try {
            extractor = MediaExtractor().apply { setDataSource(context, source.uri, null) }

            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: return null.also { repository.deleteBlocking(outputUri) }

            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)

            outputDescriptor = context.contentResolver.openFileDescriptor(outputUri, "rw")
                ?: return null.also { repository.deleteBlocking(outputUri) }

            muxer = MediaMuxer(
                outputDescriptor.fileDescriptor,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )
            val outputTrack = muxer.addTrack(format)
            muxer.start()

            val startUs = startMs * 1000L
            val endUs = endMs * 1000L

            // Audio frames are independent, so seeking to the previous sync
            // point and dropping the samples before the cut is safe.
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val bufferSize = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                DEFAULT_BUFFER_SIZE
            }
            val buffer = ByteBuffer.allocate(bufferSize.coerceAtLeast(DEFAULT_BUFFER_SIZE))
            val bufferInfo = MediaCodec.BufferInfo()

            // The muxer expects presentation times to start at zero.
            var offsetUs = -1L
            var samplesWritten = 0

            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break

                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0L || sampleTimeUs >= endUs) break

                if (sampleTimeUs >= startUs) {
                    if (offsetUs < 0L) offsetUs = sampleTimeUs
                    // MediaExtractor and MediaCodec use different flag types
                    // for the same meaning, so translate rather than copy.
                    val bufferFlags =
                        if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else {
                            0
                        }
                    bufferInfo.set(0, size, sampleTimeUs - offsetUs, bufferFlags)
                    muxer.writeSampleData(outputTrack, buffer, bufferInfo)
                    samplesWritten++
                }
                if (!extractor.advance()) break
            }

            if (samplesWritten == 0) {
                muxer.stop()
                runCatching { muxer.release() }
                muxer = null
                runCatching { outputDescriptor.close() }
                outputDescriptor = null
                repository.deleteBlocking(outputUri)
                return null
            }

            muxer.stop()
            muxer.release()
            muxer = null
            outputDescriptor.close()
            outputDescriptor = null
            extractor.release()
            extractor = null

            repository.finalizeRecording(outputUri)
            return outputUri
        } catch (exception: Exception) {
            runCatching { muxer?.release() }
            runCatching { outputDescriptor?.close() }
            runCatching { extractor?.release() }
            repository.deleteBlocking(outputUri)
            return null
        }
    }

    private companion object {
        /** Anything shorter than this is not worth a separate file. */
        const val MIN_LENGTH_MS = 500L
        const val DEFAULT_BUFFER_SIZE = 64 * 1024
    }
}
