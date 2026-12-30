package com.mytube.android.download

import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.share.SharedMediaText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectFileTest {
    @Test fun standalonePathsOnly() {
        assertEquals(DownloadFormatPreset.AudioMp3, directFile("https://fixture.invalid/note.MP3?x=.png")?.preset)
        assertEquals(DownloadFormatPreset.ImageOriginal, directFile("https://fixture.invalid/sky%20map.JpEg#t")?.preset)
        for (link in listOf(
            "https://fixture.invalid/?name=sample.mp3", "https://fixture.invalid/tone.mp3/index",
            "https://example.invalid/callback?code=sample&state=test", "https://fixture.invalid/.png",
            "https://user@example.invalid/image.jpg", "http://fixture.invalid/sky.png",
            "https://music.youtube.com./track.mp3", "https://cdn.soundcloud.com/track.mp3",
        )) assertNull(link, directFile(link))
    }

    @Test fun photoShareUsesTheFileBeforeAnUnrelatedWebPage() {
        val photo = "https://fixture.invalid/mine.webp"
        assertEquals(photo, SharedMediaText.extractDownloadUrl("See https://example.invalid/about and $photo"))
    }

    @Test fun onlySmallSingleBlockFilesSkipIntermediateSavingStatus() {
        assertEquals(false, needsSavingStatus(4096, -1))
        assertEquals(true, needsSavingStatus(4096, 35))
        assertEquals(true, needsSavingStatus(64L * 1024 * 1024, -1))
    }
}
