package com.mytube.android.download

import java.io.File
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadNameTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun noOverridePreservesTheEngineOutputAndRenamePreservesItsExtension() {
        val original = File("video [id].webm")
        assertEquals(original.name, publicationName(original, null))
        assertEquals("Résumé 3.1.webm", publicationName(original, "Résumé 3.1"))
        assertEquals("Clip.webm", publicationName(original, "Clip.WEBM"))
        assertEquals("Podcast.mp3", publicationName(File("song.mp3"), "Podcast"))
    }

    @Test fun rejectsPathAndDisplayTricksBeforePublication() {
        val unsafe = listOf(
            "", " ", ".", "..", ".hidden", "a.", "../other", "a\\b", "bad:name",
            "x\u0000y", "line\nbreak", "clip\u202Emp4", "clip\u2067name", "é".repeat(81),
        )
        for (name in unsafe) {
            assertFalse(isValidDownloadName(name))
            assertTrue(runCatching { publicationName(File("song.mp3"), name) }.isFailure)
        }
        assertTrue(isValidDownloadName("é".repeat(80)))
    }

    @Test fun concurrentLegacyNamesReserveUniqueFilesAndKeepExistingBytes() {
        val directory = temporary.newFolder()
        val original = File(directory, "Sample.mp4").apply { writeText("original") }
        val workers = Executors.newFixedThreadPool(2)
        try {
            val results = List(2) {
                workers.submit<File> { reserveLegacyFile(directory, original.name) }
            }.map { it.get() }
            assertEquals(setOf("Sample (2).mp4", "Sample (3).mp4"), results.map { it.name }.toSet())
            assertTrue(results.all { it.isFile && it.parentFile == directory })
            assertEquals("original", original.readText())
        } finally {
            workers.shutdownNow()
        }
    }
}
