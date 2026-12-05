package com.nuvio.app.features.watchprogress

/**
 * Series id used only as a dedup / suppression key.
 * Episode-shaped ids (`tt123:1:5`) fold back to the series id. A shared IMDb id
 * links addon aliases (`tmdb:1399` -> `tt1234567`). Stored `parentMetaType` is never rewritten.
 */
internal fun canonicalSeriesContentId(
    contentId: String,
    imdbIdByContentId: Map<String, String> = emptyMap(),
): String {
    val trimmed = contentId.trim()
    if (trimmed.isEmpty()) return ""
    val stripped = stripEpisodeShapedContentId(trimmed)
    val hinted = sequenceOf(trimmed, stripped)
        .firstNotNullOfOrNull { id -> imdbHint(imdbIdByContentId[id]) }
    return hinted ?: stripped
}

internal fun stripEpisodeShapedContentId(contentId: String): String {
    val trimmed = contentId.trim()
    val parts = trimmed.split(':')
    if (parts.size < 3) return trimmed
    if (parts[parts.lastIndex].toIntOrNull() == null) return trimmed
    if (parts[parts.lastIndex - 1].toIntOrNull() == null) return trimmed
    val seriesId = parts.dropLast(2).joinToString(":").trim()
    if (seriesId.isBlank() || isMalformedNextUpSeedContentId(seriesId)) return trimmed
    return seriesId
}

internal fun imdbAliasesForContent(
    contentIds: Collection<String>,
    imdbId: String?,
): Map<String, String> {
    val imdb = imdbHint(imdbId) ?: return emptyMap()
    return buildMap {
        contentIds.forEach { contentId ->
            val trimmed = contentId.trim()
            if (trimmed.isBlank()) return@forEach
            put(trimmed, imdb)
            put(stripEpisodeShapedContentId(trimmed), imdb)
        }
    }
}

internal fun watchProgressTypesCanCollapse(left: String, right: String): Boolean {
    if (left.equals(right, ignoreCase = true)) return true
    return left.isSeriesTvAlias() && right.isSeriesTvAlias()
}

/**
 * Same logical episode: canonical series id + season + episode, or the same
 * playback id with the same season and episode. Titles are never an identity.
 * `series` and `tv` share a key; `anime` and other addon types stay distinct
 * unless both rows already use that same type.
 */
internal fun watchProgressEntriesShareEpisodeIdentity(
    left: WatchProgressEntry,
    right: WatchProgressEntry,
    imdbIdByContentId: Map<String, String> = emptyMap(),
): Boolean {
    if (left.seasonNumber != right.seasonNumber || left.episodeNumber != right.episodeNumber) {
        return false
    }
    val leftType = left.parentMetaType.ifBlank { left.contentType }
    val rightType = right.parentMetaType.ifBlank { right.contentType }
    if (!watchProgressTypesCanCollapse(leftType, rightType)) return false
    val leftId = canonicalSeriesContentId(left.parentMetaId, imdbIdByContentId)
    val rightId = canonicalSeriesContentId(right.parentMetaId, imdbIdByContentId)
    if (leftId.isNotBlank() && leftId == rightId) return true
    return left.videoId.isNotBlank() && left.videoId == right.videoId
}

internal data class WatchProgressDuplicateRemoval(
    val removed: WatchProgressEntry,
    val kept: WatchProgressEntry,
)

internal data class WatchProgressDuplicateCollapse(
    val kept: List<WatchProgressEntry>,
    val removals: List<WatchProgressDuplicateRemoval>,
)

/**
 * The delete RPC is invoked with progress keys only. Its SQL is not in this
 * repo, and a same-`content_id` delete could also remove the winner if the
 * function were content-scoped. Remote cleanup therefore runs only when the
 * loser row is stored under a different content id. The caller still drops the
 * loser locally in both cases.
 */
internal fun WatchProgressDuplicateRemoval.deletesDistinctContentId(): Boolean {
    if (removed.resolvedProgressKey() == kept.resolvedProgressKey()) return false
    return removed.parentMetaId.trim() != kept.parentMetaId.trim()
}

internal fun collapseDuplicateWatchProgressEntries(
    entries: Collection<WatchProgressEntry>,
    imdbIdByContentId: Map<String, String> = emptyMap(),
): WatchProgressDuplicateCollapse {
    val indexed = entries.toList()
    if (indexed.size < 2) {
        return WatchProgressDuplicateCollapse(kept = indexed, removals = emptyList())
    }
    val parent = IntArray(indexed.size) { index -> index }
    fun find(index: Int): Int {
        var current = index
        while (parent[current] != current) {
            parent[current] = parent[parent[current]]
            current = parent[current]
        }
        return current
    }
    fun union(left: Int, right: Int) {
        val leftRoot = find(left)
        val rightRoot = find(right)
        if (leftRoot != rightRoot) parent[rightRoot] = leftRoot
    }
    for (left in indexed.indices) {
        for (right in left + 1 until indexed.size) {
            if (
                watchProgressEntriesShareEpisodeIdentity(
                    left = indexed[left],
                    right = indexed[right],
                    imdbIdByContentId = imdbIdByContentId,
                )
            ) {
                union(left, right)
            }
        }
    }
    val kept = mutableListOf<WatchProgressEntry>()
    val removals = mutableListOf<WatchProgressDuplicateRemoval>()
    indexed.indices.groupBy(::find).values.forEach { group ->
        val members = group.map { index -> indexed[index] }
        val winner = members.reduce { incumbent, candidate ->
            if (candidate.outranksDuplicate(incumbent)) candidate else incumbent
        }
        kept += winner
        members.forEach { member ->
            if (member.resolvedProgressKey() == winner.resolvedProgressKey()) return@forEach
            removals += WatchProgressDuplicateRemoval(removed = member, kept = winner)
        }
    }
    return WatchProgressDuplicateCollapse(kept = kept, removals = removals)
}

private fun WatchProgressEntry.outranksDuplicate(other: WatchProgressEntry): Boolean {
    if (lastUpdatedEpochMs != other.lastUpdatedEpochMs) {
        return lastUpdatedEpochMs > other.lastUpdatedEpochMs
    }
    return lastPositionMs > other.lastPositionMs
}

private fun imdbHint(value: String?): String? {
    val trimmed = value?.trim().orEmpty()
    if (!trimmed.startsWith("tt") || trimmed.length <= 2) return null
    if (!trimmed.substring(2).all { char -> char.isDigit() }) return null
    return trimmed
}

private fun String.isSeriesTvAlias(): Boolean =
    equals("series", ignoreCase = true) || equals("tv", ignoreCase = true)
