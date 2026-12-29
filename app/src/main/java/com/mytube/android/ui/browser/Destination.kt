package com.mytube.android.ui.browser

import java.net.URI

internal data class StartingPoint(
    val name: String,
    val capabilities: String,
    val url: String,
    val alternateOrigins: Set<String> = emptySet(),
)

// Only exact HTTPS origins. A page title, media classification or suffix is never site identity.
internal val startingPoints = listOf(
    StartingPoint("YouTube", "Videos · Shorts", "https://www.youtube.com", setOf("https://m.youtube.com")),
    StartingPoint("Instagram", "Reels · Posts", "https://www.instagram.com"),
    StartingPoint("TikTok", "Videos · Trends", "https://www.tiktok.com"),
    StartingPoint("X", "Video posts", "https://x.com"),
    StartingPoint("Vimeo", "Videos · HD", "https://vimeo.com"),
    StartingPoint("Facebook", "Videos · Reels", "https://www.facebook.com", setOf("https://m.facebook.com")),
)

internal fun pageOrigin(url: String?): String? {
    val uri = url?.let { runCatching { URI(it) }.getOrNull() } ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return null
    val host = uri.host?.lowercase() ?: return null
    if (uri.port != -1 && uri.port !in 1..65535) return null
    val port = if (uri.port == -1) "" else ":${uri.port}"
    if (!uri.rawAuthority.equals(host + port, ignoreCase = true)) return null
    return "https://" + host + if (uri.port == 443) "" else port
}

internal fun BrowserTab.destination(): StartingPoint? {
    val entry = homeLink ?: return null
    val origin = committedOrigin ?: return null
    if (rendererGone || errorMessage != null || origin != pageOrigin(url)) return null
    return startingPoints.firstOrNull { it.url == entry && (origin == entry || origin in it.alternateOrigins) }
}

// A fresh request for a shortcut root can reserve toolbar space without asserting a site
// identity. Redirects, deep links, errors and history use normal controls until confirmed.
internal fun BrowserTab.openingOrigin(): String? {
    val requested = homeLink ?: return null
    if (!isLoading || committedOrigin != null || canGoBack || rendererGone || errorMessage != null) return null
    if (url != requested && url != "$requested/") return null
    return startingPoints.firstOrNull { it.url == requested }?.url
}
