import Foundation
import BitChordShared
import Observation
import os
#if os(iOS)
import UIKit
#if DEBUG
import AVFoundation
#endif
#else
import AppKit
#endif

// Likes, ratings and the live position.
extension PlaybackController {
    /// The heart in the player, for whatever is playing.
    func toggleLike() {
        guard let current else { return }
        toggleLike(current)
    }

    /// Whether a song is liked: here, or in the account.
    func isLiked(_ entry: QueueEntry) -> Bool {
        _ = LikeStore.shared.epoch
        if LikedSongs.shared.holds(entry) { return true }
        guard AppServices.shared.auth.signedIn, let id = entry.videoId else { return false }
        return LibraryActions.cachedLike(id) == "LIKE"
    }

    func toggleLike(_ entry: QueueEntry) {
        Task { @MainActor [weak self] in
            if let failure = await self?.toggleLikeAndWait(entry) { self?.lastError = failure }
        }
    }

    /// Kept on this device at once. With an account that is told too, and when
    /// it refuses, both are as they were.
    func toggleLikeAndWait(_ entry: QueueEntry) async -> String? {
        let like = !isLiked(entry), was = LikedSongs.shared.holds(entry)
        LikedSongs.shared.set(entry, liked: like)
        guard AppServices.shared.auth.signedIn, let id = entry.videoId,
              (LibraryActions.cachedLike(id) == "LIKE") != like else { return nil }
        let generation = PageSession.generation()
        let failure = await LibraryActions.toggleLike(videoId: id)
        if failure != nil { LikedSongs.shared.set(entry, liked: was) }
        refreshAfterRating(failure: failure, sessionGeneration: generation)
        return failure
    }

    /// The heart for a named track — the row swipe and the long-press menu use
    /// this one, so there is a single like path rather than three that disagree.
    ///
    /// `LibraryActions.toggleLike` owns the optimistic write and its rollback;
    /// this adds the reporting, which every call site used to skip by writing
    /// the result to `_`. A refused rating was therefore invisible *and*
    /// permanent — the heart kept a status the account did not have. `lastError`
    /// is the app's single failure surface (RootView turns it into a toast), so
    /// a like that YouTube refuses is said out loud in the same place a
    /// playback failure is.
    func toggleLikeAndWait(videoId: String) async -> String? {
        // Known by more than its id when it is in the queue.
        if let entry = queue.first(where: { $0.videoId == videoId }) { return await toggleLikeAndWait(entry) }
        let generation = PageSession.generation()
        let failure = await LibraryActions.toggleLike(videoId: videoId)
        refreshAfterRating(failure: failure, sessionGeneration: generation)
        return failure
    }

    func rateTrack(videoId: String, status: String) async -> String? {
        let generation = PageSession.generation()
        let previous = LibraryActions.cachedLike(videoId)
        let failure = await LibraryActions.rate(videoId: videoId, status: status)
        if generation == PageSession.generation() {
            if failure != nil { LikeStore.shared.set(videoId, previous) }
            if failure == nil, status != "LIKE", let kept = LikedSongs.shared.songs.first(where: { $0.videoId == videoId }) {
                LikedSongs.shared.set(kept, liked: false)
            }
            // The one rating that edits what is already queued: a disliked
            // recommendation leaves the tail. Nothing else moves.
            if failure == nil, status == "DISLIKE" {
                let before = queue.count
                queue = queue.enumerated().filter {
                    $0.offset <= playingIndex || !$0.element.fromAutoplay || youtubeVideoID(for: $0.element) != videoId
                }.map(\.element)
                if queue.count != before { persistSession(); syncEngineQueueNext() }
            }
            refreshAfterRating(failure: failure, sessionGeneration: generation)
        }
        return failure
    }

    func refreshAfterRating(failure: String?, sessionGeneration: Int64) {
        guard failure == nil, sessionGeneration == PageSession.generation() else { return }
        maybeAutoplay(force: true)
    }

    /// Keeps the star among the system's own controls as it is here, whatever
    /// changes it: another song, a tap in a list, an answer from the account.
    func followLiked() {
        let liked = withObservationTracking { isLiked } onChange: { [weak self] in
            Task { @MainActor in self?.followLiked() }
        }
        nowPlaying.updateLiked(liked)
    }

    var isLiked: Bool {
        current.map(isLiked) ?? false
    }

    /// The transport position, advanced between engine polls.
    ///
    /// `position` is the engine's answer, four times a second. Judging a word
    /// highlight against it means the highlight can only change on those four
    /// ticks — up to 250 ms late, in 250 ms steps, and frozen for as long as the
    /// engine is not reporting. Upstream keeps a reconciler and a per-frame
    /// advance for exactly this ([LyricClock]), added on the grounds that a
    /// twice-a-second clock is "far too coarse for a highlight".
    ///
    /// So the lyric pane reads this instead: the last reported position plus the
    /// wall clock since it arrived, which the pane drives at frame rate through
    /// a `TimelineView(.animation)`.
    ///
    /// Only while `state == .playing`, deliberately. Paused, buffering or
    /// seeking, the answer is exactly `position` — interpolation must never
    /// invent motion the engine is not making. A stalled tick is answered by a
    /// fresh engine reading rather than a long extrapolation.
    ///
    /// The listener's playback-rate setting is included; omitting it made every
    /// lyric drift steadily whenever playback was slower or faster than 1×. A
    /// beatmatched transition can still stretch the incoming by up to 5 %, which
    /// over one 250 ms poll is at most 12 ms before the next engine sample.
    ///
    /// The engine itself answers whenever it is the one playing: it knows what
    /// has really left the speaker, where a report plus the time since runs on
    /// through a pause's restart, a mix's queue and the output's own delay.
    func livePosition(at now: Date) -> Double {
        guard state == .playing else { return position }
        if dolbyRenderer == nil, !CastManager.shared.isCasting { return engine.heardPositionSeconds() }
        let elapsed = now.timeIntervalSince(positionSampledAt)
        guard elapsed > 0 else { return position }
        // A late tick (main thread busy during a transition burst) used to
        // freeze this at the last sample, which the video sync read as the
        // picture running ~1 s ahead and seeked it backwards. Past one poll
        // interval, ask the engine instead of extrapolating or freezing.
        guard elapsed < 0.4 else { return playbackPosition }
        return position + elapsed * playbackRate
    }

    func youtubeVideoID(for entry: QueueEntry) -> String? {
        if entry.source.hasPrefix("yt:") { return entry.videoId }
        return entry.isLocal ? DownloadStore.shared.selectedYouTubeVideoId(for: entry.source) : nil
    }

    var recommendationContext: AutoplayRefreshState.Context? {
        guard autoplayEnabled, repeatMode != .all, let current,
              let id = youtubeVideoID(for: current), state != .stopped,
              // Hold autoplay while a Spotify context still has matches
              // pending: recommendations must not insert ahead of tracks the
              // feeder has not released yet. The sentinel is only ever set for
              // Spotify contexts, so other contexts are unaffected.
              playbackContextContinuation != SpotifyPlaybackPolicy.pendingContinuationSentinel
        else { return nil }
        return .init(
            source: "yt:\(id)", index: playingIndex, playbackGeneration: playGeneration,
            queueEditRevision: queueEditRevision, sessionGeneration: PageSession.generation()
        )
    }
}
