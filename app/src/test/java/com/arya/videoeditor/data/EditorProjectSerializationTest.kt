package com.arya.videoeditor.data

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditorProjectSerializationTest {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Test
    fun projectRoundTripsWithClipsOverlaysAndTrackingSamples() {
        val project = EditorProject(
            id = "project-test",
            name = "Test edit",
            tracks = listOf(
                EditorTrack(
                    id = "video",
                    name = "Video",
                    kind = TrackKind.VIDEO,
                    clips = listOf(
                        VideoClip(
                            id = "clip-1",
                            sourceUri = "content://media/video/1",
                            displayName = "source.mp4",
                            sourceDurationMs = 12_000L,
                            trimStartMs = 1_000L,
                            trimEndMs = 10_000L,
                            volume = 0.7f
                        )
                    )
                ),
                EditorTrack(
                    id = "overlays",
                    name = "Overlays",
                    kind = TrackKind.OVERLAY,
                    layers = listOf(
                        OverlayLayer(
                            id = "layer-1",
                            name = "Title",
                            startTimelineMs = 500L,
                            endTimelineMs = 4_000L,
                            text = "Hello",
                            trackingClipId = "clip-1",
                            trackingSamples = listOf(TrackingSample(1_000L, 0.4f, 0.5f, 0.2f, 0.2f))
                        )
                    )
                )
            ),
            playheadMs = 2_000L
        )

        val decoded = json.decodeFromString<EditorProject>(json.encodeToString(project))

        assertEquals(project, decoded)
    }

    @Test
    fun olderProjectWithoutNewTrackingFieldsUsesSafeDefaults() {
        val legacy = """{"id":"legacy-project","name":"Old project","tracks":[{"id":"overlays","name":"Overlays","kind":"OVERLAY","layers":[{"name":"Legacy title","startTimelineMs":0,"endTimelineMs":1000}]}]}"""

        val decoded = json.decodeFromString<EditorProject>(legacy)

        assertEquals("legacy-project", decoded.id)
        assertNull(decoded.layers.firstOrNull()?.trackingClipId)
        assertEquals(emptyList<TrackingSample>(), decoded.layers.first().trackingSamples)
    }
}