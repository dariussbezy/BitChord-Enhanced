package com.bitchord.app.data

import android.content.Context
import android.net.nsd.NsdServiceInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.App
import com.bitchord.app.player.CastServer
import com.bitchord.app.player.Nearby
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.tr
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Collator
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** Where a shared folder is: `smb://server:port/share/folder`. */
@Serializable
data class ShareAddress(val host: String, val port: Int = 445, val share: String = "", val folder: String = "") {
    private val authority get() = "smb://" + (if (':' in host) "[$host]" else host) + if (port != 445) ":$port" else ""
    fun source(path: String) = "$authority/$share/$path"
    /** The path inside the share, for a source that lies on it. */
    fun path(source: String): String? = source.takeIf { it.startsWith("$authority/$share/") }?.removePrefix("$authority/$share/")?.takeIf { it.isNotEmpty() && (folder.isEmpty() || it == folder || it.startsWith("$folder/")) }
    val shown: String get() = listOf(host + if (port != 445) ":$port" else "", share, folder).filter { it.isNotEmpty() }.joinToString("/")

    companion object {
        fun parse(raw: String): ShareAddress? {
            val text = raw.trim().replace('\\', '/').let { if (it.startsWith("smb://", true)) it.drop(6) else it }.trimStart('/')
            val parts = text.split('/').filter { it.isNotEmpty() }
            val (host, port) = split(parts.firstOrNull() ?: return null)
            return if (host.isEmpty()) null else ShareAddress(host, port, parts.getOrNull(1).orEmpty(), parts.drop(2).joinToString("/"))
        }
        private fun split(raw: String): Pair<String, Int> {
            val text = raw.trim().lowercase()
            fun port(from: String) = from.toIntOrNull()?.takeIf { it in 1..65_535 } ?: 445
            if (text.startsWith("[")) return text.drop(1).substringBefore(']') to port(text.substringAfter(']').removePrefix(":"))
            if (text.count { it == ':' } != 1) return text to 445
            val (host, end) = text.split(':')
            return if (end.toIntOrNull() != null) host to port(end) else text to 445
        }
    }
}

/** Why a server did not do what it was asked, in words. */
class ShareError(val kind: Kind) : IOException(kind.name) {
    enum class Kind(val words: String) {
        WrongPassword("The server did not accept that user name and password."), Unreachable("Couldn’t reach that server."), NoShare("That share wasn’t found on the server."),
        NoFile("That file wasn’t found on the share."), Denied("You don’t have permission to read that."), Unsupported("That server requires a newer kind of SMB than this app supports."), Slow("The server took too long to answer."),
    }
    override val message: String get() = tr(kind.words)

    companion object {
        fun of(error: Throwable): ShareError {
            for (one in generateSequence(error) { it.cause }.take(8)) {
                if (one is ShareError) return one
                if (one is SMBApiException) when (one.status) {
                    NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_PASSWORD_EXPIRED, NtStatus.STATUS_ACCOUNT_DISABLED, NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED -> return ShareError(Kind.WrongPassword)
                    NtStatus.STATUS_ACCESS_DENIED -> return ShareError(Kind.Denied)
                    NtStatus.STATUS_BAD_NETWORK_NAME -> return ShareError(Kind.NoShare)
                    NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NO_SUCH_FILE, NtStatus.STATUS_NOT_A_DIRECTORY -> return ShareError(Kind.NoFile)
                    NtStatus.STATUS_NOT_SUPPORTED -> return ShareError(Kind.Unsupported)
                    else -> Unit
                }
                if (one is java.util.concurrent.TimeoutException) return ShareError(Kind.Slow)
            }
            return ShareError(Kind.Unreachable)
        }
    }
}

