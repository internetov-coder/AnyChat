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

internal fun isGrokImageModel(model: String): Boolean = model.contains("grok-imagine-image", ignoreCase = true)

internal fun PhotoOptions.geminiAspectRatio(): String? = when {
    aspect.isNotBlank() && aspect != "auto" -> aspect
    size == "1024x1024" -> "1:1"
    size == "1024x1536" -> "2:3"
    size == "1536x1024" -> "3:2"
    else -> null
}
