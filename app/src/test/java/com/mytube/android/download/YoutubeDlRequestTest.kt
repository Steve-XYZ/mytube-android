package com.mytube.android.download

import com.mytube.android.data.download.DownloadFormatPreset
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeDlRequestTest {
    @Test
    fun `video preset selects and merges bounded video`() {
        val command = createDownloadRequest(
            sourceUrl = "https://example.com/video",
            formatPreset = DownloadFormatPreset.Video720p,
            outputDirectory = File("/tmp/download"),
        ).buildCommand()

        assertTrue(command.contains("bv*[height<=720]+ba/b[height<=720]/b[height<=?720]"))
        assertFalse(command.contains("bv*[height<=720]+ba/b[height<=720]/b"))
        assertTrue(command.contains("--merge-output-format"))
        assertTrue(command.contains("mp4"))
        assertTrue(command.contains("--no-playlist"))
        assertFalse(command.contains("--extract-audio"))
    }

    @Test
    fun `all limits prefer known formats and reject files outside the cap`() {
        for ((preset, limit) in listOf(
            DownloadFormatPreset.Video480p to 480,
            DownloadFormatPreset.Video720p to 720,
            DownloadFormatPreset.Video1080p to 1080,
        )) {
            assertTrue(preset.formatSelector.endsWith("/b[height<=$limit]/b[height<=?$limit]"))
            verifyVideoHeight(limit, limit)
            verifyVideoHeight(limit - 1, limit)
            val tooLarge = assertThrows(VideoHeightException::class.java) { verifyVideoHeight(limit + 1, limit) }
            val message = downloadErrorMessage(tooLarge, preset)
            assertTrue(message.contains("${limit + 1}p"))
            assertTrue(message.contains("${limit}p"))
            for (height in listOf(null, 0)) {
                val unknown = assertThrows(VideoHeightException::class.java) { verifyVideoHeight(height, limit) }
                assertTrue(downloadErrorMessage(unknown, preset).contains("Best video"))
            }
        }
    }

    @Test
    fun `errors give recovery steps without exposing source details or mistaking page for age`() {
        fun message(detail: String) = downloadErrorMessage(Exception(detail), DownloadFormatPreset.Video720p)
        val unavailable = message("ERROR: https://example.com/page?token=secret Requested format is not available")
        assertTrue(unavailable.contains("720p"))
        assertTrue(unavailable.contains("Best video"))
        assertFalse(unavailable.contains("secret"))
        assertTrue(message("HTTP Error 403: Forbidden").contains("denied access"))
        assertTrue(message("HTTP Error 404").contains("fresh link"))
        assertTrue(message("ENOSPC").contains("storage"))
        assertTrue(message("Unable to download webpage: timed out").contains("connection"))
        assertTrue(message("Sign in to confirm your age").contains("restricted"))
        assertTrue(message("The selected image is larger than 50 MB").contains("smaller image"))
        assertTrue(message("Unsupported URL").contains("original media page"))
        assertFalse(message("Unable to extract webpage").contains("restricted"))
    }

    @Test
    fun `audio preset extracts mp3`() {
        val command = createDownloadRequest(
            sourceUrl = "https://example.com/video",
            formatPreset = DownloadFormatPreset.AudioMp3,
            outputDirectory = File("/tmp/download"),
        ).buildCommand()

        assertTrue(command.contains("--extract-audio"))
        assertTrue(command.contains("--audio-format"))
        assertTrue(command.contains("mp3"))
        assertFalse(command.contains("--merge-output-format"))
    }

    @Test
    fun `foreground denial is actionable without exposing system details and cancellation is preserved`() = runTest {
        val failure = runCatching {
            requireDownloadForeground { throw IllegalStateException("sensitive notification data") }
        }.exceptionOrNull()
        val message = downloadErrorMessage(requireNotNull(failure), DownloadFormatPreset.Video720p)
        assertTrue(message.contains("Keep MyTube open"))
        assertTrue(message.contains("Retry"))
        assertFalse(message.contains("sensitive"))
        val cancelled = CancellationException("Paused")
        val caught = runCatching { requireDownloadForeground { throw cancelled } }.exceptionOrNull()
        assertTrue(caught === cancelled)
    }

    @Test
    fun `mime types match published extensions`() {
        assertTrue(mimeTypeFor("mp4") == "video/mp4")
        assertTrue(mimeTypeFor("webm") == "video/webm")
        assertTrue(mimeTypeFor("mp3") == "audio/mpeg")
    }
}