/** One signed-in line to a server. It comes back by itself after the phone slept or changed networks. */
internal class ShareClient(val address: ShareAddress, private val user: String, private val password: String, private val domain: String?) {
    class Entry(val path: String, val folder: Boolean, val size: Long)
    private class Line(val client: SMBClient, val connection: Connection, val session: Session) { val shares = HashMap<String, DiskShare>() }
    private class Opened(val file: com.hierynomus.smbj.share.File, val size: Long, var used: Long, var readers: Int = 0)

    /** Where it answers now, if it announced itself anew under another address. */
    @Volatile var host = address.host
    private var line: Line? = null
    private val files = LinkedHashMap<String, Opened>()

    @Synchronized private fun line(): Line {
        line?.takeIf { it.connection.isConnected }?.let { return it }
        close()
        // Written in the app itself, as Android's own provider lacks what the protocol signs with.
        val client = SMBClient(SmbConfig.builder().withSecurityProvider(BCSecurityProvider()).withTimeout(20, TimeUnit.SECONDS).withSocketFactory(Quick).withDfsEnabled(false).build())
        try {
            val connection = client.connect(host, address.port)
            fun enter(who: AuthenticationContext) = connection.authenticate(who)
            val session = if (user.isNotEmpty()) enter(AuthenticationContext(user, password.toCharArray(), domain)) else try { enter(AuthenticationContext.guest()) } catch (e: Exception) { if (ShareError.of(e).kind != ShareError.Kind.WrongPassword) throw e; enter(AuthenticationContext.anonymous()) }
            return Line(client, connection, session).also { line = it }
        } catch (e: Throwable) { runCatching { client.close() }; throw e }
    }

    private fun disk(name: String = address.share): DiskShare { val line = line(); return synchronized(this) { line.shares[name]?.takeIf { it.isConnected } ?: (line.session.connectShare(name) as? DiskShare ?: throw ShareError(ShareError.Kind.NoShare)).also { line.shares[name] = it } } }

    /** Once more on a new line if the old one had gone without a word. */
    private fun <T> act(body: () -> T): T {
        val fresh = line == null
        return try { body() } catch (e: Exception) {
            val why = ShareError.of(e)
            if (fresh || why.kind != ShareError.Kind.Unreachable && why.kind != ShareError.Kind.Slow) throw why
            close()
            try { body() } catch (again: Exception) { throw ShareError.of(again) }
        }
    }

    fun shares(): List<String> = act { ServerService(SMBTransportFactories.SRVSVC.getTransport(line().session)).shares1.filter { it.type and 0x0FFFFFFF == 0 && !it.netName.endsWith("$") }.map { it.netName }.sortedWith(natural) }

    fun list(folder: String): List<Entry> = act {
        disk().list(folder.replace('/', '\\')).filter { it.fileName != "." && it.fileName != ".." && !it.fileName.startsWith(".") && it.fileAttributes and (FileAttributes.FILE_ATTRIBUTE_HIDDEN.value or FileAttributes.FILE_ATTRIBUTE_SYSTEM.value) == 0L }
            .map { Entry(if (folder.isEmpty()) it.fileName else folder + "/" + it.fileName, it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L, it.endOfFile) }
    }

    /** Players read a file a piece at a time: it stays open between two of them. */
    fun reader(path: String): CastServer.Reader {
        val opened = act { take(path) }
        return CastServer.Reader(opened.size, { at, count -> act { val file = if (synchronized(this) { files[path] === opened }) opened else take(path).also { synchronized(this) { it.readers-- } }; val buffer = ByteArray(count); val got = file.file.read(buffer, at, 0, count); if (got <= 0) ByteArray(0) else if (got == count) buffer else buffer.copyOf(got) } },
            { synchronized(this) { opened.readers--; opened.used = System.currentTimeMillis() }; tidy() })
    }
    fun bytes(path: String, most: Int = 12_000_000): ByteArray { val from = reader(path); try { val size = minOf(from.size, most.toLong()).toInt(); val all = ByteArray(size); var at = 0; while (at < size) { val piece = from.read(at.toLong(), minOf(256 * 1024, size - at)); if (piece.isEmpty()) break; piece.copyInto(all, at); at += piece.size }; return all.copyOf(at) } finally { from.close() } }

