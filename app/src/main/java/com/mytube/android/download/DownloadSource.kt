package com.mytube.android.download

import com.mytube.android.share.isAccountLink
import java.net.URI

object DownloadSource {
    fun normalize(value: String): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.any(Char::isWhitespace)) return null
        val candidate = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) ->
                "https://${trimmed.substringAfter("://")}"
            !trimmed.contains("://") && trimmed.contains('.') -> "https://$trimmed"
            else -> return null
        }
        return candidate.takeIf(::isSafe)
    }

    internal fun isSafe(value: String): Boolean = runCatching {
        val uri = URI(value)
        val host = uri.host ?: return false
        val port = if (uri.port == -1) "" else ":${uri.port}"
        uri.scheme.equals("https", ignoreCase = true) &&
            (uri.port == -1 || uri.port in 1..65535) &&
            uri.rawAuthority.equals(host + port, ignoreCase = true) &&
            uri.rawUserInfo == null && !isAccountLink(uri)
    }.getOrDefault(false)
}
