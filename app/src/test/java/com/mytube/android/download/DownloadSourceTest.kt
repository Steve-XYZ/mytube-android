package com.mytube.android.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadSourceTest {
    @Test
    fun `normalizes secure media page urls`() {
        assertEquals(
            "https://youtube.com/watch?v=123",
            DownloadSource.normalize("youtube.com/watch?v=123"),
        )
        assertEquals(
            "https://example.com/video",
            DownloadSource.normalize("http://example.com/video"),
        )
    }

    @Test
    fun `rejects searches credentials and unsafe schemes`() {
        for (port in listOf("0", "65536", "", "0443")) {
            assertNull(DownloadSource.normalize("https://example.invalid:$port/movie.mp4"))
        }
        assertNull(DownloadSource.normalize("funny cats"))
        assertNull(DownloadSource.normalize("file:///tmp/video.mp4"))
        assertNull(DownloadSource.normalize("javascript:alert(1)"))
        assertNull(DownloadSource.normalize("https://user:pass@example.com/video"))
    }

    @Test
    fun `account redirects cannot enter quick add paste or share as media`() {
        listOf(
            "https://accounts.google.com/ServiceLogin?continue=https://example.invalid/demo.mp4",
            "http://example.invalid/callback?code=fixture&state=sample",
            "https://example.invalid/demo.mp4#access_token=fixture",
            "https://www.youtube.com/signin?next=/watch",
        ).forEach { url ->
            assertNull(DownloadSource.normalize(url))
            assertNull(com.mytube.android.share.SharedMediaText.extractDownloadUrl("Watch $url"))
            assertEquals(com.mytube.android.share.PasteResult.Unsupported, com.mytube.android.share.recognizedLink(url))
        }
        val media = "https://example.invalid/video.mp4?code=episode"
        assertEquals(media, DownloadSource.normalize(media))
    }
}