    private fun take(path: String): Opened {
        synchronized(this) { files[path]?.let { it.readers++; return it } }
        val file = disk().openFile(path.replace('/', '\\'), EnumSet.of(AccessMask.GENERIC_READ), null, EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ), SMB2CreateDisposition.FILE_OPEN, null)
        return synchronized(this) { Opened(file, file.fileInformation.standardInformation.endOfFile, System.currentTimeMillis(), 1).also { files[path] = it } }
    }
    private fun tidy() { val old = synchronized(this) { files.entries.filter { it.value.readers <= 0 && (files.size > 4 || System.currentTimeMillis() - it.value.used > 60_000) }.map { files.remove(it.key)!! } }; old.forEach { runCatching { it.file.close() } } }

    @Synchronized fun close() { val old = line; line = null; files.clear(); if (old != null) Thread { runCatching { old.client.close() } }.start() }

    /** Four seconds to pick up, instead of Android's two minutes. */
    private object Quick : javax.net.SocketFactory() {
        private fun make(host: java.net.InetSocketAddress) = java.net.Socket().apply { tcpNoDelay = true; connect(host, 4_000) }
        override fun createSocket() = java.net.Socket()
        override fun createSocket(host: String, port: Int) = make(java.net.InetSocketAddress(host, port))
        override fun createSocket(host: String, port: Int, local: java.net.InetAddress?, localPort: Int) = createSocket(host, port)
        override fun createSocket(host: java.net.InetAddress, port: Int) = make(java.net.InetSocketAddress(host, port))
        override fun createSocket(host: java.net.InetAddress, port: Int, local: java.net.InetAddress?, localPort: Int) = createSocket(host, port)
    }

    companion object { val natural: Comparator<String> by lazy { Natural } }
}

/** "Track 2" before "Track 10", and é beside e. */
object Natural : Comparator<String> {
    private val letters = Collator.getInstance().apply { strength = Collator.SECONDARY }
    private val parts = Regex("\\d+|\\D+")
    override fun compare(a: String, b: String): Int {
        val one = parts.findAll(a).map { it.value }.toList(); val two = parts.findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(one.size, two.size)) {
            val x = one[i]; val y = two[i]
            val by = if (x[0].isDigit() && y[0].isDigit()) x.trimStart('0').let { p -> y.trimStart('0').let { q -> if (p.length != q.length) p.length - q.length else p.compareTo(q) } } else synchronized(letters) { letters.compare(x, y) }
            if (by != 0) return by
        }
        return one.size - two.size
    }
}

/** What a folder of files becomes: its folders are albums, the ones above them artists. */
object ShareLibrary {
    class Album(val id: String, val name: String, val cover: String?, val songs: List<Track>)
    class Track(val path: String, val title: String, val artist: String, val album: String, val number: Int)

    val audio = setOf("mp3", "flac", "m4a", "mp4", "aac", "ogg", "opus", "wav", "aiff", "aif", "webm", "wma")
    val images = setOf("jpg", "jpeg", "png", "webp")
    private val numbers = listOf(Regex("^(\\d{1,3})\\s*[-._]\\s*(.+)$"), Regex("^(0\\d)\\s+(.+)$"))
    fun ending(path: String) = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()

    fun number(name: String): Pair<String, Int> {
        for (one in numbers) one.find(name)?.let { val title = it.groupValues[2].trim(); if (title.isNotEmpty()) return title to it.groupValues[1].toInt() }
        return name to 0
    }
    private fun track(path: String, root: String): Track {
        val file = path.substringAfterLast('/'); val (title, number) = number(file.substringBeforeLast('.').ifEmpty { file })
        val folders = path.split('/').dropLast(1).drop(if (root.isEmpty()) 0 else root.split('/').size)
        return Track(path, title, folders.getOrNull(folders.size - 2).orEmpty().ifEmpty { tr("Unknown artist") }, folders.lastOrNull().orEmpty(), number)
    }
    fun cover(images: List<String>): String? = images.filter { image -> val base = image.substringAfterLast('/').substringBeforeLast('.').lowercase(); listOf("cover", "folder", "album", "front", "albumart").any { it in base } }.ifEmpty { images }.minWithOrNull(Natural)

