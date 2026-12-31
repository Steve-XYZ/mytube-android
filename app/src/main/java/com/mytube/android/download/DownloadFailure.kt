package com.mytube.android.download

import com.mytube.android.data.download.DownloadFormatPreset
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal enum class DownloadStage { START, INFO, FILE, SAVE }

// The queue already persists one display string. Keep the final code independent of
// translated copy so an old failed row still has the same actions after a restart.
private enum class Issue(val retry: Boolean = true) {
    ACCESS(false), AUTH(false), RESTRICTED(false), SOURCE(false), FORMAT(false), MISSING(false),
    CONNECTION, TIMEOUT, SERVICE, BUSY, STORAGE, FOREGROUND, FILE, UNKNOWN,
}

private data class Failure(val issue: Issue, val message: String, val status: Int? = null) {
    fun display(stage: DownloadStage): String {
        val code = status?.let { "-$it" }.orEmpty()
        return "$message [$stage/$issue$code]"
    }
}

internal const val LegacyRestriction = "This media is restricted. Try a publicly accessible link."

private val legacyDenials = setOf(
    LegacyRestriction,
    "The site denied access. Open the page and check whether the link still works.",
    "The site denied access. Choose a public file.",
)

internal fun permitsRetry(message: String?): Boolean {
    if (message == null) return true
    if (message in legacyDenials) return false
    val code = message.substringAfterLast('[', "").substringBefore(']').substringAfter('/').substringBefore('-')
    return Issue.entries.none { it.name == code && !it.retry }
}

private val urls = Regex("""https?://\S+""")
private val statusPattern = Regex(
    """\b(?:http(?:/[\d.]+)?(?: error)?|status(?: code)?)\s*[:=]?\s*([45]\d\d)\b|\b(401|403|451) (?:forbidden|unauthorized|unavailable for legal reasons)\b""",
)
private val requiredLogin = Regex("""\b(?:must|need to|please|requires?) (?:sign[ -]?in|log[ -]?in|authentication)\b""")
private val signIn = Regex("""\b(?:sign[ -]?in|log[ -]?in|authentication|account) (?:is )?(?:required|to (?:confirm|verify|access|view|watch|continue|download))\b""")

// An engine failure can contain a long log with sign-in suggestions, prior retries,
// titles and URLs. Use the reported errors and final continuation, never the whole log.
private fun terminalDetail(error: Throwable): String {
    val lines = error.message.orEmpty().takeLast(8192).lowercase().lineSequence()
        .map { it.trim() }.filterNot { it.startsWith("warning:") || it.startsWith("[debug]") }.toList()
    val terminal = lines.indexOfLast { it.startsWith("error:") }
    // Keep earlier explicit errors for access decisions. Never let a later generic
    // failure or a retry hint obscure a refusal.
    val errors = if (terminal < 0) lines else lines.filterIndexed { i, line ->
        i >= terminal || line.startsWith("error:")
    }
    return urls.replace(errors.joinToString(" "), "")
}

private fun fromHttp(status: Int): Failure = when (status) {
    401, 403, 407, 451 -> Failure(Issue.ACCESS, "The site denied access. Choose a file available without signing in.", status)
    404, 410 -> Failure(Issue.MISSING, "The file wasn't found. Open the page and copy a fresh link.", status)
    408, 504 -> Failure(Issue.TIMEOUT, "The connection timed out. Retry when the site responds.", status)
    429 -> Failure(Issue.BUSY, "The site is limiting requests. Wait before trying again.", status)
    in 500..599 -> Failure(Issue.SERVICE, "The site couldn’t finish the request. Try again later.", status)
    else -> Failure(Issue.SOURCE, "The site rejected this request. Check the original link.", status)
}

internal fun directResponseFailure(status: Int, retryAfter: Boolean = false): DirectFileException {
    val failure = if (status in 400..599) fromHttp(status)
        else Failure(Issue.SERVICE, "The site couldn't send this file. Try again later.")
    return DirectFileException(failure.message, failure.status, failure.issue.retry, retryAfter)
}

internal fun downloadErrorMessage(
    error: Throwable,
    preset: DownloadFormatPreset,
    stage: DownloadStage = DownloadStage.FILE,
): String = classify(error, preset, stage).display(stage)

