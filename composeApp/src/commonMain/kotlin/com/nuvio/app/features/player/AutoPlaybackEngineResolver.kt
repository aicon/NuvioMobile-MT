package com.nuvio.app.features.player

/**
 * Mirrors NuvioTV-MT: anime and AVI go to libmpv, movies and ordinary TV to ExoPlayer.
 * HDR/Dolby Vision stays on ExoPlayer. A saved ExoPlayer engine still yields to libmpv for AVI
 * when the session has no manual engine override. A saved libmpv engine is left alone.
 */
internal fun resolveAutoPlaybackEngine(
    playbackEngineSetting: AndroidPlaybackEngine,
    videoId: String?,
    streamFilename: String?,
    streamName: String?,
    streamDescription: String?,
    contentTitle: String?,
    genres: List<String>,
    country: String?,
    streamUrl: String? = null,
    responseContentType: String? = null,
    responseContentDisposition: String? = null,
): AndroidPlaybackEngine? {
    val dispositionFilename = contentDispositionFilename(responseContentDisposition)
    val streamMetadataText = buildString {
        streamFilename?.let { appendLine(it) }
        dispositionFilename?.let { appendLine(it) }
        streamName?.let { appendLine(it) }
        streamDescription?.let { appendLine(it) }
        append(contentTitle.orEmpty())
    }
    val hdr = playbackMetadataIsHdrOrDolbyVision(
        streamFilename = streamFilename,
        streamName = streamName,
        streamDescription = streamDescription,
        contentTitle = contentTitle,
        responseContentDisposition = responseContentDisposition,
    )
    val avi = looksLikeAviContainer(
        filename = streamFilename,
        streamName = streamName,
        streamDescription = streamDescription,
        streamUrl = streamUrl,
        metadataText = streamMetadataText,
        responseContentType = responseContentType,
        responseContentDisposition = responseContentDisposition,
        dispositionFilename = dispositionFilename,
    )

    if (playbackEngineSetting == AndroidPlaybackEngine.Libmpv) return null
    if (playbackEngineSetting == AndroidPlaybackEngine.ExoPlayer) {
        return if (!hdr && avi) AndroidPlaybackEngine.Libmpv else null
    }

    // HDR / Dolby Vision takes precedence: libmpv would improperly tonemap it to SDR.
    if (hdr) return AndroidPlaybackEngine.ExoPlayer
    if (avi) return AndroidPlaybackEngine.Libmpv

    val hasAnimeId = videoId?.startsWith("kitsu:") == true ||
        videoId?.startsWith("mal:") == true ||
        videoId?.startsWith("anilist:") == true
    if (hasAnimeId) return AndroidPlaybackEngine.Libmpv

    if (genres.any { it.equals("anime", ignoreCase = true) }) {
        return AndroidPlaybackEngine.Libmpv
    }

    val isAnimationFromJapan = genres.any { it.equals("animation", ignoreCase = true) } &&
        isJapan(country)
    if (isAnimationFromJapan) return AndroidPlaybackEngine.Libmpv

    return AndroidPlaybackEngine.ExoPlayer
}

/**
 * An ExoPlayer failure for AVI, XviD, or DivX must switch to libmpv instead of trying another
 * source. HDR/Dolby Vision stays on ExoPlayer. A source already on libmpv, or a manual engine
 * choice this session, keeps the normal source fallback.
 */
internal fun legacyContainerPreemptsSourceFallback(
    currentEngine: AndroidPlaybackEngine?,
    engineFailoverDisarmed: Boolean,
    videoId: String?,
    streamFilename: String?,
    streamName: String?,
    streamDescription: String?,
    contentTitle: String?,
    genres: List<String>,
    country: String?,
    streamUrl: String?,
    responseContentType: String?,
    responseContentDisposition: String?,
): Boolean {
    if (engineFailoverDisarmed || currentEngine == AndroidPlaybackEngine.Libmpv) return false
    return resolveAutoPlaybackEngine(
        playbackEngineSetting = AndroidPlaybackEngine.ExoPlayer,
        videoId = videoId,
        streamFilename = streamFilename,
        streamName = streamName,
        streamDescription = streamDescription,
        contentTitle = contentTitle,
        genres = genres,
        country = country,
        streamUrl = streamUrl,
        responseContentType = responseContentType,
        responseContentDisposition = responseContentDisposition,
    ) == AndroidPlaybackEngine.Libmpv
}

// Whole words only. "HDRip" and "DVDRip" stay inside one word, so they are not HDR or Dolby Vision.
private val HDR_OR_DOLBY_VISION_REGEX = Regex("""(?i)\b(hdr|hdr10\+?|dv|dolby\s*vision)\b""")

internal fun playbackMetadataIsHdrOrDolbyVision(
    streamFilename: String?,
    streamName: String?,
    streamDescription: String?,
    contentTitle: String?,
    responseContentDisposition: String? = null,
): Boolean {
    val dispositionFilename = contentDispositionFilename(responseContentDisposition)
    val text = buildString {
        streamFilename?.let { appendLine(it) }
        dispositionFilename?.let { appendLine(it) }
        streamName?.let { appendLine(it) }
        streamDescription?.let { appendLine(it) }
        append(contentTitle.orEmpty())
    }
    return HDR_OR_DOLBY_VISION_REGEX.containsMatchIn(text)
}

private val AVI_TOKEN_REGEX = Regex("""(?i)(?:^|[\s.\-\[(_])(?:avi|xvid|divx)(?:[\s.\-\])_]|$)""")

