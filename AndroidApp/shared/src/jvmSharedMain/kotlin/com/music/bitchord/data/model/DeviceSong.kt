package com.music.bitchord.data.model

import com.music.bitchord.data.sources.SourceTrackKeys

/** Device, remote-file and downloaded source tracks retain the device's like store. */
fun Song.usesDeviceLikes(): Boolean = localUri != null &&
    (videoId.startsWith("content://") || videoId.startsWith("file://") ||
        videoId.startsWith("webdav:") || videoId.startsWith("smb:") ||
        SourceTrackKeys.parse(videoId) != null)

/**
 * Which like store [this] song's heart reads and writes. An in-app YouTube
 * download keeps the account's rating while there is an account; signed out
 * there is none, and every song is liked in this device's own Liked playlist.
 */
fun Song.usesDeviceLikes(signedIn: Boolean): Boolean = usesDeviceLikes() || !signedIn

/** What the device's playlists know a song by: its file, or its place in the catalogue. */
val Song.deviceKey: String get() = localUri ?: videoId
