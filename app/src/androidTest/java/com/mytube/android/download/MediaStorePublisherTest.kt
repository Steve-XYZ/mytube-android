package com.mytube.android.download

import android.content.Context
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaStorePublisherTest {
    @Test
    fun customNameKeepsBothCopiesAndReportsTheActualDisplayNames() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val publisher = MediaStorePublisher(context)
        val source = File.createTempFile("source", ".mp4", context.cacheDir)
        val base = "Local sample ${UUID.randomUUID()}"
        val copies = mutableListOf<PublishedMedia>()
        try {
            repeat(2) { index ->
                source.writeText("Offline sample $index")
                copies.add(publisher.publish(source, base))
            }
            assertNotEquals(copies[0].uri, copies[1].uri)
            assertNotEquals(copies[0].fileName, copies[1].fileName)
            copies.forEachIndexed { index, copy ->
                assertTrue(copy.fileName.startsWith(base))
                assertTrue(copy.fileName.endsWith(".mp4"))
                context.contentResolver.query(
                    copy.uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null,
                )!!.use {
                    assertTrue(it.moveToFirst())
                    assertEquals(copy.fileName, it.getString(0))
                }
                context.contentResolver.openInputStream(copy.uri)!!.use {
                    assertArrayEquals("Offline sample $index".encodeToByteArray(), it.readBytes())
                }
            }
        } finally {
            copies.forEach { publisher.delete(it.uri) }
            source.delete()
        }
    }

    @Test
    fun publishesCompletedMediaIntoSharedStorage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "phase3-publisher-test.mp4")
        val contents = "MyTube Phase 3".encodeToByteArray()
        source.writeBytes(contents)
        val publisher = MediaStorePublisher(context)
        val published = publisher.publish(source)

        try {
            assertEquals("video/mp4", published.mimeType)
            context.contentResolver.query(
                published.uri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )!!.use { cursor ->
                cursor.moveToFirst()
                assertEquals(source.name, cursor.getString(0))
            }
            val stored = context.contentResolver
                .openInputStream(published.uri)!!
                .use { it.readBytes() }
            assertArrayEquals(contents, stored)
        } finally {
            publisher.delete(published.uri)
            source.delete()
        }
    }
}
