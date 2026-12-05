package com.nuvio.app.features.player

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException

internal const val CONTAINER_PROBE_BYTES = 12
internal const val CONTAINER_PROBE_TIMEOUT_MS = 1_200L
internal const val CONTAINER_PROBE_LOOPBACK_TIMEOUT_MS = 400L

internal data class ContainerProbeSample(
    val bytes: ByteArray,
    val finalUrl: String,
    val contentType: String?,
    val contentDisposition: String?,
)

/**
 * Reads at most [limit] bytes and stops. A `200 OK` that ignores `Range` must not pull the file.
 */
internal suspend fun readAtMost(channel: ByteReadChannel, limit: Int = CONTAINER_PROBE_BYTES): ByteArray {
    val buffer = ByteArray(limit)
    var offset = 0
    while (offset < limit) {
        val count = channel.readAvailable(buffer, offset, limit - offset)
        if (count < 0) break
        if (count == 0) break
        offset += count
    }
    return if (offset == buffer.size) buffer else buffer.copyOf(offset)
}

internal fun shouldProbeContainerBeforePlayback(
    playbackEngineSetting: AndroidPlaybackEngine,
    manualOverride: AndroidPlaybackEngine?,
    engineFailoverDisarmed: Boolean,
    resolvedAutoEngine: AndroidPlaybackEngine?,
    streamType: String?,
    streamUrl: String?,
    hdr: Boolean,
): Boolean {
    if (streamUrl.isNullOrBlank()) return false
    if (manualOverride != null || engineFailoverDisarmed) return false
    if (playbackEngineSetting == AndroidPlaybackEngine.Libmpv) return false
    if (
        playbackEngineSetting != AndroidPlaybackEngine.Auto &&
        playbackEngineSetting != AndroidPlaybackEngine.ExoPlayer
    ) {
        return false
    }
    if (resolvedAutoEngine == AndroidPlaybackEngine.Libmpv) return false
    if (hdr) return false
    if (isAdaptivePlaybackSource(streamType, streamUrl)) return false
    return true
}

internal fun isAdaptivePlaybackSource(streamType: String?, url: String?): Boolean {
    val type = streamType?.trim()?.lowercase().orEmpty()
    if (
        type == "hls" || type == "m3u8" || type == "dash" || type == "mpd" ||
        type == "smoothstreaming" || type == "ss"
    ) {
        return true
    }
    val path = url?.substringBefore('#')?.substringBefore('?')?.lowercase().orEmpty()
    return path.endsWith(".m3u8") || path.endsWith(".mpd") || path.endsWith(".ism") || path.endsWith(".isml")
}

internal fun isLoopbackPlaybackUrl(url: String): Boolean {
    val host = url.substringAfter("://", missingDelimiterValue = "")
        .substringBefore('/')
        .substringBefore('?')
        .trim()
        .lowercase()
    val name = host.substringBeforeLast(':').trim('[', ']')
    return name == "localhost" || name == "127.0.0.1" || name == "::1" || host == "[::1]"
}

internal fun isLocalPlaybackUrl(url: String): Boolean {
    val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
    return scheme == "file" || scheme == "content"
}

internal fun decideContainerProbe(sample: ContainerProbeSample): AndroidPlaybackEngine {
    if (sample.bytes.isRiffAvi()) return AndroidPlaybackEngine.Libmpv
    if (
        looksLikeAviContainer(
            filename = null,
            streamName = null,
            streamDescription = null,
            streamUrl = sample.finalUrl,
            metadataText = "",
            responseContentType = sample.contentType,
            responseContentDisposition = sample.contentDisposition,
        )
    ) {
        return AndroidPlaybackEngine.Libmpv
    }
    if (isAdaptiveContentType(sample.contentType)) return AndroidPlaybackEngine.ExoPlayer
    if (sample.bytes.isFtyp() || sample.bytes.isEbml() || sample.bytes.isMpegTs()) {
        return AndroidPlaybackEngine.ExoPlayer
    }
    return AndroidPlaybackEngine.ExoPlayer
}

/**
 * Classifies the container before ExoPlayer is created. A network or timeout failure stays on
 * ExoPlayer and is not cached, so the next open can try again. A real header is remembered.
 */
internal suspend fun probePlaybackContainer(
    url: String,
    requestHeaders: Map<String, String>,
    client: HttpClient? = null,
): AndroidPlaybackEngine {
    ContainerProbeCache.recall(url)?.let { return it }
    val sample = runCatching {
        if (isLocalPlaybackUrl(url)) {
            readLocalContainerPrefix(url)?.let { bytes ->
                ContainerProbeSample(
                    bytes = bytes,
                    finalUrl = url,
                    contentType = null,
                    contentDisposition = null,
                )
            }
        } else {
            fetchContainerPrefix(
                client = client ?: sharedProbeClient(),
                url = url,
                requestHeaders = requestHeaders,
                timeoutMs = if (isLoopbackPlaybackUrl(url)) {
                    CONTAINER_PROBE_LOOPBACK_TIMEOUT_MS
                } else {
                    CONTAINER_PROBE_TIMEOUT_MS
                },
            )
        }
    }.getOrNull()
    if (sample == null) return AndroidPlaybackEngine.ExoPlayer
    val engine = decideContainerProbe(sample)
    ContainerProbeCache.remember(url, engine)
    val finalUrl = sample.finalUrl
    if (finalUrl.isNotBlank() && finalUrl != url) {
        ContainerProbeCache.remember(finalUrl, engine)
    }
    return engine
}

