package com.anychat.app.nativeui.network

internal data class PhotoOptions(
    val size: String = "",
    val quality: String = "",
    val aspect: String = "",
    val resolution: String = "",
)

internal fun encodePhotoOptions(options: PhotoOptions): String =
    if (options.quality.isBlank() && options.aspect.isBlank() && options.resolution.isBlank()) options.size
    else "v1|${options.size}|${options.quality}|${options.aspect}|${options.resolution}"

internal fun decodePhotoOptions(raw: String): PhotoOptions {
    if (!raw.startsWith("v1|")) return PhotoOptions(size = raw)
    val parts = raw.split('|')
    return PhotoOptions(parts.getOrElse(1) { "" }, parts.getOrElse(2) { "" }, parts.getOrElse(3) { "" }, parts.getOrElse(4) { "" })
}

internal fun PhotoOptions.isGrok() = aspect.isNotBlank() || resolution.isNotBlank()
