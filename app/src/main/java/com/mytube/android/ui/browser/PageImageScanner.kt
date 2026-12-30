package com.mytube.android.ui.browser

import com.mytube.android.download.DownloadSource
import org.json.JSONArray
import org.json.JSONTokener

data class DetectedPageImage(
    val url: String,
    val alt: String,
    val width: Int,
    val height: Int,
)

object PageImageParser {
    fun parse(evaluateJavascriptResult: String): List<DetectedPageImage> {
        val decoded = JSONTokener(evaluateJavascriptResult).nextValue()
        val array = JSONArray(if (decoded is String) decoded else evaluateJavascriptResult)
        val seen = mutableSetOf<String>()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val url = item.optString("url")
                val width = item.optInt("width").coerceAtLeast(0)
                val height = item.optInt("height").coerceAtLeast(0)
                val meaningfulSize = width == 0 || height == 0 || width >= 50 && height >= 50
                if (!DownloadSource.isSafe(url) || !meaningfulSize || !seen.add(url)) continue
                add(
                    DetectedPageImage(
                        url = url,
                        alt = item.optString("alt").take(160),
                        width = width,
                        height = height,
                    ),
                )
            }
        }.sortedByDescending { image -> image.width.toLong() * image.height }
            .take(MaxImages)
    }

    private const val MaxImages = 100
}

internal const val PageImageScanScript = """
    (() => JSON.stringify(Array.from(document.images).slice(0, 250).map((image) => ({
        url: image.currentSrc || image.src || '',
        alt: image.alt || '',
        width: image.naturalWidth || 0,
        height: image.naturalHeight || 0
    }))))()
"""