    fun albums(audio: List<String>, images: List<String>, root: String, name: String): List<Album> {
        val pictures = images.groupBy { it.substringBeforeLast('/', "") }
        return audio.groupBy { it.substringBeforeLast('/', "") }.map { (folder, paths) ->
            val songs = paths.map { track(it, root) }.sortedWith { a, b -> if (a.number != b.number && a.number > 0 && b.number > 0) a.number - b.number else Natural.compare(a.title, b.title) }
            Album(folder, if (folder == root) name else folder.substringAfterLast('/'), cover(pictures[folder].orEmpty()), songs)
        }.sortedWith { a, b -> Natural.compare(a.name, b.name) }
    }
}

/** The folders of other computers whose music stands in the library. */
object Shares {
    @Serializable
    class Kept(val id: String, val name: String, val address: ShareAddress, val user: String = "", val domain: String? = null, val service: String? = null)
    enum class State { Loading, Empty, Loaded, Failed }
    class Album(val name: String, val cover: String?, val songs: List<QueueEntry>)

    class Share(val kept: Kept) {
        val id get() = kept.id; val name get() = kept.name
        var state by mutableStateOf(State.Loading); internal set
        var problem by mutableStateOf<String?>(null); internal set
        var albums by mutableStateOf<List<Album>>(emptyList()); internal set
        val count get() = albums.sumOf { it.songs.size }
        val label get() = when (state) { State.Loading -> tr("Scanning…"); State.Empty -> tr("No audio files"); State.Loaded -> if (count == 1) tr("1 track") else tr("%lld tracks", count); State.Failed -> tr("Not reachable") }
        internal val client = ShareClient(kept.address, kept.user, Secrets.get("smb_password_${kept.id}").orEmpty(), kept.domain)
        internal var job: Job? = null
    }

    var all by mutableStateOf<List<Share>>(emptyList()); private set
    private val kind = ListSerializer(Kept.serializer())
    private var read = false

    fun load() {
        if (read) return
        read = true
        all = Files.read("shares.json", kind).orEmpty().map(::Share)
        all.forEach(::scan)
    }
    private fun save() = Files.write("shares.json", kind, all.map { it.kept })

    /** Null once it is in the library; else what was wrong. */
    suspend fun add(address: ShareAddress, user: String, password: String, domain: String?, service: String?): String? {
        load()
        if (all.any { it.kept.address == address && it.kept.user == user && it.kept.domain == domain }) return null
        val id = UUID.randomUUID().toString()
        if (password.isNotEmpty()) Secrets.put("smb_password_$id", password)
        val share = Share(Kept(id, address.folder.substringAfterLast('/').ifEmpty { address.share }, address, user, domain, service))
        try { withContext(Dispatchers.IO) { share.client.list(address.folder) } } catch (e: CancellationException) { throw e } catch (e: Exception) { Secrets.put("smb_password_$id", null); share.client.close(); return ShareError.of(e).message }
        all = all + share; save(); scan(share)
        return null
    }
    fun remove(share: Share) { share.job?.cancel(); share.client.close(); Secrets.put("smb_password_${share.id}", null); all = all - share; save() }

