package com.mytube.android.share

import com.mytube.android.download.DownloadSource
import com.mytube.android.download.MediaUrlClassifier

data class SharedDownloadRequest(
    val id: Long,
    val url: String?,
)

object SharedMediaText {
    private val webUrl = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val trailingPunctuation = charArrayOf('.', ',', ';', '!', ')', ']', '}')

    fun extractDownloadUrl(text: String?): String? {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        // Share is handled on the launch thread. Stop at the first recognized link instead
        // of parsing the rest of a long caption or retaining a list of unrelated addresses.
        var fallback = DownloadSource.normalize(trimmed)
        if (fallback != null && MediaUrlClassifier.isLikelyMediaUrl(fallback)) return fallback
        for (match in webUrl.findAll(trimmed)) {
            val candidate = DownloadSource.normalize(match.value.trimEnd(*trailingPunctuation)) ?: continue
            if (candidate == fallback) continue
            if (MediaUrlClassifier.isLikelyMediaUrl(candidate)) return candidate
            if (fallback == null) fallback = candidate
        }
        return fallback
    }
}
