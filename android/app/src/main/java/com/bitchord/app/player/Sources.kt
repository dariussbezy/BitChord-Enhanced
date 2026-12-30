package com.bitchord.app.player

import com.bitchord.app.ui.kit.tr
import com.music.bitchord.data.sources.SourceActivity
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.StreamVerification
import com.music.bitchord.data.sources.TrackMatcher

/** The listener's own sources and add-ons. */
object Sources {
    private fun target(entry: QueueEntry, seconds: Int? = entry.durationSeconds.toInt().takeIf { it > 0 }) =
        TrackMatcher.Target(entry.title, entry.artist, seconds, entry.albumName, entry.isExplicit, entry.isVideo)

    /** The stream of a song found in an add-on. */
    suspend fun stream(entry: QueueEntry): ResolvedSource {
        val key = SourceRegistry.parseTrackKey(entry.source) ?: throw StreamError(tr("That source had no stream"))
        val stream = SourceResolver.resolve(key.first, key.second, target(entry)) ?: throw StreamError(tr("That source had no stream"))
        return ResolvedSource(stream.url, stream.headers, stream.format.kbps ?: 0, stream.format.isLossless == true, stream.format.codec, stream.durationSec,
            origin = ResolvedSource.Origin.Substitute)
    }

    /** What the addons did for a song goes into the log the listener can send. */
    fun tell() {
        SourceActivity.listen { Log.note(it) }
        StreamVerification.registerOpener { Streams.look(it) }
    }

    val canImprove: Boolean get() = runCatching { SourceResolver.canSubstituteForYouTube() }.getOrDefault(false)
}
