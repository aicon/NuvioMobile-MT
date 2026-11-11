package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoPlaybackEngineResolverTest {

    @Test
    fun nonAutoEngineSettingsAreLeftAlone() {
        assertNull(resolve(setting = AndroidPlaybackEngine.ExoPlayer))
        assertNull(resolve(setting = AndroidPlaybackEngine.Libmpv))
    }

    @Test
    fun explicitEngineSettingIsNotOverriddenByAnimeSignals() {
        assertNull(
            resolve(
                setting = AndroidPlaybackEngine.ExoPlayer,
                videoId = "kitsu:7442",
                genres = listOf("Anime"),
            ),
        )
    }

    // Every case here pairs the HDR signal with an anime signal (an anime id prefix), because
    // ExoPlayer is also the plain fall-through result. Without the anime signal these assertions
    // would pass even if the HDR scan did not exist at all.

    @Test
    fun hdrInFilenameOverridesAnimeDetection() {
        assertEquals(
            AndroidPlaybackEngine.ExoPlayer,
            resolve(videoId = "mal:1", filename = "Show.S01E01.2160p.HDR.mkv"),
        )
    }

    @Test
    fun hdrInStreamNameOverridesAnimeDetection() {
        assertEquals(
            AndroidPlaybackEngine.ExoPlayer,
            resolve(videoId = "mal:1", streamName = "1080p HDR WEB-DL"),
        )
    }

    @Test
    fun hdrInStreamDescriptionOverridesAnimeDetection() {
        assertEquals(
            AndroidPlaybackEngine.ExoPlayer,
            resolve(videoId = "mal:1", description = "Dolby Vision profile 8"),
        )
    }

    @Test
    fun hdrInContentTitleOverridesAnimeDetection() {
        assertEquals(
            AndroidPlaybackEngine.ExoPlayer,
            resolve(videoId = "mal:1", title = "Some Movie HDR"),
        )
    }

    @Test
    fun hdrTokenVariantsAreDetected() {
        listOf(
            "movie.hdr.mkv",
            "movie.hdr10.mkv",
            "movie.hdr10+.mkv",
            "movie.dv.mkv",
            "movie.dolby vision.mkv",
            "movie.DOLBY VISION.mkv",
        ).forEach { filename ->
            assertEquals(
                AndroidPlaybackEngine.ExoPlayer,
                resolve(videoId = "mal:1", filename = filename),
                "expected HDR/DV detection for $filename",
            )
        }
    }

    @Test
    fun nonWordSeparatedAndSuffixedTokensAreNotDetected() {
        // Whole-word tokens only: "dolby.vision" and "hdr10plus" fall through to the anime branch.
        listOf(
            "movie.hdr10plus.mkv",
            "movie.dolby.vision.mkv",
        ).forEach { filename ->
            assertEquals(
                AndroidPlaybackEngine.Libmpv,
                resolve(videoId = "mal:1", filename = filename),
                "expected no HDR/DV detection for $filename",
            )
        }
    }

    @Test
    fun dvSubstringInsideAnotherWordIsNotMistakenForDolbyVision() {
        // "DVDRip" must not satisfy \bdv\b.
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(videoId = "mal:12345", filename = "Show.S01.DVDRip.1080p.mkv"),
        )
    }

    @Test
    fun hdrTakesPrecedenceOverAnimeDetection() {
        assertEquals(
            AndroidPlaybackEngine.ExoPlayer,
            resolve(videoId = "mal:12345", filename = "Anime.Movie.2024.DV.mkv"),
        )
    }

    @Test
    fun hdrTakesPrecedenceOverAnimeGenre() {
        assertEquals(
            AndroidPlaybackEngine.ExoPlayer,
            resolve(genres = listOf("Animation", "Anime"), title = "Anime Movie HDR10"),
        )
    }

    @Test
    fun animeIdPrefixesSelectLibmpv() {
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(videoId = "kitsu:7442"))
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(videoId = "mal:12345"))
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(videoId = "anilist:21"))
    }

    @Test
    fun animeIdPrefixWithEpisodeSuffixSelectsLibmpv() {
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(videoId = "mal:12345:3"))
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(videoId = "kitsu:7442:12"))
    }

    @Test
    fun nonAnimeIdsDoNotSelectLibmpv() {
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(videoId = "tt0137523"))
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(videoId = "tmdb:1396"))
    }

    @Test
    fun animeGenreSelectsLibmpvRegardlessOfCase() {
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(genres = listOf("anime")))
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(genres = listOf("Anime")))
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(genres = listOf("Action", "ANIME", "Fantasy")))
    }

    @Test
    fun unrelatedGenresFallThroughToExoPlayer() {
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(genres = listOf("Action", "Drama")))
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(genres = emptyList()))
    }

    @Test
    fun urlBasenameIsUsedAsFilenameOnlyWhenItLooksLikeAFile() {
        // URL-basename fallback for streams without behaviorHints.filename.
        assertEquals(
            "Movie.2024.HDR10.mkv",
            sourceFilenameFromUrl("https://example.com/dl/Movie.2024.HDR10.mkv?token=abc"),
        )
        assertNull(sourceFilenameFromUrl("https://example.com/dl/segment"))
        assertNull(sourceFilenameFromUrl("https://example.com/"))
        assertNull(sourceFilenameFromUrl(null))
    }

    @Test
    fun animationFromJapanFullNameSelectsLibmpv() {
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(genres = listOf("Animation"), country = "Japan"))
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(genres = listOf("animation"), country = "japan"))
    }

    @Test
    fun animationFromJapanIsoCodeSelectsLibmpv() {
        // TMDB enrichment rewrites country as ISO codes.
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(genres = listOf("Animation"), country = "JP"))
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(genres = listOf("Animation"), country = "jp"))
    }

    @Test
    fun japanIsMatchedAsAWholeTokenNotASubstring() {
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(genres = listOf("Animation"), country = "United States, Japan"),
        )
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(genres = listOf("Animation"), country = "US, JP"),
        )
    }

    @Test
    fun animationFromAnotherCountryDoesNotSelectLibmpv() {
        // Regression: TMDB enrichment produces comma-joined ISO codes such as "US, GB".
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(genres = listOf("Animation"), country = "US, GB"))
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(genres = listOf("Animation"), country = "United States"))
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(genres = listOf("Animation"), country = "JPX"))
    }

    @Test
    fun animationWithMissingCountryDoesNotSelectLibmpv() {
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(genres = listOf("Animation"), country = null))
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(genres = listOf("Animation"), country = ""))
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(genres = listOf("Animation"), country = "   "))
    }

    @Test
    fun japanCountryWithoutAnimationGenreDoesNotSelectLibmpv() {
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(genres = listOf("Drama"), country = "Japan"))
    }

    @Test
    fun animeIdPrefixWinsOverAnimationCountryCheck() {
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(videoId = "kitsu:7442", genres = listOf("Animation"), country = "United States"),
        )
    }

    @Test
    fun animeIdPrefixIsEvaluatedWithoutMetadata() {
        // The id check must not depend on metadata being loaded yet.
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(videoId = "mal:1", genres = emptyList(), country = null),
        )
    }

    @Test
    fun aviSelectsLibmpvOnAuto() {
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(filename = "Movie.1999.XviD.avi"))
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(streamName = "AVI"))
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(filename = "release.xvid.mkv"))
    }

    @Test
    fun aviUrlSelectsLibmpvAndHdrKeepsExoPlayer() {
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(streamUrl = "https://cdn.example/files/clip.avi?token=1"),
        )
        assertEquals(
            AndroidPlaybackEngine.ExoPlayer,
            resolve(filename = "Movie.avi", title = "Movie HDR"),
        )
    }

    @Test
    fun tokenizedDebridUrlUsesTheAddonFilenameOnAutoAndSavedExoPlayer() {
        val url = "https://debrid.example/d/ABCD1234?token=1"
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(streamUrl = url, filename = "Oppenheimer.2023.BDRip.XviD-K83.avi"),
        )
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(
                setting = AndroidPlaybackEngine.ExoPlayer,
                streamUrl = url,
                filename = "Oppenheimer.2023.BDRip.XviD-K83.avi",
            ),
        )
        assertEquals(
            "Oppenheimer.2023.BDRip.XviD-K83.avi",
            playbackSourceFilename(
                torrentFilename = null,
                sourceFilename = "Oppenheimer.2023.BDRip.XviD-K83.avi",
                clientResolveFilename = "other.mkv",
                subtitleExtrasFilename = "extras.mp4",
                sourceUrl = url,
            ),
        )
        assertEquals(
            "pack.avi",
            playbackSourceFilename(
                torrentFilename = "pack.avi",
                sourceFilename = "ignored.mkv",
                clientResolveFilename = null,
                subtitleExtrasFilename = null,
                sourceUrl = url,
            ),
        )
        assertEquals(
            "client.xvid.avi",
            playbackSourceFilename(
                torrentFilename = null,
                sourceFilename = null,
                clientResolveFilename = "client.xvid.avi",
                subtitleExtrasFilename = "extras.mkv",
                sourceUrl = url,
            ),
        )
    }

    @Test
    fun divxTokenAndAviHeadersSelectLibmpv() {
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(filename = "release.divx.mkv"))
        assertEquals(AndroidPlaybackEngine.Libmpv, resolve(streamName = "DivX"))
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(
                setting = AndroidPlaybackEngine.ExoPlayer,
                streamUrl = "https://debrid.example/d/ABCD1234",
                responseContentType = "video/x-msvideo",
            ),
        )
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(
                setting = AndroidPlaybackEngine.ExoPlayer,
                responseContentType = "video/avi",
                responseContentDisposition = "attachment; filename=\"film.avi\"",
            ),
        )
        assertEquals("film.avi", contentDispositionFilename("attachment; filename=\"film.avi\""))
    }

    @Test
    fun hdripAndDvdripAviStillSelectLibmpvAndRealHdrStaysOnExoPlayer() {
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(setting = AndroidPlaybackEngine.ExoPlayer, filename = "Movie.2020.HDRip.XviD.avi"),
        )
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(setting = AndroidPlaybackEngine.ExoPlayer, filename = "Movie.2020.DVDRip.DivX.avi"),
        )
        assertEquals(
            AndroidPlaybackEngine.ExoPlayer,
            resolve(filename = "Movie.2020.HDRip.XviD.avi", title = "Movie HDR10"),
        )
        assertNull(
            resolve(setting = AndroidPlaybackEngine.ExoPlayer, filename = "Movie.avi", title = "Dolby Vision"),
        )
    }

    @Test
    fun mpeg4Part2AndXvidTracksRequireLibmpvButAvcDoesNot() {
        assertTrue(videoSampleRequiresLibmpv("video/mp4v-es", null))
        assertTrue(videoSampleRequiresLibmpv("video/avi", null))
        assertTrue(videoSampleRequiresLibmpv("video/mp4", "mp4v.20.9"))
        assertTrue(videoSampleRequiresLibmpv("video/mp4", "xvid"))
        assertTrue(videoSampleRequiresLibmpv(null, "DX50", "DivX"))
        assertFalse(videoSampleRequiresLibmpv("video/mp4", "avc1.640028"))
        assertFalse(videoSampleRequiresLibmpv("video/hevc", "hvc1"))
    }

    @Test
    fun aviExoFailureDoesNotFallThroughToAnotherSource() {
        assertTrue(
            legacyContainerPreemptsSourceFallback(
                currentEngine = AndroidPlaybackEngine.ExoPlayer,
                engineFailoverDisarmed = false,
                videoId = null,
                streamFilename = playbackSourceFilename(
                    torrentFilename = null,
                    sourceFilename = null,
                    clientResolveFilename = "Movie.XviD.avi",
                    subtitleExtrasFilename = null,
                    sourceUrl = "https://debrid.example/download?token=abc",
                ),
                streamName = null,
                streamDescription = null,
                contentTitle = "Movie",
                genres = emptyList(),
                country = null,
                streamUrl = "https://debrid.example/download?token=abc",
                responseContentType = "video/x-msvideo",
                responseContentDisposition = "attachment; filename=\"film.avi\"",
            ),
        )
        assertFalse(
            legacyContainerPreemptsSourceFallback(
                currentEngine = AndroidPlaybackEngine.Libmpv,
                engineFailoverDisarmed = false,
                videoId = null,
                streamFilename = "Movie.avi",
                streamName = null,
                streamDescription = null,
                contentTitle = null,
                genres = emptyList(),
                country = null,
                streamUrl = null,
                responseContentType = null,
                responseContentDisposition = null,
            ),
        )
        assertFalse(
            legacyContainerPreemptsSourceFallback(
                currentEngine = AndroidPlaybackEngine.ExoPlayer,
                engineFailoverDisarmed = true,
                videoId = null,
                streamFilename = "Movie.avi",
                streamName = null,
                streamDescription = null,
                contentTitle = null,
                genres = emptyList(),
                country = null,
                streamUrl = null,
                responseContentType = null,
                responseContentDisposition = null,
            ),
        )
        assertFalse(
            legacyContainerPreemptsSourceFallback(
                currentEngine = AndroidPlaybackEngine.ExoPlayer,
                engineFailoverDisarmed = false,
                videoId = "kitsu:1",
                streamFilename = "Show.mkv",
                streamName = null,
                streamDescription = null,
                contentTitle = "HDR10",
                genres = listOf("Anime"),
                country = null,
                streamUrl = null,
                responseContentType = "video/mp4",
                responseContentDisposition = null,
            ),
        )
    }

    @Test
    fun savedExoPlayerYieldsToLibmpvForAviUnlessHdr() {
        assertEquals(
            AndroidPlaybackEngine.Libmpv,
            resolve(setting = AndroidPlaybackEngine.ExoPlayer, filename = "Show.avi"),
        )
        assertNull(
            resolve(setting = AndroidPlaybackEngine.ExoPlayer, filename = "Show.avi", title = "HDR10"),
        )
        assertNull(resolve(setting = AndroidPlaybackEngine.Libmpv, filename = "Show.avi"))
    }

    @Test
    fun noSignalsAtAllFallThroughToExoPlayer() {
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve())
        assertEquals(AndroidPlaybackEngine.ExoPlayer, resolve(videoId = "", title = ""))
    }

    private fun resolve(
        setting: AndroidPlaybackEngine = AndroidPlaybackEngine.Auto,
        videoId: String? = null,
        filename: String? = null,
        streamName: String? = null,
        description: String? = null,
        title: String? = null,
        genres: List<String> = emptyList(),
        country: String? = null,
        streamUrl: String? = null,
        responseContentType: String? = null,
        responseContentDisposition: String? = null,
    ): AndroidPlaybackEngine? = resolveAutoPlaybackEngine(
        playbackEngineSetting = setting,
        videoId = videoId,
        streamFilename = filename,
        streamName = streamName,
        streamDescription = description,
        contentTitle = title,
        genres = genres,
        country = country,
        streamUrl = streamUrl,
        responseContentType = responseContentType,
        responseContentDisposition = responseContentDisposition,
    )
}
