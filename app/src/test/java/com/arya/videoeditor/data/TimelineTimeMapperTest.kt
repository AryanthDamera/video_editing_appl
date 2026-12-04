package com.arya.videoeditor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimelineTimeMapperTest {
    private val first = VideoClip(
        id = "first",
        sourceUri = "content://first",
        displayName = "first.mp4",
        sourceDurationMs = 10_000L,
        trimStartMs = 2_000L,
        trimEndMs = 8_000L
    )
    private val second = VideoClip(
        id = "second",
        sourceUri = "content://second",
        displayName = "second.mp4",
        sourceDurationMs = 5_000L
    )

    @Test
    fun timelineMapsIntoTrimmedSourceRange() {
        val result = timelineToSourceTimeMs(listOf(first, second), 2_500L)
        assertEquals("first", result?.clip?.id)
        assertEquals(4_500L, result?.sourceTimeMs)
        assertEquals(2_500L, result?.localTimeMs)
    }

    @Test
    fun timelineMapsAcrossClipBoundary() {
        val result = timelineToSourceTimeMs(listOf(first, second), 7_000L)
        assertEquals("second", result?.clip?.id)
        assertEquals(1_000L, result?.sourceTimeMs)
    }

    @Test
    fun sourceMapsBackToTimeline() {
        assertEquals(3_500L, sourceToTimelineTimeMs(listOf(first, second), "first", 5_500L))
        assertEquals(7_000L, sourceToTimelineTimeMs(listOf(first, second), "second", 1_000L))
    }

    @Test
    fun sourceOutsideVisibleTrimReturnsNull() {
        assertNull(sourceToTimelineTimeMs(listOf(first, second), "first", 9_000L))
    }

    @Test
    fun timelineIsClampedToProjectEnd() {
        val result = timelineToSourceTimeMs(listOf(first, second), 99_000L)
        assertEquals("second", result?.clip?.id)
        assertEquals(5_000L, result?.sourceTimeMs)
    }

    @Test
    fun clipStartMappingIsContinuous() {
        assertEquals(6_000L, timelineStartForClip(listOf(first, second), 1))
    }
}
