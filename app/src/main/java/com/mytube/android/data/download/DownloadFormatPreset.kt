package com.mytube.android.data.download

enum class DownloadFormatPreset(
    val displayName: String,
    val maxHeight: Int? = null,
    val audioOnly: Boolean = false,
    val userSelectable: Boolean = true,
) {
    BestVideo(
        displayName = "Best video",
    ),
    Video1080p(
        displayName = "Video · up to 1080p",
        maxHeight = 1080,
    ),
    Video720p(
        displayName = "Video · up to 720p",
        maxHeight = 720,
    ),
    Video480p(
        displayName = "Video · up to 480p",
        maxHeight = 480,
    ),
    AudioMp3(
        displayName = "Audio · MP3",
        audioOnly = true,
    ),
    ImageOriginal(
        displayName = "Image · original",
        userSelectable = false,
    );

    val formatSelector: String
        get() = when (this) {
            BestVideo -> "bv*+ba/b"
            AudioMp3 -> "bestaudio/best"
            ImageOriginal -> ""
            else -> "bv*[height<=$maxHeight]+ba/b[height<=$maxHeight]/b[height<=?$maxHeight]"
        }
}
