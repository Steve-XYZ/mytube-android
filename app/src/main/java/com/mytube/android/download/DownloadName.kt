package com.mytube.android.download

import java.io.File

// Leave space for the actual media extension and any collision suffix added by the provider.
private const val MaxNameBytes = 160
private val invalidCharacters = Regex("""[\p{Cc}\p{Cf}\p{Zl}\p{Zp}<>:"/\\|?*]""")

fun isValidDownloadName(name: String): Boolean =
    name.isNotBlank() && name == name.trim() &&
        !name.startsWith('.') && !name.endsWith('.') &&
        name.encodeToByteArray().size <= MaxNameBytes &&
        !invalidCharacters.containsMatchIn(name)

internal fun publicationName(file: File, requestedName: String?): String {
    if (requestedName == null) return file.name
    require(isValidDownloadName(requestedName))
    // The actual downloaded container can differ from the requested format.
    val suffix = "." + file.extension
    require(file.extension.isNotEmpty() && !invalidCharacters.containsMatchIn(file.extension))
    return if (requestedName.endsWith(suffix, ignoreCase = true)) {
        requestedName.dropLast(suffix.length) + suffix
    } else {
        requestedName + suffix
    }
}

// Two workers can finish at once. Reserve the file atomically instead of checking for
// existence and opening it later. Android 10+ handles this in MediaStore itself.
internal fun reserveLegacyFile(directory: File, fileName: String): File {
    val requested = File(directory, fileName)
    val stem = requested.nameWithoutExtension
    val extension = requested.extension.takeIf(String::isNotBlank)?.let { ".$it" }.orEmpty()
    var candidate = requested
    var suffix = 2
    while (!candidate.createNewFile()) {
        candidate = File(directory, "$stem ($suffix)$extension")
        suffix += 1
    }
    return candidate
}
