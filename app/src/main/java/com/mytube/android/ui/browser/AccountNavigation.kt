package com.mytube.android.ui.browser

import com.mytube.android.share.isAccountLink
import java.net.URI

internal const val GOOGLE_ORIGIN = "https://accounts.google.com"
internal const val YOUTUBE_ORIGIN = "https://www.youtube.com"

private val youtubeSites = setOf(YOUTUBE_ORIGIN, "https://m.youtube.com", "https://youtube.com")

// Restart at a clean root. Never replay a provider URL, callback, or redirect from WebView.
internal fun signInOrigin(url: String, source: String? = null): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (!isAccountLink(uri)) return null
    val origin = pageOrigin(url) ?: return null
    return when (origin.removeSuffix(".")) {
        GOOGLE_ORIGIN, "https://myaccount.google.com", "https://www.google.com" ->
            if (pageOrigin(source) in youtubeSites) YOUTUBE_ORIGIN else GOOGLE_ORIGIN
        "https://accounts.youtube.com", in youtubeSites -> YOUTUBE_ORIGIN
        else -> origin
    }
}
