package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ProjectJsonCodec
import com.example.export.VideoExporter
import com.example.model.AspectRatioPreset
import com.example.model.ColorFilterPreset
import com.example.model.EffectPreset
import com.example.model.MaskShape
import com.example.utils.createStarterDemoProject
import com.example.utils.generateSrtContent
import com.example.viewmodel.StudioViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StudioViewModelRobolectricTest {

    @Test
    fun project_json_codec_round_trips_all_editor_fields() {
        val original = createStarterDemoProject().let { proj ->
            proj.copy(
                clips = proj.clips.mapIndexed { idx, clip ->
                    if (idx == 0) clip.copy(
                        effect = EffectPreset.GLOW,
                        colorFilter = ColorFilterPreset.NOIR,
                        mask = clip.mask.copy(shape = MaskShape.CIRCLE),
                        chromaKey = clip.chromaKey.copy(enabled = true)
                    ) else clip
                }
            )
        }
        val encoded = ProjectJsonCodec.encodeProject(original)
        val decoded = ProjectJsonCodec.decodeProject(encoded)

        assertEquals(original.id, decoded.id)
        assertEquals(original.name, decoded.name)
        assertEquals(original.tracks.size, decoded.tracks.size)
        assertEquals(original.mediaAssets.size, decoded.mediaAssets.size)
        assertEquals(original.clips.size, decoded.clips.size)
        assertEquals(EffectPreset.GLOW, decoded.clips.first().effect)
        assertEquals(ColorFilterPreset.NOIR, decoded.clips.first().colorFilter)
        assertEquals(MaskShape.CIRCLE, decoded.clips.first().mask.shape)
        assertTrue(decoded.clips.first().chromaKey.enabled)
        assertTrue(decoded.clips.any { it.text?.rtl == true })
    }

    @Test
    fun viewmodel_editing_split_duplicate_delete_undo_redo_and_keyframes() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = StudioViewModel(app)
        val demo = createStarterDemoProject()

        vm.openProject(demo)
        assertEquals(demo.id, vm.activeProject.value?.id)
        val initialCount = vm.activeProject.value!!.clips.size

        // Add Urdu caption
        vm.addTextClip("سلام دنیا", rtl = true)
        assertEquals(initialCount + 1, vm.activeProject.value!!.clips.size)
        val addedCaption = vm.getSelectedClip()
        assertNotNull(addedCaption)
        assertTrue(addedCaption!!.text!!.rtl)

        // Undo / Redo
        assertTrue(vm.canUndo.value)
        vm.undo()
        assertEquals(initialCount, vm.activeProject.value!!.clips.size)
        assertTrue(vm.canRedo.value)
        vm.redo()
        assertEquals(initialCount + 1, vm.activeProject.value!!.clips.size)

        // Split first video clip at 2.5s
        vm.selectClip("clip_v1")
        vm.seekTo(2.5f)
        vm.splitSelectedOrActiveAtPlayhead()
        assertEquals(initialCount + 2, vm.activeProject.value!!.clips.size)

        // Keyframe add & clear
        vm.addKeyframeAtPlayhead()
        assertFalse(vm.getSelectedClip()!!.keyframes.isEmpty)
        vm.clearSelectedKeyframes()
        assertTrue(vm.getSelectedClip()!!.keyframes.isEmpty)

        // Duplicate & Delete
        val beforeDup = vm.activeProject.value!!.clips.size
        vm.duplicateSelectedClip()
        assertEquals(beforeDup + 1, vm.activeProject.value!!.clips.size)
        vm.deleteSelectedClip()
        assertEquals(beforeDup, vm.activeProject.value!!.clips.size)

        // Track controls
        vm.toggleTrackMute("track_audio")
        assertTrue(vm.activeProject.value!!.tracks.first { it.id == "track_audio" }.muted)
        vm.toggleTrackLock("track_video")
        assertTrue(vm.activeProject.value!!.tracks.first { it.id == "track_video" }.locked)

        // Aspect ratio change
        vm.setAspectRatio(AspectRatioPreset.PORTRAIT_9_16)
        assertEquals(AspectRatioPreset.PORTRAIT_9_16, vm.activeProject.value!!.settings.aspectRatio)
    }

    @Test
    fun exporter_writes_real_srt_and_json_files_to_cache() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val demo = createStarterDemoProject()
        val srt = generateSrtContent(demo.clips)
        val srtFile = VideoExporter.exportSrtFile(context, demo.name, srt)
        assertTrue(srtFile.exists())
        assertTrue(srtFile.readText(Charsets.UTF_8).contains("SALMAN AI VIDEO STUDIO"))
        assertTrue(srtFile.readText(Charsets.UTF_8).contains("اے آئی سے شاندار ویڈیوز بنائیں"))

        val jsonFile = VideoExporter.exportJsonFile(context, demo.name, ProjectJsonCodec.encodeProject(demo))
        assertTrue(jsonFile.exists())
        val roundTripped = ProjectJsonCodec.decodeProject(jsonFile.readText(Charsets.UTF_8))
        assertEquals(demo.name, roundTripped.name)
    }

    @Test
    fun multi_video_import_copies_unique_internal_files_in_order() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = StudioViewModel(app)

        // Start with a fresh empty project
        val emptyProject = createStarterDemoProject().copy(
            id = "multi_import_test",
            name = "Multi Import Test",
            mediaAssets = emptyList(),
            clips = emptyList()
        )
        vm.openProject(emptyProject)

        // Create 3 distinct temporary video source files with distinct content
        val srcFiles = listOf("video_one.mp4", "video_two.mp4", "video_three.mp4").mapIndexed { idx, name ->
            java.io.File(app.cacheDir, name).apply {
                writeBytes("FAKE_VIDEO_PAYLOAD_${idx + 1}_UNIQUE_DATA".toByteArray(Charsets.UTF_8))
            }
        }
        val uris = srcFiles.map { android.net.Uri.fromFile(it) }

        val job = vm.importMediaUris(uris, com.example.model.MediaKind.VIDEO)
        val deadline = System.currentTimeMillis() + 15_000L
        while (!job.isCompleted && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue("importMediaUris should finish within timeout", job.isCompleted)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        val project = vm.activeProject.value!!
        assertEquals(3, project.mediaAssets.size)
        assertEquals(3, project.clips.size)

        // Unique asset IDs, unique clip IDs, and unique copied internal URIs
        assertEquals(3, project.mediaAssets.map { it.id }.toSet().size)
        assertEquals(3, project.clips.map { it.id }.toSet().size)
        assertEquals(3, project.mediaAssets.map { it.uriString }.toSet().size)

        // Every imported file exists inside app.filesDir/media with its own distinct payload in exact order
        val expectedMediaDir = java.io.File(app.filesDir, "media").absolutePath
        project.mediaAssets.forEachIndexed { idx, asset ->
            assertEquals(srcFiles[idx].name, asset.name)
            val parsed = android.net.Uri.parse(asset.uriString)
            assertEquals("file", parsed.scheme)
            val copiedFile = java.io.File(parsed.path!!)
            assertTrue("Copied file must exist: ${copiedFile.absolutePath}", copiedFile.exists())
            assertTrue("Copied file must live in internal media dir", copiedFile.absolutePath.startsWith(expectedMediaDir))
            val content = copiedFile.readText(Charsets.UTF_8)
            assertEquals("FAKE_VIDEO_PAYLOAD_${idx + 1}_UNIQUE_DATA", content)
        }

        // Clips must be mapped to assets 1->2->3 sequentially with zero overlap
        val orderedClips = project.clips.sortedBy { it.startTime }
        for (i in 0 until 3) {
            assertEquals(project.mediaAssets[i].id, orderedClips[i].assetId)
            if (i > 0) {
                assertEquals(orderedClips[i - 1].endTime, orderedClips[i].startTime, 0.001f)
            }
        }
        assertEquals(0f, orderedClips[0].startTime, 0.001f)

        // Undo reverts the entire 3-clip import batch in one step
        assertTrue(vm.canUndo.value)
        vm.undo()
        assertEquals(0, vm.activeProject.value!!.clips.size)
        assertEquals(0, vm.activeProject.value!!.mediaAssets.size)

        // Clean up temp source files
        srcFiles.forEach { it.delete() }
    }

    @Test
    fun magnetic_timeline_viewmodel_invariants() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = StudioViewModel(app)
        val demo = createStarterDemoProject()
        vm.openProject(demo)

        // Add a third video clip to verify ripple delete & speed ripple
        vm.addDemoSceneClip(isStudio = false)
        val videoBefore = vm.activeProject.value!!.clips.filter { it.kind == com.example.model.TrackKind.VIDEO }.sortedBy { it.startTime }
        assertEquals(3, videoBefore.size)
        assertEquals(0f, videoBefore[0].startTime, 0.001f)
        assertEquals(videoBefore[0].endTime, videoBefore[1].startTime, 0.001f)
        assertEquals(videoBefore[1].endTime, videoBefore[2].startTime, 0.001f)

        // Main video clip must NOT drag freely into a gap
        val startBeforeDrag = videoBefore[1].startTime
        vm.moveClipBy(videoBefore[1].id, deltaSec = 50f)
        val afterAttemptedFreeDrag = vm.activeProject.value!!.clips.first { it.id == videoBefore[1].id }
        assertEquals(startBeforeDrag, afterAttemptedFreeDrag.startTime, 0.001f)

        // Speed change shrinks clip 1 (2x) and closes gap automatically
        vm.selectClip(videoBefore[0].id)
        vm.setSelectedClipSpeed(2f)
        val afterSpeed = vm.activeProject.value!!.clips.filter { it.kind == com.example.model.TrackKind.VIDEO }.sortedBy { it.startTime }
        assertEquals(2.5f, afterSpeed[0].duration, 0.01f)
        assertEquals(2.5f, afterSpeed[1].startTime, 0.01f)

        // Ripple delete middle clip closes gap immediately
        vm.selectClip(afterSpeed[1].id)
        vm.deleteSelectedClip()
        val afterDelete = vm.activeProject.value!!.clips.filter { it.kind == com.example.model.TrackKind.VIDEO }.sortedBy { it.startTime }
        assertEquals(2, afterDelete.size)
        assertEquals(0f, afterDelete[0].startTime, 0.001f)
        assertEquals(afterDelete[0].endTime, afterDelete[1].startTime, 0.001f)
        assertEquals(afterDelete.sumOf { it.duration.toDouble() }.toFloat(), vm.activeProject.value!!.totalDurationSec, 0.01f)

        // Fit/Fill toggle persists cleanly in JSON
        vm.selectClip(afterDelete[0].id)
        vm.setSelectedClipFitMode(com.example.model.ClipFitMode.FIT)
        val decoded = ProjectJsonCodec.decodeProject(ProjectJsonCodec.encodeProject(vm.activeProject.value!!))
        assertEquals(com.example.model.ClipFitMode.FIT, decoded.clips.first { it.id == afterDelete[0].id }.fitMode)
    }
}

