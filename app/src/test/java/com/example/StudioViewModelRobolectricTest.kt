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
}