/**
 * AVI often stutters on ExoPlayer. Detect it from the path, a mime hint, or an AVI/XviD token.
 * HDR/DV is decided by the caller and keeps ExoPlayer.
 */
internal fun looksLikeAviContainer(
    filename: String?,
    streamName: String?,
    streamDescription: String?,
    streamUrl: String?,
    metadataText: String,
    responseContentType: String? = null,
    responseContentDisposition: String? = null,
    dispositionFilename: String? = contentDispositionFilename(responseContentDisposition),
): Boolean {
    val candidates = listOfNotNull(
        filename,
        dispositionFilename,
        streamName,
        streamDescription,
        streamUrl,
        metadataText,
        responseContentType,
        responseContentDisposition,
    )
    for (raw in candidates) {
        val value = raw.trim()
        if (value.isEmpty()) continue
        val lower = value.lowercase()
        if (lower.contains("video/avi") || lower.contains("video/x-msvideo") || lower.contains("video/msvideo")) {
            return true
        }
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        if (pathOnly.endsWith(".avi") || lower.contains(".avi.") || lower.contains(".avi/")) return true
        if (AVI_TOKEN_REGEX.containsMatchIn(value)) return true
    }
    return false
}

/**
 * Filename the auto engine sees before playback. A debrid URL often has no extension, so the
 * torrent or addon filename wins over the URL basename.
 */
internal fun playbackSourceFilename(
    torrentFilename: String?,
    sourceFilename: String?,
    clientResolveFilename: String?,
    subtitleExtrasFilename: String?,
    sourceUrl: String?,
): String? = listOf(torrentFilename, sourceFilename, clientResolveFilename, subtitleExtrasFilename)
    .firstOrNull { !it.isNullOrBlank() }
    ?.trim()
    ?: sourceFilenameFromUrl(sourceUrl)

internal fun contentDispositionFilename(header: String?): String? {
    val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val encoded = FILENAME_STAR_REGEX.find(value)?.groupValues?.getOrNull(1)
    val quoted = FILENAME_QUOTED_REGEX.find(value)?.groupValues?.getOrNull(1)
    val plain = FILENAME_PLAIN_REGEX.find(value)?.groupValues?.getOrNull(1)
    val raw = encoded ?: quoted ?: plain ?: return null
    return decodeDispositionToken(raw).trim().trim('"').takeIf { it.isNotEmpty() }
}

internal fun responseHeader(headers: Map<String, String>, name: String): String? =
    headers.entries.firstOrNull { (key, _) -> key.equals(name, ignoreCase = true) }
        ?.value
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

/**
 * ExoPlayer should hand MPEG-4 Part 2 / AVI video to libmpv as soon as the track is known.
 * Ordinary H.264/H.265 `video/mp4` does not match.
 */
internal fun videoSampleRequiresLibmpv(
    sampleMimeType: String?,
    codecs: String?,
    label: String? = null,
    containerMimeType: String? = null,
): Boolean {
    if (isAviContainerMimeName(containerMimeType)) return true
    val mime = sampleMimeType?.trim()?.lowercase().orEmpty()
    if (
        mime == "video/avi" ||
        mime == "video/x-msvideo" ||
        mime == "video/msvideo" ||
        mime == "video/mp4v-es"
    ) {
        return true
    }
    val codec = codecs?.trim()?.lowercase().orEmpty()
    if (
        codec.startsWith("mp4v") ||
        codec.contains("xvid") ||
        codec.contains("divx") ||
        codec.contains("dx50") ||
        codec.contains("div3") ||
        codec.contains("3iv2") ||
        codec.contains("3ivx")
    ) {
        return true
    }
    val trackLabel = label?.trim().orEmpty()
    if (trackLabel.isEmpty()) return false
    return AVI_TOKEN_REGEX.containsMatchIn(trackLabel) &&
        (trackLabel.contains("xvid", ignoreCase = true) || trackLabel.contains("divx", ignoreCase = true))
}

private fun isAviContainerMimeName(mime: String?): Boolean {
    val normalized = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    return normalized == "video/avi" ||
        normalized == "video/x-msvideo" ||
        normalized == "video/msvideo"
}

private val FILENAME_STAR_REGEX = Regex("""filename\*\s*=\s*(?:UTF-8''|utf-8'')?([^;]+)""", RegexOption.IGNORE_CASE)
private val FILENAME_QUOTED_REGEX = Regex("""filename\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
private val FILENAME_PLAIN_REGEX = Regex("""filename\s*=\s*([^;]+)""", RegexOption.IGNORE_CASE)

private fun decodeDispositionToken(raw: String): String {
    val trimmed = raw.trim()
    if (!trimmed.contains('%')) return trimmed
    return buildString {
        var index = 0
        while (index < trimmed.length) {
            val encoded = trimmed[index] == '%' &&
                index + 2 < trimmed.length &&
                trimmed[index + 1].isHex() &&
                trimmed[index + 2].isHex()
            if (encoded) {
                append(trimmed.substring(index + 1, index + 3).toInt(16).toChar())
                index += 3
            } else {
                append(trimmed[index])
                index++
            }
        }
    }
}

private fun Char.isHex(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

// TMDB enrichment rewrites `country` as comma-joined ISO codes ("US, GB"), addon metadata as
// full names ("Japan") — match whole comma-separated tokens.
private fun isJapan(country: String?): Boolean =
    country?.split(',')?.any { token ->
        val value = token.trim()
        value.equals("japan", ignoreCase = true) || value.equals("jp", ignoreCase = true)
    } == true
