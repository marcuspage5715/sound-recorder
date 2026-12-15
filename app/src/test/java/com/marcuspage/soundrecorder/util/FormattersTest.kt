package com.marcuspage.soundrecorder.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The recording timer, the notification text and every list row are rendered
 * through these helpers, so their boundaries are pinned down here.
 */
class FormattersTest {

    @Test
    fun `duration below one minute is zero padded`() {
        assertEquals("00:00", formatDuration(0L))
        assertEquals("00:00", formatDuration(999L))
        assertEquals("00:01", formatDuration(1_000L))
        assertEquals("00:59", formatDuration(59_999L))
    }

    @Test
    fun `duration rolls over to minutes and hours`() {
        assertEquals("01:00", formatDuration(60_000L))
        assertEquals("59:59", formatDuration(3_599_000L))
        assertEquals("1:00:00", formatDuration(3_600_000L))
        assertEquals("1:02:03", formatDuration(3_723_000L))
        assertEquals("10:00:00", formatDuration(36_000_000L))
    }

    @Test
    fun `negative duration is clamped instead of rendering a minus sign`() {
        assertEquals("00:00", formatDuration(-5_000L))
    }

    @Test
    fun `file sizes use the right unit at each boundary`() {
        assertEquals("512 B", formatFileSize(512L))
        assertEquals("1023 B", formatFileSize(1023L))
        assertEquals("1 KB", formatFileSize(1024L))
        assertEquals("1.0 MB", formatFileSize(1024L * 1024L))
        assertEquals("86.0 MB", formatFileSize(90_177_536L))
        assertEquals("1.00 GB", formatFileSize(1024L * 1024L * 1024L))
    }

    @Test
    fun `a one hour recording at the configured bitrate is about 86 MB`() {
        // 192 kbit/s * 3600 s = 691_200_000 bits = 86_400_000 bytes.
        val oneHourBytes = 192_000L * 3600L / 8L
        assertEquals("82.4 MB", formatFileSize(oneHourBytes))
    }

    @Test
    fun `date is formatted and never blank`() {
        val formatted = formatDate(1_760_000_000L)
        assertFalse(formatted.isBlank())
        assertFalse(formatted.contains("{"))
    }
}
