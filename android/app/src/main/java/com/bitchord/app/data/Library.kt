package com.bitchord.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.player.QueueEntry
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.model.LikeStatus
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** The songs with a star, kept on this phone whether or not there is an account. */
object LikedSongs {
    var songs by mutableStateOf<List<QueueEntry>>(emptyList()); private set
    private var keys: Set<String> = emptySet()

    fun load() {
        songs = Files.read("liked.json", ListSerializer(QueueEntry.serializer())).orEmpty()
        keys = songs.map(::key).toSet()
    }

    private fun key(entry: QueueEntry) = entry.videoId ?: entry.id
    fun holds(entry: QueueEntry): Boolean { songs; return key(entry) in keys }
    fun byVideo(id: String) = songs.firstOrNull { it.videoId == id }

    fun set(entry: QueueEntry, liked: Boolean) {
        val key = key(entry)
        if ((key in keys) == liked) return
        songs = if (liked) listOf(entry.copy(fromAutoplay = false, contextOrder = null, setVideoId = null, feedbackToken = null)) + songs
        else songs.filter { key(it) != key }
        keys = songs.map(::key).toSet()
        Files.write("liked.json", ListSerializer(QueueEntry.serializer()), songs)
    }
}

/** What the account thinks of the songs seen in this session. */
object Likes {
    var epoch by mutableIntStateOf(0); private set

    /** The shared code notes what it reads on a page; the screens hear of it here. */
    fun start() { com.bitchord.app.player.Player.scope.launch { LikeState.overrides.collect { epoch++ } } }

    fun of(videoId: String): LikeStatus? { epoch; return LikeState.get(videoId) }
    fun note(videoId: String, status: LikeStatus) = LikeState.set(videoId, status)
    fun clear() = LikeState.clear()

    fun liked(entry: QueueEntry): Boolean = LikedSongs.holds(entry) || Auth.signedIn && entry.videoId?.let(::of) == LikeStatus.LIKE

    /** Says it to YouTube; what comes back is why it did not work, or null. */
    suspend fun rate(videoId: String, status: LikeStatus): String? {
        val before = of(videoId) ?: LikeStatus.INDIFFERENT
        note(videoId, status)
        return try {
            Innertube.rate(videoId, status)
            null
        } catch (e: Exception) {
            note(videoId, before)
            Auth.reportIfExpired(e.message)
            e.message ?: e.toString()
        }
    }
}

/** What was heard, by month: for Replay, the shelves at the top of Home, and the order of a mix. */
object Listening {
    @Serializable
    data class Track(
        val id: String, val title: String, val artist: String, val album: String? = null, val albumId: String? = null, val artistId: String? = null,
        val art: String? = null, val ms: Double = 0.0, val plays: Int = 0, val last: Double? = null,
    ) {
        fun entry(): QueueEntry = QueueEntry(id, title, artist, if (id.startsWith("/") || ':' in id) id else "yt:$id", art, albumName = album,
            isLocal = id.startsWith("/"), artistId = artistId, albumId = albumId)
    }

    @Serializable
    data class Month(
        val month: String, val tracks: Map<String, Track> = emptyMap(), val hours: List<Double> = List(24) { 0.0 }, val days: Map<Int, Double> = emptyMap(),
        /** By day, for the week that runs over two months. */
        val dayTracks: Map<String, Map<String, Track>> = emptyMap(), val dayHours: Map<String, List<Double>> = emptyMap(),
    )

    class Name(val name: String, val sub: String?, val art: String?, val id: String?, val ms: Double, val plays: Int)

    private const val KEPT_DAYS = 21
    private const val MAX_TRACKS = 600
    private var open = Month(YearMonth.now().toString())
    private var past: Map<String, Month>? = null
    private var current: String? = null
    private var sampledAt = 0L
    private var played = 0.0
    private var counted = false
    private var savedAt = 0L
    /** Goes up when a song is counted: the shelves look again. */
    var epoch by mutableIntStateOf(0); private set

    private fun folder() = Files.file("listening").apply { mkdirs() }

    fun load() { open = Files.read("listening/${YearMonth.now()}.json", Month.serializer()) ?: open }

    private fun older(): Map<String, Month> = past ?: folder().listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        .filter { it.nameWithoutExtension != open.month }.mapNotNull { Files.read(it, Month.serializer()) }.associateBy { it.month }.also { past = it }

    /** Called about once a second while something plays. */
    fun sample(entry: QueueEntry, seconds: Double) {
        val now = System.currentTimeMillis()
        if (entry.id != current) {
            current = entry.id; sampledAt = now; played = 0.0; counted = false
            return
        }
        val step = ((now - sampledAt) / 1000.0).coerceIn(0.0, 4.0)
        sampledAt = now
        if (step <= 0) return
        played += step
        val counts = !counted && played >= if (seconds > 0) (seconds / 2).coerceIn(30.0, 240.0) else 30.0
        if (counts) counted = true
        record(entry, step * 1000, counts, now)
        if (now - savedAt > 60_000) save()
        if (counts) epoch++
    }

    fun resumed() { sampledAt = System.currentTimeMillis() }