private fun classify(error: Throwable, preset: DownloadFormatPreset, stage: DownloadStage): Failure {
    if (error is DestinationChanged) {
        return Failure(Issue.STORAGE, "The save destination changed. Check Downloads and retry to save a new copy.")
    }
    if (error is IncompleteSave) {
        return Failure(Issue.STORAGE, "The saved bytes didn’t match the download. Check free space and retry.")
    }
    if (error is DirectFileException) {
        return error.status?.let(::fromHttp) ?: Failure(if (error.canRetry) Issue.FILE else Issue.FORMAT, error.reason)
    }
    if (error is InvalidDownloadSource) {
        return Failure(Issue.SOURCE, "This link cannot be downloaded. Add a direct HTTPS media link without account information.")
    }
    if (error is DownloadForegroundException) {
        return Failure(Issue.FOREGROUND, "Android couldn’t run this download. Keep MyTube open and tap Retry.")
    }
    if (error is VideoHeightException) {
        val message = if (error.height != null && error.height > error.limit) {
            "This video is ${error.height}p, above your ${error.limit}p limit. Add it again with a higher limit or Best video."
        } else {
            "MyTube couldn't verify the video resolution. To save it without a limit, add it again with Best video."
        }
        return Failure(Issue.FORMAT, message)
    }
    val causes = generateSequence(error) { it.cause }.take(6).toList()
    val detail = causes.joinToString(" ", transform = ::terminalDetail)
    if (stage == DownloadStage.SAVE && ("no space left" in detail || "enospc" in detail)) {
        return Failure(Issue.STORAGE, "There isn't enough storage. Free up space and retry.")
    }
    if (stage == DownloadStage.SAVE && (causes.any { it is SecurityException || it is java.io.IOException } ||
        "access denied" in detail || "permission denied" in detail || "eacces" in detail)
    ) return Failure(Issue.STORAGE, "Android couldn’t save this file. Check storage access and retry.")
    val statuses = statusPattern.findAll(detail).map {
        (it.groups[1] ?: requireNotNull(it.groups[2])).value.toInt()
    }.toList()
    // A concrete refusal takes precedence over incidental network wording.
    statuses.firstOrNull { it in setOf(401, 403, 407, 451) }?.let { return fromHttp(it) }
    if ("private video" in detail || "age-restricted" in detail || "confirm your age" in detail ||
        "members-only" in detail || "drm protected" in detail || "drm-protected" in detail ||
        "protected by drm" in detail || "protected with drm" in detail || "access denied" in detail ||
        "permission to access" in detail || "not available in your country" in detail ||
        "not available in your region" in detail || "geo-restricted" in detail
    ) return Failure(Issue.RESTRICTED, "Access is restricted. Choose another file you have permission to save.")
    if (signIn.containsMatchIn(detail) || requiredLogin.containsMatchIn(detail)) {
        return Failure(Issue.AUTH, "The site requires a sign-in or verification. MyTube can’t use browser sign-ins to download.")
    }
    statuses.lastOrNull()?.let { return fromHttp(it) }
    return when {
        "no space left" in detail || "enospc" in detail ->
            Failure(Issue.STORAGE, "There isn't enough storage. Free up space and retry.")
        error is SecurityException || "destination file" in detail ->
            Failure(Issue.STORAGE, "Android couldn’t save this file. Check storage access and free space, then retry.")
        causes.any { it is SocketTimeoutException } || "timed out" in detail || "timeout" in detail ->
            Failure(Issue.TIMEOUT, "The connection timed out. Check your internet connection and retry.")
        causes.any { it is UnknownHostException || it is SocketException } ||
            "network" in detail || "connection" in detail || "resolve" in detail || "name resolution" in detail ->
            Failure(Issue.CONNECTION, "Couldn’t reach the site. Check your internet connection and retry.")
        "sign in" in detail || "log in" in detail || "authentication" in detail ->
            Failure(Issue.AUTH, "The site asked for verification. MyTube can’t verify access to this file.")
        "requested format is not available" in detail && preset.maxHeight != null ->
            Failure(Issue.FORMAT, "No video is available within your ${preset.maxHeight}p limit. Add the link again with Best video.")
        "requested format is not available" in detail ->
            Failure(Issue.FORMAT, "This format isn't available. Add the link again with a different format.")
        "image is larger than 50 mb" in detail -> Failure(Issue.FORMAT, "This image exceeds 50 MB. Choose a smaller image.")
        "not an image" in detail -> Failure(Issue.FORMAT, "This link doesn't point to an image. Choose another image.")
        "unsupported url" in detail -> Failure(Issue.SOURCE, "This link isn't supported. Try the original media page.")
        else -> Failure(Issue.UNKNOWN, "Download failed. Check that the link opens in Browser, then retry.")
    }
}
