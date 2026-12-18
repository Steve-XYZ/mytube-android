package com.mytube.android.share

import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadState
import com.mytube.android.data.download.DownloadTask
import com.mytube.android.ui.downloads.DownloadsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkClipboardTest {
    @Test
    fun acceptsOnlySingleRecognizedLinks() {
        listOf(
            "example.org/clip.mp4",
            "youtu.be/synthetic",
            "youtu.be/aqz-KE-bpKQ?si=example",
            "www.youtube.com/watch?v=aqz-KE-bpKQ&t=5s",
            "www.youtube.com/shorts/synthetic",
            "vimeo.com/12345",
            "example.org/sample.mp3?example=1",
        ).forEach {
            val pasted = recognizedLink(" http://$it ") as PasteResult.Link
            assertEquals("https://$it", pasted.url)
        }
        listOf(
            null, "", "123456", "https://example.org/about", "https://youtube.com/",
            "https://user:pass@example.org/v.mp4", "https://youtu.be.invalid/shorts/id",
            "content://media/example.mp4", "file:///data/test.mp4", "javascript:example.mp4",
            "https://example.org/1.mp4 https://example.org/2.mp4",
            "notes https://example.org/video.mp4", "https://example.org/" + "x".repeat(8192) + ".mp4",
        ).forEach { assertEquals(PasteResult.Unsupported, recognizedLink(it)) }
    }

    @Test
    fun onlyRecentDatedClipsCanBeSuggested() {
        assertFalse(LinkHint(0).isRecent(42))
        assertFalse(LinkHint(43).isRecent(42))
        assertFalse(LinkHint(1).isRecent(300_002))
        assertTrue(LinkHint(1).isRecent(300_000))
    }

    @Test
    fun activeDuplicatesRequireAnotherFormatOrLink() {
        val preset = DownloadFormatPreset.Video720p
        val url = "https://example.org/sample.mp4"
        val task = DownloadTask(
            id = "1", sourceUrl = url, title = "Sample", formatPreset = preset,
            state = DownloadState.Running, createdAt = 1, updatedAt = 1,
        )
        val state = DownloadsUiState(sourceUrl = "http://example.org/sample.mp4", downloads = listOf(task))
        assertTrue(state.duplicate)
        assertFalse(state.copy(formatPreset = DownloadFormatPreset.AudioMp3).duplicate)
        assertFalse(state.copy(sourceUrl = "https://example.org/other.mp4").duplicate)
        for (status in DownloadState.entries) {
            val active = status in listOf(DownloadState.Queued, DownloadState.Running, DownloadState.Paused)
            assertEquals(active, state.copy(downloads = listOf(task.copy(state = status))).duplicate)
        }
    }
}
