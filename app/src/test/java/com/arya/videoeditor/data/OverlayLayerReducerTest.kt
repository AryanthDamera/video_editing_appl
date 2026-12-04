package com.arya.videoeditor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayLayerReducerTest {
    private fun project(): EditorProject {
        val clip = VideoClip(
            id = "clip",
            sourceUri = "content://video",
            displayName = "video.mp4",
            sourceDurationMs = 10_000L
        )
        return reduceProject(EditorProject.empty(), EditorAction.ImportClips(listOf(clip)))
    }

    @Test
    fun addTextLayerUsesPlayheadAndClampsToProjectEnd() {
        val result = reduceProject(
            project(),
            EditorAction.AddTextLayer("title", "Hello", startTimelineMs = 8_000L, durationMs = 5_000L)
        )
        val layer = result.layers.single()
        assertEquals(8_000L, layer.startTimelineMs)
        assertEquals(10_000L, layer.endTimelineMs)
        assertEquals(OverlayType.TEXT, layer.type)
        assertEquals("title", result.selectedLayerId)
    }

    @Test
    fun moveLayerSnapsToHundredMillisecondsAndStaysInProject() {
        val withLayer = reduceProject(project(), EditorAction.AddTextLayer("title", "Hello", 1_000L, 2_000L))
        val moved = reduceProject(withLayer, EditorAction.MoveLayer("title", 7_951L))
        assertEquals(8_000L, moved.layers.single().startTimelineMs)
        assertEquals(10_000L, moved.layers.single().endTimelineMs)
    }

    @Test
    fun splitLayerAtPlayheadCreatesTwoAdjacentSegments() {
        val withLayer = reduceProject(project(), EditorAction.AddTextLayer("title", "Hello", 1_000L, 5_000L))
        val atSplit = reduceProject(withLayer, EditorAction.SetPlayhead(3_000L))
        val split = reduceProject(atSplit, EditorAction.SplitSelectedLayer("title-right"))
        assertEquals(2, split.layers.size)
        assertEquals(1_000L, split.layers[0].startTimelineMs)
        assertEquals(3_000L, split.layers[0].endTimelineMs)
        assertEquals(3_000L, split.layers[1].startTimelineMs)
        assertEquals(6_000L, split.layers[1].endTimelineMs)
        assertEquals("title-right", split.selectedLayerId)
    }

    @Test
    fun transformValuesAreClampedToSafeRanges() {
        val withLayer = reduceProject(project(), EditorAction.AddTextLayer("title", "Hello", 0L))
        val updated = reduceProject(
            withLayer,
            EditorAction.UpdateLayerTransform("title", 2f, -1f, 20f, 250f)
        ).layers.single()
        assertEquals(1f, updated.normalizedX)
        assertEquals(0f, updated.normalizedY)
        assertEquals(4f, updated.scale)
        assertEquals(180f, updated.rotationDegrees)
    }

    @Test
    fun trimmingVideoClampsOverlayEndAndRemovesLayersAfterNewEnd() {
        val withLayers = reduceProject(
            project(),
            EditorAction.AddTextLayer("kept", "Keep", 7_000L, 3_000L)
        )
        val withSecond = reduceProject(
            withLayers.copy(selectedLayerId = null),
            EditorAction.AddTextLayer("removed", "Remove", 9_000L, 1_000L)
        )
        val trimmed = reduceProject(
            withSecond,
            EditorAction.TrimClip("clip", 0L, 8_000L)
        )
        assertEquals(1, trimmed.layers.size)
        assertEquals("kept", trimmed.layers.single().id)
        assertEquals(8_000L, trimmed.layers.single().endTimelineMs)
        assertNull(trimmed.selectedLayerId)
    }

    @Test
    fun deleteSelectedLayerRemovesItAndClearsSelection() {
        val withLayer = reduceProject(project(), EditorAction.AddTextLayer("title", "Hello", 0L))
        val deleted = reduceProject(withLayer, EditorAction.DeleteSelectedLayer)
        assertTrue(deleted.layers.isEmpty())
        assertNull(deleted.selectedLayerId)
    }
}
