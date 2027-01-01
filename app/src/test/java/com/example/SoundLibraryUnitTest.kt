package com.example

import com.example.ai.SoundCategory
import com.example.ai.SoundLibraryClient
import com.example.model.ColorFilterPreset
import com.example.model.TransitionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundLibraryUnitTest {

    @Test
    fun allSixRequiredSoundCategoriesExistAndHaveBuiltInTracks() {
        val labels = SoundCategory.entries.map { it.label }
        assertTrue(labels.contains("Kids"))
        assertTrue(labels.contains("Happy"))
        assertTrue(labels.contains("Sad"))
        assertTrue(labels.contains("Nature"))
        assertTrue(labels.contains("Cartoon"))
        assertTrue(labels.contains("Background Music"))

        val catalog = SoundLibraryClient.builtInCatalog()
        SoundCategory.entries.forEach { cat ->
            val items = catalog.filter { it.category == cat }
            assertTrue("Category ${cat.label} should have built-in audio", items.isNotEmpty())
        }
    }

    @Test
    fun filterBuiltInMatchesSearchQueryAndCategory() {
        val cartoon = SoundLibraryClient.filterBuiltIn("boing", SoundCategory.CARTOON)
        assertTrue(cartoon.isNotEmpty())
        assertTrue(cartoon.all { it.category == SoundCategory.CARTOON })

        val kids = SoundLibraryClient.filterBuiltIn("", SoundCategory.KIDS)
        assertEquals(2, kids.size)
    }

    @Test
    fun generatedCategoryWavHasValidRiffWaveHeaderAndTrimLength() {
        val sampleRate = 22_050
        val wav = SoundLibraryClient.generateCategoryToneWavBytes("kids_marimba", 2.0f, sampleRate)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        val expectedBytes = 44 + (sampleRate * 2.0f).toInt() * 2
        assertEquals(expectedBytes, wav.size)
    }

    @Test
    fun editorHasRequiredPhase5FiltersAndTransitions() {
        val filters = ColorFilterPreset.entries.map { it.label }
        assertTrue(filters.contains("Bright"))
        assertTrue(filters.contains("Warm"))
        assertTrue(filters.contains("Cartoon"))
        assertTrue(filters.contains("Noir B&W"))

        val transitions = TransitionType.entries.map { it.label }
        assertTrue(transitions.contains("Crossfade"))
        assertTrue(transitions.contains("Slide Left"))
        assertTrue(transitions.contains("Zoom"))
    }
}