    private fun record(entry: QueueEntry, ms: Double, counts: Boolean, now: Long) {
        val at = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val month = YearMonth.from(at).toString()
        if (month != open.month) { save(); past = null; open = Files.read("listening/$month.json", Month.serializer()) ?: Month(month) }
        fun added(old: Track?): Track = (old ?: Track(entry.id, entry.title, entry.artist)).let {
            it.copy(title = entry.title, artist = entry.artist, album = it.album ?: entry.albumName, albumId = it.albumId ?: entry.albumId,
                artistId = it.artistId ?: entry.artistId, art = it.art ?: entry.thumbnailUrl, ms = it.ms + ms, plays = it.plays + if (counts) 1 else 0,
                last = now.toDouble())
        }
        val day = LocalDate.from(at).toString()
        val hour = at.hour
        val today = open.dayTracks[day].orEmpty()
        val todayHours = open.dayHours[day] ?: List(24) { 0.0 }
        var tracks = open.tracks + (entry.id to added(open.tracks[entry.id]))
        if (tracks.size > MAX_TRACKS) tracks = tracks - tracks.values.minBy { it.ms }.id
        open = open.copy(
            tracks = tracks,
            hours = open.hours.mapIndexed { i, v -> if (i == hour) v + ms else v },
            days = open.days + (at.dayOfMonth to (open.days[at.dayOfMonth] ?: 0.0) + ms),
            dayTracks = (open.dayTracks + (day to today + (entry.id to added(today[entry.id])))).toSortedMap().entries.toList().takeLast(KEPT_DAYS).associate { it.key to it.value },
            dayHours = (open.dayHours + (day to todayHours.mapIndexed { i, v -> if (i == hour) v + ms else v })).toSortedMap().entries.toList().takeLast(KEPT_DAYS).associate { it.key to it.value },
        )
    }

    fun save() {
        savedAt = System.currentTimeMillis()
        if (open.tracks.isNotEmpty()) Files.write("listening/${open.month}.json", Month.serializer(), open)
    }

    fun months(): List<Month> = older().values + open

    fun clear() {
        folder().listFiles().orEmpty().forEach { it.delete() }
        open = Month(YearMonth.now().toString()); past = null; epoch++
    }

    fun merged(months: List<Month> = months()): List<Track> {
        val all = HashMap<String, Track>()
        for (month in months) for (track in month.tracks.values) all[track.id] = join(all[track.id], track)
        return all.values.toList()
    }

    fun join(one: Track?, other: Track): Track = if (one == null) other else {
        val later = if ((other.last ?: 0.0) >= (one.last ?: 0.0)) other else one
        later.copy(ms = one.ms + other.ms, plays = one.plays + other.plays, album = later.album ?: one.album, albumId = later.albumId ?: one.albumId,
            artistId = later.artistId ?: one.artistId, art = later.art ?: one.art)
    }

    fun recent(limit: Int = 30): List<Track> { epoch; return merged().sortedByDescending { it.last ?: 0.0 }.take(limit) }

    fun since(day: LocalDate): List<Track> {
        val all = HashMap<String, Track>()
        for (month in months()) for ((key, tracks) in month.dayTracks) {
            if (LocalDate.parse(key) < day) continue
            for (track in tracks.values) all[track.id] = join(all[track.id], track)
        }
        return all.values.toList()
    }

    fun primaryArtist(credit: String): String? =
        credit.split(',', '&', '/').firstOrNull()?.trim()?.replace(Regex("(?i)\\s+(feat\\.?|ft\\.?|x)\\s+.*$"), "")?.takeIf { it.isNotEmpty() }

    fun artists(tracks: List<Track> = merged()): List<Name> = tracks.groupBy { primaryArtist(it.artist)?.lowercase() }.filterKeys { it != null }.values.map { rows ->
        val top = rows.maxBy { it.ms }
        Name(primaryArtist(top.artist)!!, null, top.art, rows.firstNotNullOfOrNull { it.artistId }, rows.sumOf { it.ms }, rows.sumOf { it.plays })
    }.sortedByDescending { it.ms }

    fun albums(tracks: List<Track> = merged()): List<Name> = tracks.filter { !it.album.isNullOrEmpty() }
        .groupBy { it.album!!.lowercase() + "|" + primaryArtist(it.artist)?.lowercase() }.values.map { rows ->
            val top = rows.maxBy { it.ms }
            Name(top.album!!, top.artist, top.art, rows.firstNotNullOfOrNull { it.albumId }, rows.sumOf { it.ms }, rows.sumOf { it.plays })
        }.sortedByDescending { it.ms }

    private var taste: Pair<Long, Map<String, Double>>? = null

    /** How much each of the ten favourite artists is liked, from 1 down. */
    fun affinity(): Map<String, Double> {
        val now = System.currentTimeMillis()
        taste?.takeIf { now - it.first < 600_000 }?.let { return it.second }
        return artists().take(10).mapIndexed { rank, artist -> artist.name.lowercase() to 1.0 - rank / 10.0 }.toMap().also { taste = now to it }
    }

    fun lastPlayed(): Map<String, Double> = merged().mapNotNull { track -> track.last?.let { track.id to it } }.toMap()
}
