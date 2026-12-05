package com.nuvio.app.features.player

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ContainerHeaderProbeTest {
    @BeforeTest
    fun clearCache() {
        ContainerProbeCache.clearForTests()
    }

    @Test
    fun riffAviOnPartialAndFullResponsesSelectsLibmpvAfterTwelveBytes() = runTest {
        val body = riffAvi() + ByteArray(500) { 0x11 }
        var ranged = 0
        val client = probeClient { request ->
            assertEquals("bytes=0-11", request.headers[HttpHeaders.Range])
            ranged++
            val status = if (request.url.encodedPath.endsWith("/partial")) HttpStatusCode.PartialContent else HttpStatusCode.OK
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/octet-stream"))
        }
        val partial = fetchContainerPrefix(client, "https://cdn.example/partial", emptyMap(), CONTAINER_PROBE_TIMEOUT_MS)
        val full = fetchContainerPrefix(client, "https://cdn.example/full", emptyMap(), CONTAINER_PROBE_TIMEOUT_MS)
        assertEquals(CONTAINER_PROBE_BYTES, partial?.bytes?.size)
        assertEquals(CONTAINER_PROBE_BYTES, full?.bytes?.size)
        assertTrue(partial!!.bytes.contentEquals(riffAvi()))
        assertTrue(full!!.bytes.contentEquals(riffAvi()))
        assertEquals(AndroidPlaybackEngine.Libmpv, decideContainerProbe(partial))
        assertEquals(AndroidPlaybackEngine.Libmpv, decideContainerProbe(full))
        assertEquals(2, ranged)
    }

    @Test
    fun ftypAndEbmlStayOnExoPlayer() = runTest {
        val ftyp = ByteArray(12).also {
            it[4] = 'f'.code.toByte()
            it[5] = 't'.code.toByte()
            it[6] = 'y'.code.toByte()
            it[7] = 'p'.code.toByte()
        }
        val ebml = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        val client = probeClient { request ->
            val bytes = if (request.url.encodedPath.endsWith("/ebml")) ebml else ftyp
            respond(bytes, HttpStatusCode.PartialContent)
        }
        val ftypSample = fetchContainerPrefix(client, "https://cdn.example/movie", emptyMap(), CONTAINER_PROBE_TIMEOUT_MS)!!
        val ebmlSample = fetchContainerPrefix(client, "https://cdn.example/ebml", emptyMap(), CONTAINER_PROBE_TIMEOUT_MS)!!
        assertEquals(AndroidPlaybackEngine.ExoPlayer, decideContainerProbe(ftypSample))
        assertEquals(AndroidPlaybackEngine.ExoPlayer, decideContainerProbe(ebmlSample))
        assertEquals(
            AndroidPlaybackEngine.ExoPlayer,
            decideContainerProbe(ftypSample.copy(bytes = byteArrayOf(0x47, 0, 0, 0))),
        )
    }

    @Test
    fun redirectAndContentDispositionAviSelectLibmpv() = runTest {
        val client = probeClient { request ->
            if (request.url.encodedPath.endsWith("/start")) {
                respond(
                    content = ByteArray(0),
                    status = HttpStatusCode.Found,
                    headers = headersOf(HttpHeaders.Location, "https://cdn.example/film.avi"),
                )
            } else {
                respond(
                    content = ByteArray(32) { 0 },
                    status = HttpStatusCode.OK,
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/octet-stream"),
                        HttpHeaders.ContentDisposition to listOf("attachment; filename=\"film.avi\""),
                    ),
                )
            }
        }
        val sample = fetchContainerPrefix(client, "https://cdn.example/start", emptyMap(), CONTAINER_PROBE_TIMEOUT_MS)!!
        assertTrue(sample.bytes.size <= CONTAINER_PROBE_BYTES)
        assertTrue(sample.finalUrl.contains("film.avi"))
        assertEquals(AndroidPlaybackEngine.Libmpv, decideContainerProbe(sample))
    }

    @Test
    fun timeoutFallsBackToExoPlayer() = runTest {
        val client = probeClient { error("timed out") }
        assertEquals(
            AndroidPlaybackEngine.ExoPlayer,
            probePlaybackContainer("https://cdn.example/slow", emptyMap(), client),
        )
    }

    @Test
    fun cachedDecisionSkipsTheNetwork() = runTest {
        var calls = 0
        val client = probeClient {
            calls++
            respond(riffAvi() + ByteArray(40), HttpStatusCode.OK)
        }
        val url = "https://cdn.example/cached-avi"
        assertEquals(AndroidPlaybackEngine.Libmpv, probePlaybackContainer(url, emptyMap(), client))
        assertEquals(AndroidPlaybackEngine.Libmpv, probePlaybackContainer(url, emptyMap(), client))
        assertEquals(1, calls)
    }

    @Test
    fun probeRunsOnlyWhenMetadataHasNotAlreadyChosenLibmpv() {
        val url = "https://debrid.example/d/token"
        assertTrue(
            shouldProbeContainerBeforePlayback(
                playbackEngineSetting = AndroidPlaybackEngine.Auto,
                manualOverride = null,
                engineFailoverDisarmed = false,
                resolvedAutoEngine = AndroidPlaybackEngine.ExoPlayer,
                streamType = null,
                streamUrl = url,
                hdr = false,
            ),
        )
        assertTrue(
            shouldProbeContainerBeforePlayback(
                playbackEngineSetting = AndroidPlaybackEngine.ExoPlayer,
                manualOverride = null,
                engineFailoverDisarmed = false,
                resolvedAutoEngine = null,
                streamType = null,
                streamUrl = url,
                hdr = false,
            ),
        )
        assertFalse(
            shouldProbeContainerBeforePlayback(
                playbackEngineSetting = AndroidPlaybackEngine.Auto,
                manualOverride = null,
                engineFailoverDisarmed = false,
                resolvedAutoEngine = AndroidPlaybackEngine.Libmpv,
                streamType = null,
                streamUrl = url,
                hdr = false,
            ),
        )
        assertFalse(
            shouldProbeContainerBeforePlayback(
                playbackEngineSetting = AndroidPlaybackEngine.Libmpv,
                manualOverride = null,
                engineFailoverDisarmed = false,
                resolvedAutoEngine = null,
                streamType = null,
                streamUrl = url,
                hdr = false,
            ),
        )
        assertFalse(
            shouldProbeContainerBeforePlayback(
                playbackEngineSetting = AndroidPlaybackEngine.Auto,
                manualOverride = AndroidPlaybackEngine.ExoPlayer,
                engineFailoverDisarmed = false,
                resolvedAutoEngine = AndroidPlaybackEngine.ExoPlayer,
                streamType = null,
                streamUrl = url,
                hdr = false,
            ),
        )
        assertFalse(
            shouldProbeContainerBeforePlayback(
                playbackEngineSetting = AndroidPlaybackEngine.ExoPlayer,
                manualOverride = null,
                engineFailoverDisarmed = false,
                resolvedAutoEngine = null,
                streamType = null,
                streamUrl = url,
                hdr = true,
            ),
        )
        assertFalse(
            shouldProbeContainerBeforePlayback(
                playbackEngineSetting = AndroidPlaybackEngine.Auto,
                manualOverride = null,
                engineFailoverDisarmed = false,
                resolvedAutoEngine = AndroidPlaybackEngine.ExoPlayer,
                streamType = "hls",
                streamUrl = url,
                hdr = false,
            ),
        )
        assertFalse(
            shouldProbeContainerBeforePlayback(
                playbackEngineSetting = AndroidPlaybackEngine.Auto,
                manualOverride = null,
                engineFailoverDisarmed = false,
                resolvedAutoEngine = AndroidPlaybackEngine.ExoPlayer,
                streamType = null,
                streamUrl = "http://127.0.0.1:8080/stream.mpd",
                hdr = false,
            ),
        )
        assertTrue(isLoopbackPlaybackUrl("http://127.0.0.1:11470/hash/0"))
        assertTrue(
            shouldProbeContainerBeforePlayback(
                playbackEngineSetting = AndroidPlaybackEngine.Auto,
                manualOverride = null,
                engineFailoverDisarmed = false,
                resolvedAutoEngine = AndroidPlaybackEngine.ExoPlayer,
                streamType = null,
                streamUrl = "http://127.0.0.1:11470/hash/0",
                hdr = false,
            ),
        )
    }

    @Test
    fun trackContainerMimeAndRareFourCcRequireLibmpv() {
        assertTrue(videoSampleRequiresLibmpv("video/avc", "avc1", containerMimeType = "video/x-msvideo"))
        assertTrue(videoSampleRequiresLibmpv("video/mp4", null, containerMimeType = "video/avi"))
        assertTrue(videoSampleRequiresLibmpv("video/mp4", null, containerMimeType = "video/msvideo"))
        assertTrue(videoSampleRequiresLibmpv("video/mp4", "DIV3"))
        assertTrue(videoSampleRequiresLibmpv("video/mp4", "3IV2"))
        assertFalse(videoSampleRequiresLibmpv("video/mp4", "avc1.640028", containerMimeType = "video/mp4"))
    }

    private fun riffAvi(): ByteArray = byteArrayOf(
        'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
        0, 0, 0, 0,
        'A'.code.toByte(), 'V'.code.toByte(), 'I'.code.toByte(), ' '.code.toByte(),
    )

    private fun probeClient(
        handler: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> io.ktor.client.request.HttpResponseData,
    ): HttpClient = HttpClient(MockEngine(handler)) {
        followRedirects = true
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = CONTAINER_PROBE_TIMEOUT_MS
            connectTimeoutMillis = CONTAINER_PROBE_TIMEOUT_MS
            socketTimeoutMillis = CONTAINER_PROBE_TIMEOUT_MS
        }
    }
}
