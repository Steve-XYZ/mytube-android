package com.mytube.android.share

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.view.textclassifier.TextClassifier
import com.mytube.android.download.DownloadSource
import com.mytube.android.download.MediaUrlClassifier
import kotlinx.coroutines.delay

internal sealed interface PasteResult {
    class Link(val url: String) : PasteResult
    data object Unsupported : PasteResult
    data object Unavailable : PasteResult
    data object Changed : PasteResult
    data object Sensitive : PasteResult
}

// A copy event, not a content fingerprint. Identical text copied again has a new timestamp.
internal data class LinkHint(val copiedAt: Long) {
    fun isRecent(now: Long) = copiedAt > 0 && now - copiedAt in 0L..FRESH_MS

    companion object {
        const val FRESH_MS = 5 * 60_000L
    }
}

internal fun recognizedLink(text: CharSequence?): PasteResult {
    if (text == null || text.length !in 1..8192) return PasteResult.Unsupported
    val url = DownloadSource.normalize(text.toString()) ?: return PasteResult.Unsupported
    return if (MediaUrlClassifier.isLikelyMediaUrl(url)) PasteResult.Link(url)
    else PasteResult.Unsupported
}

private fun ClipDescription.sensitive() =
    extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true // EXTRA_IS_SENSITIVE on API 26+

internal class LinkClipboard(
    private val description: () -> ClipDescription?,
    private val read: () -> ClipData?,
    private val focused: () -> Boolean,
) {
    constructor(manager: ClipboardManager?, focused: () -> Boolean) : this(
        description = { manager?.primaryClipDescription },
        read = { manager?.primaryClip },
        focused = focused,
    )

    // Only request metadata on return. Android cannot tell us the host or path without a paste.
    suspend fun hint(): LinkHint? {
        if (Build.VERSION.SDK_INT < 31) return null
        // Most resumes need at most one metadata query. Only retry an unfinished Android
        // classification of the same recent copy, never a denied, empty or sensitive clip.
        var pending: LinkHint? = null
        for (wait in listOf(0L, 250L, 750L)) {
            delay(wait)
            if (!focused()) return null
            try {
                val info = description() ?: return null
                if (info.sensitive() || !info.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)) return null
                val hint = LinkHint(info.timestamp)
                if (!hint.isRecent(System.currentTimeMillis()) || pending != null && hint != pending) return null
                when (info.classificationStatus) {
                    ClipDescription.CLASSIFICATION_NOT_COMPLETE -> pending = hint
                    ClipDescription.CLASSIFICATION_COMPLETE ->
                        return hint.takeIf { info.getConfidenceScore(TextClassifier.TYPE_URL) >= 0.8f }
                    else -> return null
                }
            } catch (_: RuntimeException) {
                return null
            }
        }
        return null
    }

    // Only called by a user gesture. Never coerce a URI, Intent or styled object via a provider.
    fun paste(expected: LinkHint?): PasteResult {
        if (!focused()) return PasteResult.Unavailable
        return try {
            val info = description() ?: return PasteResult.Unavailable
            if (info.sensitive()) return PasteResult.Sensitive
            if (!info.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)) return PasteResult.Unsupported
            if (expected != null &&
                (Build.VERSION.SDK_INT < 31 || info.timestamp != expected.copiedAt ||
                    !expected.isRecent(System.currentTimeMillis()))
            ) return PasteResult.Changed
            if (!focused()) return PasteResult.Unavailable
            val clip = read() ?: return PasteResult.Unavailable
            if (clip.description.sensitive()) return PasteResult.Sensitive
            if (Build.VERSION.SDK_INT >= 28 && info.timestamp != clip.description.timestamp) {
                return PasteResult.Changed
            }
            if (clip.itemCount != 1 || !clip.description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)) {
                return PasteResult.Unsupported
            }
            val item = clip.getItemAt(0)
            if (item.intent != null || item.uri != null) return PasteResult.Unsupported
            recognizedLink(item.text)
        } catch (_: RuntimeException) {
            PasteResult.Unavailable
        }
    }
}
