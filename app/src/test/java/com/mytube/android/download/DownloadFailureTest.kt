package com.mytube.android.download

import com.mytube.android.data.download.DownloadFormatPreset.Video1080p
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.*
import org.junit.Test

class DownloadFailureTest {
    private fun display(text: String) = downloadErrorMessage(Exception(text), Video1080p)

    @Test fun advisoryDoesNotTurnAnOutageIntoAnAccessRestriction() {
        val warning = "WARNING: Sign in to continue using account features\n"
        for ((reason, code) in listOf(
            "HTTP Error 503: Service Unavailable" to "SERVICE-503",
            "HTTP/1.1 502" to "SERVICE-502",
            "Timed out" to "TIMEOUT",
            "Connection reset" to "CONNECTION",
            "status code: 429" to "BUSY-429",
        )) {
            val text = display(warning + "ERROR: Unable to download webpage: $reason")
            assertTrue(text, text.endsWith("[FILE/$code]"))
            assertTrue(permitsRetry(text))
        }
        assertFalse(permitsRetry(display("ERROR: sign in to watch\nERROR: HTTP 503")))
        assertTrue(display("WARNING: sign in\nERROR: Requested format is not available").contains("1080p"))
    }

    @Test fun causalNetworkEvidenceIsBoundedAndNeverLeaksTheLog() {
        val link = "https://example.invalid/private?code=HTTP403"
        val message = downloadErrorMessage(
            Exception("WARNING: sign in\nERROR: $link", SocketTimeoutException("secret")),
            Video1080p, DownloadStage.INFO,
        )
        assertTrue(message, message.endsWith("[INFO/TIMEOUT]"))
        assertFalse(message.contains("example"))
        assertFalse(message.contains("secret"))
        val dns = downloadErrorMessage(Exception("Unable to open", UnknownHostException(link)), Video1080p)
        assertTrue(dns.endsWith("[FILE/CONNECTION]"))
        assertFalse(dns.contains(link))
        val unknown = display("ERROR: Unknown issue at $link with token=secret")
        assertTrue(unknown.endsWith("[FILE/UNKNOWN]"))
        assertFalse(unknown.contains("secret"))
    }

    @Test fun aLocalSaveFailureIsNotASiteRestriction() {
        for (error in listOf(SecurityException("Access denied"), Exception("EACCES: permission denied"))) {
            val message = downloadErrorMessage(error, Video1080p, DownloadStage.SAVE)
            assertTrue(message, message.endsWith("[SAVE/STORAGE]"))
            assertTrue(permitsRetry(message))
        }
    }

    @Test fun refusalsAndChallengesAreNotRetriedEvenWithNetworkWords() {
        for (reason in listOf(
            "HTTP Error 403: Forbidden", "HTTP 401", "HTTP/2 451", "403 Forbidden",
            "You must sign in to download. Connection closed.", "Protected with DRM",
            "This video is not available in your country", "This video is not available in your region",
            "Private video", "Sign in to confirm your age", "This is age-restricted",
            "Sign in to confirm you’re not a bot", "Login required", "This video is DRM protected",
        )) {
            val message = display("WARNING: Connection reset\nERROR: $reason. Check your network")
            assertFalse(message, permitsRetry(message))
        }
        for (code in listOf(401, 403, 451)) {
            val refusal = directResponseFailure(code)
            assertFalse(refusal.canRetry)
            val text = downloadErrorMessage(refusal, Video1080p)
            assertTrue(text, text.endsWith("[FILE/ACCESS-$code]"))
            assertFalse(permitsRetry(text))
        }
        assertFalse(permitsRetry("This media is restricted. Try a publicly accessible link."))
        assertFalse(permitsRetry("The site denied access. Choose a public file."))
        assertTrue(permitsRetry("The download was interrupted."))
        assertTrue(permitsRetry(null))
    }
}