internal suspend fun fetchContainerPrefix(
    client: HttpClient,
    url: String,
    requestHeaders: Map<String, String>,
    timeoutMs: Long,
): ContainerProbeSample? {
    if (!url.startsWith("http://") && !url.startsWith("https://")) return null
    return client.prepareGet(url) {
        header("Range", "bytes=0-11")
        header("Accept", "*/*")
        if (requestHeaders.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            header("User-Agent", "Mozilla/5.0")
        }
        requestHeaders.forEach { (key, value) ->
            if (key.equals("Range", ignoreCase = true) || key.equals("Host", ignoreCase = true)) return@forEach
            header(key, value)
        }
        timeout {
            requestTimeoutMillis = timeoutMs
            connectTimeoutMillis = timeoutMs
            socketTimeoutMillis = timeoutMs
        }
    }.execute { response ->
        val channel = response.bodyAsChannel()
        val bytes = try {
            readAtMost(channel, CONTAINER_PROBE_BYTES)
        } finally {
            channel.cancel(CancellationException("container probe read 12 bytes"))
        }
        ContainerProbeSample(
            bytes = bytes,
            finalUrl = response.call.request.url.toString(),
            contentType = response.headers["Content-Type"],
            contentDisposition = response.headers["Content-Disposition"],
        )
    }
}

private fun ByteArray.isRiffAvi(): Boolean {
    if (size < CONTAINER_PROBE_BYTES) return false
    return this[0] == 'R'.code.toByte() &&
        this[1] == 'I'.code.toByte() &&
        this[2] == 'F'.code.toByte() &&
        this[3] == 'F'.code.toByte() &&
        this[8] == 'A'.code.toByte() &&
        this[9] == 'V'.code.toByte() &&
        this[10] == 'I'.code.toByte() &&
        this[11] == ' '.code.toByte()
}

private fun ByteArray.isFtyp(): Boolean {
    if (size < 8) return false
    return this[4] == 'f'.code.toByte() &&
        this[5] == 't'.code.toByte() &&
        this[6] == 'y'.code.toByte() &&
        this[7] == 'p'.code.toByte()
}

private fun ByteArray.isEbml(): Boolean =
    size >= 4 &&
        this[0] == 0x1A.toByte() &&
        this[1] == 0x45.toByte() &&
        this[2] == 0xDF.toByte() &&
        this[3] == 0xA3.toByte()

private fun ByteArray.isMpegTs(): Boolean = isNotEmpty() && this[0] == 0x47.toByte()

private fun isAdaptiveContentType(contentType: String?): Boolean {
    val value = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    if (value.isEmpty()) return false
    return value.contains("mpegurl") ||
        value.contains("m3u8") ||
        value.contains("dash") ||
        value.contains("ms-sstr")
}

internal object ContainerProbeCache {
    private val memory = LinkedHashMap<String, AndroidPlaybackEngine>()

    fun recall(url: String): AndroidPlaybackEngine? {
        val key = cacheKey(url)
        memory[key]?.let { return it }
        val stored = ContainerProbeCacheStorage.load(key) ?: return null
        val engine = runCatching { AndroidPlaybackEngine.valueOf(stored) }.getOrNull() ?: return null
        memory[key] = engine
        return engine
    }

    fun remember(url: String, engine: AndroidPlaybackEngine) {
        val key = cacheKey(url)
        memory[key] = engine
        ContainerProbeCacheStorage.save(key, engine.name)
    }

    fun clearForTests() {
        val keys = memory.keys.toList()
        memory.clear()
        keys.forEach(ContainerProbeCacheStorage::remove)
    }

    private fun cacheKey(url: String): String {
        val hash = url.fold(0L) { acc, char -> acc * 31 + char.code }.toULong()
        return "probe_$hash"
    }
}

private fun sharedProbeClient(): HttpClient = ContainerProbeClients.client

private object ContainerProbeClients {
    val client: HttpClient by lazy { createContainerProbeHttpClient() }
}

internal expect fun createContainerProbeHttpClient(): HttpClient

internal expect fun readLocalContainerPrefix(url: String): ByteArray?

internal expect object ContainerProbeCacheStorage {
    fun load(key: String): String?
    fun save(key: String, value: String)
    fun remove(key: String)
}
