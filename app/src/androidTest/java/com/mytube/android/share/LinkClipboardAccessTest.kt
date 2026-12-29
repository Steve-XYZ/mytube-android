package com.mytube.android.share

import android.content.ClipData
import android.content.ClipDescription
import android.os.PersistableBundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

// A private fixture keeps the instrumented device's clipboard untouched.
@RunWith(AndroidJUnit4::class)
class LinkClipboardAccessTest {
    private val sample = "https://example.org/sample.mp4"
    private val clip = ClipData.newPlainText("", sample)
    private var reads = 0
    private var descriptions = 0
    private var focused = true
    private val clipboard = LinkClipboard(
        description = { descriptions++; clip.description },
        read = { reads++; clip },
        focused = { focused },
    )

    @Test
    fun unfocusedOrSensitiveSkipsContent() {
        focused = false
        assertNull(runBlocking { clipboard.hint() })
        assertEquals(PasteResult.Unavailable, clipboard.paste(null))
        assertEquals(0, descriptions)
        focused = true
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        assertNull(runBlocking { clipboard.hint() })
        assertEquals(if (android.os.Build.VERSION.SDK_INT >= 31) 1 else 0, descriptions)
        assertEquals(PasteResult.Sensitive, clipboard.paste(null))
        assertEquals(0, reads)
    }

    @Test
    fun onlyAnExplicitPasteCanReadAnUnclassifiedClip() {
        assertNull(runBlocking { clipboard.hint() })
        assertEquals(0, reads)
        assertEquals(sample, (clipboard.paste(null) as PasteResult.Link).url)
        assertEquals(1, reads)
    }

    @Test
    fun deniedEmptyOrChangedClipboardDoesNotSupplyALink() {
        val denied = LinkClipboard({ throw SecurityException() }, { error("unexpected") }, { true })
        assertNull(runBlocking { denied.hint() })
        assertEquals(PasteResult.Unavailable, denied.paste(null))
        assertEquals(PasteResult.Unavailable, LinkClipboard(null) { true }.paste(null))
        assertEquals(PasteResult.Changed, clipboard.paste(LinkHint(System.currentTimeMillis())))
        assertEquals(0, reads)
        val privateClip = ClipData.newPlainText("", sample).apply {
            description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        val replaced = LinkClipboard({ clip.description }, { privateClip }, { true })
        assertEquals(PasteResult.Sensitive, replaced.paste(null))
    }
}
