package com.bitchord.app.player

import com.bitchord.app.ui.kit.tr
import com.music.bitchord.data.model.Song
import kotlinx.serialization.Serializable
import java.util.Locale

/** One song in the queue. */
@Serializable
data class QueueEntry(
    val id: String,
    val title: String,
    val artist: String,
    /** `yt:` and an id, `src:` and a key, an address, or a file's path. */
    val source: String,
    val thumbnailUrl: String? = null,
    val durationText: String? = null,
    val albumName: String? = null,
    val isLocal: Boolean = false,
    val fromAutoplay: Boolean = false,
    val artistId: String? = null,
    val albumId: String? = null,
    val setVideoId: String? = null,
    /** Where it stands in the list it came from; null for what the listener added. */
    val contextOrder: Int? = null,
    val isExplicit: Boolean? = null,
    val isVideo: Boolean = false,
    val feedbackToken: String? = null,
) {
    val videoId: String? get() = if (source.startsWith("yt:")) source.substring(3) else if (isLocal || source.startsWith("smb://")) null else id
    val itemText: String get() = listOf(title, artist, albumName.orEmpty()).filter { it.isNotEmpty() }.joinToString(" ")
    val durationSeconds: Double get() = secondsOf(durationText) ?: 0.0

    fun sameAlbum(other: QueueEntry): Boolean =
        !albumId.isNullOrEmpty() && albumId == other.albumId ||
            !albumName.isNullOrEmpty() && albumName == other.albumName && artist == other.artist

    fun song() = Song(videoId ?: id, title, artist, thumbnailUrl, durationText, artistId, albumId, albumName, isVideo, setVideoId, fromAutoplay, isExplicit = isExplicit)

    companion object {
        fun youtube(
            videoId: String, title: String, artist: String, thumbnailUrl: String? = null, durationText: String? = null, albumName: String? = null,
            artistId: String? = null, albumId: String? = null, setVideoId: String? = null, fromAutoplay: Boolean = false,
            isExplicit: Boolean? = null, isVideo: Boolean = false, feedbackToken: String? = null,
        ) = QueueEntry(videoId, title, artist, "yt:$videoId", thumbnailUrl, durationText, albumName, false, fromAutoplay, artistId, albumId,
            setVideoId, null, isExplicit, isVideo, feedbackToken)

        fun from(song: Song): QueueEntry = QueueEntry(
            song.videoId, song.title, song.artist, song.localPath ?: "yt:${song.videoId}", song.thumbnailUrl, song.durationText, song.albumName,
            isLocal = song.localPath != null, artistId = song.artistId, albumId = song.albumId, isExplicit = song.isExplicit, isVideo = song.isVideo,
        )

        fun secondsOf(text: String?): Double? {
            val parts = text.orEmpty().split(":").mapNotNull { it.trim().toDoubleOrNull() }
            return when (parts.size) {
                2 -> parts[0] * 60 + parts[1]
                3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
                else -> null
            }
        }

        fun time(seconds: Double): String {
            val total = if (seconds.isFinite()) Math.round(seconds).toInt().coerceAtLeast(0) else 0
            return if (total >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)
            else String.format(Locale.ROOT, "%d:%02d", total / 60, total % 60)
        }
    }
}

enum class RepeatMode { Off, All, One }

/** Which rows a queue holds and in what order they come. */
object QueuePolicy {
    enum class Tier { User, Context, Autoplay }

    const val REFILL_BELOW = 3
    const val AUTOPLAY_TARGET = 8
    const val COMMITTED_ROWS = 2
    const val SEQUENCING_ROWS = 10

    fun tier(entry: QueueEntry) = if (entry.fromAutoplay) Tier.Autoplay else if (entry.contextOrder == null) Tier.User else Tier.Context

    fun upcoming(queue: List<QueueEntry>, after: Int, tier: Tier): List<Int> = queue.indices.filter { it > after && tier(queue[it]) == tier }

    fun title(tier: Tier, context: String?): String = when (tier) {
        Tier.User -> tr("From Queue")
        Tier.Autoplay -> tr("From AutoPlay")
        Tier.Context -> context?.trim().orEmpty().let { if (it.isEmpty()) tr("From Queue") else tr("From %@", it) }
    }

    fun order(queue: List<QueueEntry>, after: Int, automix: Boolean, shuffle: Boolean, scores: List<Double>): List<QueueEntry> {
        val rows = upcoming(queue, after, Tier.Context)
        val ordered = when {
            automix -> ranked(rows, scores)
            shuffle -> rows.shuffled()
            else -> rows.sortedBy { queue[it].contextOrder ?: 0 }
        }
        return replacing(queue, rows, ordered.map { queue[it] })
    }

    fun ranked(rows: List<Int>, scores: List<Double>): List<Int> = rows.sortedWith(compareByDescending<Int> { scores.getOrElse(it) { 0.0 } }.thenBy { it })

    fun replacing(queue: List<QueueEntry>, rows: List<Int>, with: List<QueueEntry>): List<QueueEntry> =
        queue.toMutableList().apply { rows.zip(with).forEach { (row, entry) -> this[row] = entry } }

    /** A list that is playing is what was asked for: nothing is put after it until it is about to end. */
    fun fillRoom(queue: List<QueueEntry>, after: Int) = if (upcoming(queue, after, Tier.Context).size >= REFILL_BELOW) 0 else AUTOPLAY_TARGET - upcoming(queue, after, Tier.Autoplay).size

    fun score(fit: Double?, affinity: Double, playedAt: Double?, now: Double): Double {
        val recent = (playedAt ?: 0.0) > now - 14 * 24 * 3600 * 1000.0
        val novelty = if (playedAt == null) 1.0 else if (recent) 0.0 else 0.65
        return (fit ?: 0.5) * 0.60 + affinity * 0.25 + novelty * 0.15 - if (recent) 0.25 else 0.0
    }
}

/** A long list is not queued whole: this much of it stands ahead, and more follows. */
object QueueWindow {
    const val AHEAD = 25
    const val LOW_WATER = 12

    fun initial(count: Int, selected: Int): IntRange {
        if (count <= 0) return IntRange.EMPTY
        val at = selected.coerceIn(0, count - 1)
        return maxOf(0, at - 1) until minOf(count, at + AHEAD + 1)
    }

    fun appendCount(upcoming: Int, remaining: Int): Int = if (upcoming > LOW_WATER || remaining <= 0) 0 else minOf(maxOf(0, AHEAD - upcoming), remaining)
}
