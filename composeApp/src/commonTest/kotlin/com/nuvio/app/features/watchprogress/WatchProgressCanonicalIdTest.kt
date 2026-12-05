package com.nuvio.app.features.watchprogress

import com.nuvio.app.features.home.HomeNextUpCandidateMetadataOutcome
import com.nuvio.app.features.home.buildHomeContinueWatchingItems
import com.nuvio.app.features.home.buildHomeNextUpSeedCandidates
import com.nuvio.app.features.home.classifyHomeNextUpCandidateMetadata
import com.nuvio.app.features.watching.domain.WatchingContentRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WatchProgressCanonicalIdTest {
    private val sharedImdb = mapOf(
        "tt1234567" to "tt1234567",
        "tmdb:1399" to "tt1234567",
    )

    @Test
    fun `shared imdb aliases collapse to one progress row and one next up card`() {
        val imdbRow = episode(
            parentMetaId = "tt1234567",
            videoId = "tt1234567:1:6",
            progressKey = "tt1234567_s1e6",
            lastUpdatedEpochMs = 100L,
            lastPositionMs = 20L,
        )
        val tmdbRow = episode(
            parentMetaId = "tmdb:1399",
            videoId = "tmdb:1399:1:6",
            progressKey = "tmdb:1399_s1e6",
            lastUpdatedEpochMs = 80L,
            lastPositionMs = 90L,
        )
        val otherEpisode = episode(
            parentMetaId = "tt1234567",
            videoId = "tt1234567:1:7",
            progressKey = "tt1234567_s1e7",
            seasonNumber = 1,
            episodeNumber = 7,
            lastUpdatedEpochMs = 70L,
        )

        val collapse = collapseDuplicateWatchProgressEntries(
            entries = listOf(imdbRow, tmdbRow, otherEpisode),
            imdbIdByContentId = sharedImdb,
        )

        assertEquals(setOf("tt1234567_s1e6", "tt1234567_s1e7"), collapse.kept.map { it.resolvedProgressKey() }.toSet())
        assertEquals("tt1234567", collapse.kept.first { it.episodeNumber == 6 }.parentMetaId)
        assertEquals("series", collapse.kept.first { it.episodeNumber == 6 }.parentMetaType)
        val removal = collapse.removals.single()
        assertEquals("tmdb:1399_s1e6", removal.removed.resolvedProgressKey())
        assertTrue(removal.deletesDistinctContentId())

        val cards = buildHomeContinueWatchingItems(
            visibleEntries = emptyList(),
            nextUpItemsBySeries = mapOf(
                "tt1234567" to (100L to nextUpCard(parentMetaId = "tt1234567", videoId = "tt1234567:1:6")),
                "tmdb:1399" to (80L to nextUpCard(parentMetaId = "tmdb:1399", videoId = "tmdb:1399:1:6")),
            ),
            imdbIdByContentId = sharedImdb,
        )

        assertEquals(listOf("tt1234567"), cards.map(ContinueWatchingItem::parentMetaId))
        assertTrue(cards.single().isNextUp)
    }

    @Test
    fun `episode shaped content id collapses onto the series id`() {
        val seriesRow = episode(
            parentMetaId = "tt1234567",
            videoId = "tt1234567:1:5",
            progressKey = "tt1234567_s1e5",
            lastUpdatedEpochMs = 40L,
            lastPositionMs = 10L,
        )
        val episodeShapedRow = episode(
            parentMetaId = "tt1234567:1:5",
            videoId = "tt1234567:1:5",
            progressKey = "tt1234567:1:5_s1e5",
            lastUpdatedEpochMs = 30L,
            lastPositionMs = 80L,
        )

        val collapse = collapseDuplicateWatchProgressEntries(listOf(seriesRow, episodeShapedRow))

        assertEquals(listOf("tt1234567_s1e5"), collapse.kept.map { it.resolvedProgressKey() })
        assertEquals("tt1234567", collapse.kept.single().parentMetaId)
        assertTrue(collapse.removals.single().deletesDistinctContentId())

        val seeds = buildHomeNextUpSeedCandidates(
            progressEntries = listOf(
                seriesRow.copy(isCompleted = true, lastUpdatedEpochMs = 40L),
                episodeShapedRow.copy(isCompleted = true, lastUpdatedEpochMs = 30L),
            ),
            watchedItems = emptyList(),
            providerOwnsCompletedHistory = false,
            preferFurthestEpisode = true,
            nowEpochMs = 100L,
        )

        assertEquals(listOf("tt1234567"), seeds.map { it.content.id })
    }

    @Test
    fun `series and tv with the same id are one continue watching show and keep the winner type`() {
        val seriesRow = episode(
            parentMetaId = "tt123",
            parentMetaType = "series",
            videoId = "tt123:1:4",
            progressKey = "series-row",
            episodeNumber = 4,
            lastUpdatedEpochMs = 10L,
            isCompleted = true,
        )
        val tvRow = episode(
            parentMetaId = "tt123",
            parentMetaType = "tv",
            contentType = "tv",
            videoId = "tt123:1:5",
            progressKey = "tv-row",
            episodeNumber = 5,
            lastUpdatedEpochMs = 20L,
            isCompleted = true,
        )

        val seeds = buildHomeNextUpSeedCandidates(
            progressEntries = listOf(seriesRow, tvRow),
            watchedItems = emptyList(),
            providerOwnsCompletedHistory = false,
            preferFurthestEpisode = true,
            nowEpochMs = 100L,
        )

        assertEquals(1, seeds.size)
        assertEquals(WatchingContentRef(type = "tv", id = "tt123"), seeds.single().content)
        assertEquals(5, seeds.single().episodeNumber)

        val cards = buildHomeContinueWatchingItems(
            visibleEntries = listOf(
                seriesRow.copy(isCompleted = false, lastPositionMs = 1_000L, lastUpdatedEpochMs = 10L),
                tvRow.copy(isCompleted = false, lastPositionMs = 2_000L, lastUpdatedEpochMs = 30L),
            ),
            nextUpItemsBySeries = emptyMap(),
        )

        assertEquals(1, cards.size)
        assertEquals("tv", cards.single().parentMetaType)
        assertEquals("tt123", cards.single().parentMetaId)
    }

    @Test
    fun `in progress on one alias suppresses next up from the other alias`() {
        val inProgress = episode(
            parentMetaId = "tmdb:1399",
            videoId = "tmdb:1399:1:6",
            progressKey = "tmdb:1399_s1e6",
            lastUpdatedEpochMs = 200L,
            lastPositionMs = 5_000L,
            isCompleted = false,
        )
        val cards = buildHomeContinueWatchingItems(
            visibleEntries = listOf(inProgress),
            nextUpItemsBySeries = mapOf(
                "tt1234567" to (150L to nextUpCard(parentMetaId = "tt1234567", videoId = "tt1234567:1:6")),
            ),
            nextUpSuppressedSeriesIds = setOf("tmdb:1399"),
            imdbIdByContentId = sharedImdb,
        )

        assertEquals(1, cards.size)
        assertFalse(cards.single().isNextUp)
        assertEquals("tmdb:1399", cards.single().parentMetaId)
    }

    @Test
    fun `cleanup keeps the newer row and the larger position on a timestamp tie`() {
        val older = episode(
            parentMetaId = "tt1234567",
            videoId = "tt1234567:1:3",
            progressKey = "older",
            lastUpdatedEpochMs = 50L,
            lastPositionMs = 900L,
        )
        val newer = episode(
            parentMetaId = "tmdb:1399",
            parentMetaType = "tv",
            contentType = "tv",
            videoId = "tmdb:1399:1:3",
            progressKey = "newer",
            lastUpdatedEpochMs = 60L,
            lastPositionMs = 10L,
        )
        val byTime = collapseDuplicateWatchProgressEntries(
            entries = listOf(older, newer),
            imdbIdByContentId = sharedImdb,
        )
        assertEquals("newer", byTime.kept.single().resolvedProgressKey())
        assertEquals("tv", byTime.kept.single().parentMetaType)

        val lowPosition = older.copy(progressKey = "low", lastUpdatedEpochMs = 70L, lastPositionMs = 100L)
        val highPosition = newer.copy(
            progressKey = "high",
            parentMetaType = "series",
            contentType = "series",
            lastUpdatedEpochMs = 70L,
            lastPositionMs = 400L,
        )
        val byPosition = collapseDuplicateWatchProgressEntries(
            entries = listOf(lowPosition, highPosition),
            imdbIdByContentId = sharedImdb,
        )
        assertEquals("high", byPosition.kept.single().resolvedProgressKey())
        assertEquals(400L, byPosition.kept.single().lastPositionMs)
    }

    @Test
    fun `same content id duplicate is local only and anime is not rewritten`() {
        val synthetic = episode(
            parentMetaId = "tt1234567",
            videoId = "tt1234567:1:3",
            progressKey = "tt1234567_s1e3",
            lastUpdatedEpochMs = 10L,
            lastPositionMs = 10L,
        )
        val opaque = episode(
            parentMetaId = "tt1234567",
            videoId = "tt1234567:1:3",
            progressKey = "server/opaque",
            lastUpdatedEpochMs = 20L,
            lastPositionMs = 20L,
        )
        val sameId = collapseDuplicateWatchProgressEntries(listOf(synthetic, opaque))
        assertEquals("server/opaque", sameId.kept.single().resolvedProgressKey())
        assertFalse(sameId.removals.single().deletesDistinctContentId())

        val anime = episode(
            parentMetaId = "kitsu:99",
            parentMetaType = "anime",
            contentType = "anime",
            videoId = "kitsu:99:1:3",
            progressKey = "anime-row",
            lastUpdatedEpochMs = 5L,
        )
        val series = episode(
            parentMetaId = "kitsu:99",
            parentMetaType = "series",
            videoId = "kitsu:99:1:3",
            progressKey = "series-row",
            lastUpdatedEpochMs = 15L,
        )
        val mixedTypes = collapseDuplicateWatchProgressEntries(listOf(anime, series))
        assertEquals(setOf("anime-row", "series-row"), mixedTypes.kept.map { it.resolvedProgressKey() }.toSet())
        assertEquals("anime", mixedTypes.kept.first { it.progressKey == "anime-row" }.parentMetaType)
    }

    @Test
    fun `same video id aliases collapse and a title match does not`() {
        val left = episode(
            parentMetaId = "tt1234567",
            videoId = "shared-video",
            progressKey = "left",
            title = "Same Title",
            lastUpdatedEpochMs = 10L,
        )
        val right = episode(
            parentMetaId = "tmdb:1399",
            videoId = "shared-video",
            progressKey = "right",
            title = "Same Title",
            lastUpdatedEpochMs = 11L,
        )
        val byVideo = collapseDuplicateWatchProgressEntries(listOf(left, right))
        assertEquals(listOf("right"), byVideo.kept.map { it.resolvedProgressKey() })

        val otherShow = episode(
            parentMetaId = "tt9999999",
            videoId = "other-video",
            progressKey = "other",
            title = "Same Title",
            lastUpdatedEpochMs = 50L,
        )
        val byTitle = collapseDuplicateWatchProgressEntries(listOf(left, otherShow))
        assertEquals(setOf("left", "other"), byTitle.kept.map { it.resolvedProgressKey() }.toSet())
        assertTrue(byTitle.removals.isEmpty())
    }

    @Test
    fun `legacy dismiss key still hides the show after the seed episode changes`() {
        val laterEpisode = nextUpCard(
            parentMetaId = "show",
            videoId = "show:1:4",
        ).copy(
            title = "Resolved Show",
            imageUrl = "https://example.test/show.jpg",
            seasonNumber = 1,
            episodeNumber = 4,
            nextUpSeedSeasonNumber = 1,
            nextUpSeedEpisodeNumber = 3,
        )

        assertEquals("show", nextUpDismissKey("show", 1, 1))
        assertEquals("tt1234567", nextUpDismissKey("tt1234567:1:5", 1, 5))
        assertEquals(setOf("show"), normalizeDismissedNextUpKeys(setOf("show|1|3")))

        val decision = classifyHomeNextUpCandidateMetadata(
            freshItem = laterEpisode,
            cachedFallbackItem = null,
            dismissedNextUpKeys = setOf("show|1|1"),
        )

        assertEquals(HomeNextUpCandidateMetadataOutcome.Dismissed, decision.outcome)
    }

    @Test
    fun `canonical upsert reuses the stored key without rewriting type`() {
        val stored = episode(
            parentMetaId = "tt1234567",
            parentMetaType = "tv",
            contentType = "tv",
            videoId = "tt1234567:1:6",
            progressKey = "server/opaque",
            lastUpdatedEpochMs = 10L,
        )
        val playback = episode(
            parentMetaId = "tmdb:1399",
            parentMetaType = "series",
            videoId = "tmdb:1399:1:6",
            progressKey = null,
            lastUpdatedEpochMs = 20L,
        )

        val resolved = listOf(stored).resolveIdentityForUpsert(
            candidate = playback,
            imdbIdByContentId = sharedImdb,
            matchCanonicalAliases = true,
        )

        assertEquals("server/opaque", resolved.progressKey)
        assertEquals("tt1234567", resolved.parentMetaId)
        assertEquals("tv", resolved.parentMetaType)
        assertEquals("tv", resolved.contentType)
    }

    private fun episode(
        parentMetaId: String,
        videoId: String,
        progressKey: String?,
        lastUpdatedEpochMs: Long,
        lastPositionMs: Long = 1_000L,
        seasonNumber: Int? = 1,
        episodeNumber: Int? = 6,
        parentMetaType: String = "series",
        contentType: String = parentMetaType,
        title: String = "Show",
        isCompleted: Boolean = false,
    ): WatchProgressEntry = WatchProgressEntry(
        contentType = contentType,
        parentMetaId = parentMetaId,
        parentMetaType = parentMetaType,
        videoId = videoId,
        title = title,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        lastPositionMs = lastPositionMs,
        durationMs = 1_000_000L,
        lastUpdatedEpochMs = lastUpdatedEpochMs,
        isCompleted = isCompleted,
        progressKey = progressKey,
    )

    private fun nextUpCard(
        parentMetaId: String,
        videoId: String,
    ): ContinueWatchingItem = ContinueWatchingItem(
        parentMetaId = parentMetaId,
        parentMetaType = "series",
        videoId = videoId,
        title = "Show",
        subtitle = "S1E6",
        imageUrl = "https://example.test/show.jpg",
        seasonNumber = 1,
        episodeNumber = 6,
        isNextUp = true,
        nextUpSeedSeasonNumber = 1,
        nextUpSeedEpisodeNumber = 5,
        resumePositionMs = 0L,
        durationMs = 0L,
        progressFraction = 0f,
    )
}
