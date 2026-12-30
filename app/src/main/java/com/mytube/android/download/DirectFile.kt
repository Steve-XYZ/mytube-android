package com.mytube.android.download

import com.mytube.android.data.download.DownloadFormatPreset
import com.mytube.android.data.download.DownloadTask
import java.net.URI

// Classify only the last path component. A query like ?title=photo.jpg is not a file.
internal data class DirectFile(val preset: DownloadFormatPreset, val extension: String)

private val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif", "avif", "heic", "heif")
private val platformDomains = setOf(
    "youtube.com", "youtu.be", "youtube-nocookie.com", "googlevideo.com", "ytimg.com",
    "instagram.com", "tiktok.com", "twitter.com", "x.com", "facebook.com", "fb.watch",
    "reddit.com", "vimeo.com", "dailymotion.com", "twitch.tv", "rumble.com", "bilibili.com",
    "odysee.com", "soundcloud.com", "sndcdn.com", "bandcamp.com", "bcbits.com",
    "spotify.com", "scdn.co", "music.apple.com", "deezer.com", "tidal.com",
)

internal fun isPlatformHost(url: String): Boolean {
    val host = runCatching { URI(url).host }.getOrNull()?.lowercase()?.trimEnd('.') ?: return true
    return platformDomains.any { host == it || host.endsWith(".$it") }
}

internal fun directFile(url: String): DirectFile? {
    if (!DownloadSource.isSafe(url) || isPlatformHost(url)) return null
    val path = URI(url).path ?: return null
    val name = path.substringAfterLast('/')
    if (name.substringBeforeLast('.').isBlank()) return null
    val extension = name.substringAfterLast('.', "").lowercase()
    return when (extension) {
        "mp3" -> DirectFile(DownloadFormatPreset.AudioMp3, extension)
        in imageExtensions -> DirectFile(DownloadFormatPreset.ImageOriginal, extension)
        else -> null
    }
}

// The gallery also handles images served by extensionless endpoints.
internal fun DownloadTask.isOriginalFile(): Boolean =
    formatPreset == DownloadFormatPreset.ImageOriginal ||
        (formatPreset == DownloadFormatPreset.AudioMp3 && directFile(sourceUrl)?.preset == formatPreset)

private val otherAudio = setOf("wav", "m4a", "aac", "flac", "ogg", "opus", "wma", "aiff")
private val otherImages = setOf("svg", "svgz", "bmp", "ico", "tif", "tiff", "psd", "jxl")

// Known non-media-page inputs must not be sent to a converter on a video preset.
internal fun unsupportedFileReason(url: String): String? {
    val extension = runCatching { URI(url).path?.substringAfterLast('/')?.substringAfterLast('.', "") }
        .getOrNull()?.lowercase() ?: return null
    return when {
        extension in otherAudio -> "For original audio, use a direct MP3 file link."
        extension in otherImages -> "Unsupported picture format. Try a JPEG, PNG, WebP or GIF."
        (extension == "mp3" || extension in imageExtensions) && isPlatformHost(url) ->
            "Choose a direct file you have permission to save, outside a streaming service."
        else -> null
    }
}