    fun scan(share: Share) {
        share.job?.cancel()
        share.state = State.Loading
        share.job = Player.scope.launch {
            val root = share.kept.address.folder
            try {
                val found = withContext(Dispatchers.IO) {
                    val audio = ArrayList<String>(); val images = ArrayList<String>(); val seen = HashSet<String>(); val waiting = ArrayDeque(listOf(root))
                    while (waiting.isNotEmpty() && audio.size < 10_000) {
                        ensureActive()
                        val folder = waiting.removeFirst()
                        if (!seen.add(folder.lowercase())) continue
                        val inside = try { if (folder == root) reach(share) { it.list(folder) } else share.client.list(folder) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (folder == root) throw e; continue }
                        for (one in inside) if (one.folder) waiting += one.path else when (ShareLibrary.ending(one.path)) { in ShareLibrary.audio -> audio += one.path; in ShareLibrary.images -> images += one.path }
                    }
                    ShareLibrary.albums(audio, images, root, share.name).map { album ->
                        val cover = album.cover?.let(share.kept.address::source)
                        Album(album.name, cover, album.songs.map { track -> share.kept.address.source(track.path).let { QueueEntry(it, track.title, track.artist, it, cover, albumName = track.album.ifEmpty { null }) } })
                    }
                }
                share.albums = found; share.problem = null; share.state = if (found.isEmpty()) State.Empty else State.Loaded
            } catch (e: CancellationException) { throw e } catch (e: Exception) { share.problem = ShareError.of(e).message; share.state = State.Failed }
        }
    }

    /** A router may have given the server another address since: it is asked for by name. */
    private suspend fun <T> reach(share: Share, body: (ShareClient) -> T): T = try { body(share.client) } catch (e: ShareError) {
        val name = share.kept.service
        if (e.kind != ShareError.Kind.Unreachable || name == null) throw e
        val now = find(name)?.host
        if (now == null || now == share.client.host) throw e
        share.client.host = now
        body(share.client)
    }

    class Server(val name: String, val host: String, val port: Int)
    @Suppress("DEPRECATION") private fun server(service: NsdServiceInfo) = service.host?.hostAddress?.substringBefore('%')?.let { Server(service.serviceName, it, service.port.takeIf { it > 0 } ?: 445) }
    internal fun servers(context: Context, changed: (List<Server>) -> Unit) = Nearby(context, "_smb._tcp", ::server, changed)
    private suspend fun find(name: String): Server? {
        var found: Server? = null
        val looking = withContext(Dispatchers.Main) { servers(App.instance) { all -> found = all.firstOrNull { it.name == name } ?: found }.also { it.start() } }
        repeat(20) { if (found == null) delay(200) }
        withContext(Dispatchers.Main) { looking.stop() }
        return found
    }

    // ---- For the player ------------------------------------------------------

    private fun of(source: String): Pair<Share, String>? { load(); return all.mapNotNull { share -> share.kept.address.path(source)?.let { share to it } }.maxByOrNull { it.first.kept.address.folder.length } }

    /** The engine and the analysis read addresses, not shares: each file has one on the phone itself. */
    private object OwnAddress : CastServer(alone = true) {
        fun address(id: String, path: String) = "http://127.0.0.1:$port/$token/$id/" + URLEncoder.encode(path, "UTF-8")
        override fun find(path: String): Pair<String, () -> Reader>? {
            val parts = path.trim('/').split('/')
            if (parts.size != 3 || parts[0] != token) return null
            val share = all.firstOrNull { it.id == parts[1] } ?: return null
            val file = URLDecoder.decode(parts[2], "UTF-8")
            return type(file) to { share.client.reader(file) }
        }
    }
    fun address(source: String): String? = of(source)?.let { (share, path) -> OwnAddress.address(share.id, path) }
    suspend fun picture(source: String): ByteArray? = withContext(Dispatchers.IO) { of(source)?.let { (share, path) -> runCatching { share.client.bytes(path) }.getOrNull() } }

    fun type(path: String) = when (ShareLibrary.ending(path)) { "mp3" -> "audio/mpeg"; "m4a", "mp4" -> "audio/mp4"; "flac" -> "audio/flac"; "ogg", "opus" -> "audio/ogg"; "aac" -> "audio/aac"; "wav" -> "audio/wav"; "aif", "aiff" -> "audio/aiff"; "webm" -> "audio/webm"; "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; else -> "application/octet-stream" }
}
