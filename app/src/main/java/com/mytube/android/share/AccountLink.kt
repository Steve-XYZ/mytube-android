package com.mytube.android.share

import java.net.URI
import java.net.URLDecoder

private val accountHosts = setOf("accounts.google.com", "myaccount.google.com", "accounts.youtube.com")
private val accountPaths = setOf(
    "login", "logout", "signin", "signout", "sign-in", "sign-out", "signin-oidc",
    "oauth", "oauth2", "oauth_callback", "oauth2callback", "openid-connect",
)
private val authKeys = setOf(
    "id_token", "access_token", "refresh_token", "oauth_token", "oauth_verifier",
    "redirect_uri", "response_type", "code_challenge", "code_verifier", "samlresponse", "samlrequest",
)

/**
 * Keep known account pages and recognizable OAuth callbacks out of the media pipeline.
 * Check hosts independently of scheme and port. Callers still validate the URL separately.
 */
internal fun isAccountLink(uri: URI): Boolean {
    val host = (uri.host ?: uri.authority?.substringAfterLast('@')?.substringBefore(':'))
        ?.trimEnd('.')?.lowercase()
    if (host in accountHosts) return true
    val path = uri.path.orEmpty().lowercase().split('/')
    if (host == "www.google.com" && path.getOrNull(1) == "accounts") return true
    if (path.any { it in accountPaths }) return true
    if (uri.rawQuery == null && uri.rawFragment == null) return false
    // "code" alone is also used for media links and invites.
    // Split before decoding so encoded delimiters in a search or nested URL stay in its value.
    val keys = sequenceOf(uri.rawQuery, uri.rawFragment).filterNotNull()
        .flatMap { it.splitToSequence('&', '?', ';') }
        .map { URLDecoder.decode(it.substringBefore('='), "UTF-8").lowercase() }
        .toSet()
    return keys.any { it in authKeys } ||
        ("state" in keys && "error" in keys) ||
        ("code" in keys && (
            "state" in keys || "scope" in keys || "iss" in keys || "session_state" in keys ||
                path.any { it == "auth" || it == "callback" || it == "redirect" }
            ))
}
