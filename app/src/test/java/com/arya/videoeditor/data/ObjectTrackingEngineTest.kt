package com.arya.videoeditor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObjectTrackingEngineTest {
    @Test
    fun positionAtInterpolatesBetweenTrackingSamplesInSourceTime() {
        val layer = OverlayLayer(
            id = "overlay",
            name = "Title",
            startTimelineMs = 0L,
            endTimelineMs = 5_000L,
            trackingClipId = "clip-a",
            trackingSamples = listOf(
                TrackingSample(1_000L, 0.2f, 0.3f, 0.2f, 0.2f),
                TrackingSample(2_000L, 0.6f, 0.7f, 0.2f, 0.2f)
            )
        )

        val position = positionAt(layer, "clip-a", 1_500L)

        assertEquals(0.4f, position!!.normalizedX, 0.0001f)
        assertEquals(0.5f, position.normalizedY, 0.0001f)
    }

    @Test
    fun positionAtDoesNotApplyTrackingFromAnotherSourceClip() {
        val layer = OverlayLayer(
            id = "overlay",
            name = "Title",
            startTimelineMs = 0L,
            endTimelineMs = 5_000L,
            trackingClipId = "clip-a",
            trackingSamples = listOf(TrackingSample(1_000L, 0.2f, 0.3f, 0.2f, 0.2f))
        )

        assertNull(positionAt(layer, "clip-b", 1_000L))
    }

    @Test
    fun lostTrackingSamplesAreSkippedWhenInterpolating() {
        val layer = OverlayLayer(
            id = "overlay",
            name = "Title",
            startTimelineMs = 0L,
            endTimelineMs = 5_000L,
            trackingClipId = "clip-a",
            trackingSamples = listOf(
                TrackingSample(1_000L, 0.2f, 0.3f, 0.2f, 0.2f),
                TrackingSample(1_500L, 0.9f, 0.9f, 0.2f, 0.2f, lost = true),
                TrackingSample(2_000L, 0.6f, 0.7f, 0.2f, 0.2f)
            )
        )

        val position = positionAt(layer, "clip-a", 1_500L)

        assertEquals(0.4f, position!!.normalizedX, 0.0001f)
        assertEquals(0.5f, position.normalizedY, 0.0001f)
    }
}
