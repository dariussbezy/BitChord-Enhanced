package com.bitchord.app

import android.os.Looper
import com.bitchord.app.data.Natural
import com.bitchord.app.data.ShareAddress
import com.bitchord.app.data.ShareClient
import com.bitchord.app.data.ShareError
import com.bitchord.app.data.ShareLibrary
import com.bitchord.app.data.Shares
import com.bitchord.app.data.WebDav
import com.bitchord.app.player.CastConnection
import com.bitchord.app.player.CastDevice
import com.bitchord.app.player.CastMessage
import com.bitchord.app.player.CastServer
import com.bitchord.app.player.CastSession
import com.bitchord.app.player.Log
import com.bitchord.app.player.MusicVideo
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.player.VideoBars
import com.bitchord.app.player.VideoSync
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Shared folders, receivers and pictures that follow the song. Three of these want a server: `-Dsmb=<its folder>` with Samba on 4450, `-Dcast=<a song>` with a receiver on 8009, `-Ddav=<a song>` with a WebDAV share at 8124/dav. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ScreensApp::class, sdk = [34])
class NetworkTest {
    private fun until(what: String, seconds: Int = 10, done: () -> Boolean) { val end = System.currentTimeMillis() + seconds * 1000; while (!done()) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20); assertTrue(what, System.currentTimeMillis() < end) } }

    /** YouTube not answering is no word about the song: it is said so, not remembered, and asked again. */
    @Test fun refusedVideo() {
        val video = MusicVideo; val song = QueueEntry.youtube("refused0000", "Neon Harbour", "Lena Vale", durationText = "3:40")
        fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }
        val was = Player.current
        Player.javaClass.declaredMethods.first { it.name == "setCurrent" }.apply { isAccessible = true }.invoke(Player, song)
        try {
            video.change(true); video.watch(true)
            fun log() = Log.about(song.id).map { it.text }.filter { it.startsWith("video") }
            until("an answer: ${log()}", 50) { log().any { it.startsWith("video: not given") || it.startsWith("video: none") } && !video.preparing }
            println(log().joinToString("\n"))
            // With a network YouTube does answer, and says there is no such video.
            assumeTrue(log().none { it.startsWith("video: none") })
            assertTrue((field(video, "without").get(video) as Map<*, *>).isEmpty()); assertTrue((field(video, "again").get(video) as kotlinx.coroutines.Job).isActive)
            video.change(false)
            assertTrue(!(field(video, "again").get(video) as kotlinx.coroutines.Job).isActive)
        } finally { video.change(false); video.watch(false); Player.javaClass.declaredMethods.first { it.name == "setCurrent" }.apply { isAccessible = true }.invoke(Player, was) }
    }

    @Test fun addresses() {
        assertEquals(ShareAddress("nas.local", 445, "Music", "A/B"), ShareAddress.parse("smb://NAS.local/Music/A/B/"))
        assertEquals(ShareAddress("10.0.0.2", 4450, "Music"), ShareAddress.parse("\\\\10.0.0.2:4450\\Music"))
        assertEquals(ShareAddress("fe80::1", 445, "x"), ShareAddress.parse("[fe80::1]/x"))
        assertNull(ShareAddress.parse("  "))
        val at = ShareAddress("h", 4450, "s", "a")
        assertEquals("a/b c.mp3", at.path(at.source("a/b c.mp3"))); assertNull(at.path("smb://h:4450/s/ab/c.mp3")); assertNull(at.path("smb://h/s/a/c.mp3"))
    }

    @Test fun library() {
        assertEquals("Song" to 7, ShareLibrary.number("07 Song")); assertEquals("Song" to 2, ShareLibrary.number("2. Song")); assertEquals("99 Problems" to 0, ShareLibrary.number("99 Problems"))
        val albums = ShareLibrary.albums(listOf("M/A/X/10 - b.mp3", "M/A/X/2 - a.mp3", "M/loose.flac"), listOf("M/A/X/z.jpg", "M/A/X/Folder.jpg"), "M", "Mine")
        assertEquals(listOf("Mine", "X"), albums.map { it.name }); assertEquals(listOf("a", "b"), albums[1].songs.map { it.title }); assertEquals("A", albums[1].songs[0].artist); assertEquals("M/A/X/Folder.jpg", albums[1].cover)
        assertEquals(listOf("Track 2", "Track 10", "track 11"), listOf("track 11", "Track 10", "Track 2").sortedWith(Natural))
        fun song(title: String, artist: String, at: String) = QueueEntry(at, title, artist, at)
        assertEquals(listOf("1"), WebDav.twice(listOf(song("Déjà vu!", "Beyoncé", "1"), song("Other", "X", "2")), listOf(song("deja vu", "Beyonce, Jay-Z", "a"), song("other", "Y", "b"))).map { it.here.id })
    }

    @Test fun share() {
        val folder = System.getProperty("smb").orEmpty(); assumeTrue(folder.isNotEmpty())
        fun client(share: String, user: String = "", password: String = "") = ShareClient(ShareAddress("127.0.0.1", 4450, share), user, password, null)
        assertEquals(listOf("music", "private"), client("").shares())
        val guest = client("music")
        assertEquals(listOf("Music"), guest.list("").filter { it.folder }.map { it.path })
        val inside = guest.list("Music/Ană Band/First Album").map { it.path }.sorted()
        assertEquals("Music/Ană Band/First Album/02 - Second Song.m4a", inside[0])
        val whole = File(folder, "plain.m4a").readBytes() // The same song, under a name any locale can open.
        assertArrayEquals(whole, guest.bytes(inside[0]))
        val reader = guest.reader(inside[0])
        guest.close() // The line goes in the middle of a song.
        assertArrayEquals(whole.copyOfRange(5_000, 6_000), reader.read(5_000, 1_000)); reader.close()
        fun wrong(body: () -> Unit) = try { body(); null } catch (e: ShareError) { e.kind }
        assertEquals(ShareError.Kind.NoShare, wrong { client("nothing").list("") })
        assertEquals(ShareError.Kind.NoFile, wrong { guest.list("Music/none") })
        assertEquals(ShareError.Kind.WrongPassword, wrong { client("private", "root", "no").list("") })
        assertEquals(ShareError.Kind.Unreachable, wrong { ShareClient(ShareAddress("127.0.0.1", 4451, "x"), "", "", null).list("") })
        assertEquals(2, client("private", "root", "test1234").list("").size)

        assertNull(runBlocking { Shares.add(ShareAddress("127.0.0.1", 4450, "music", "Music"), "", "", null, null) })
        until("scanned") { Shares.all.single().state == Shares.State.Loaded }
        val songs = Shares.all.single().albums.flatMap { it.songs }
        assertEquals(listOf("First & song #1", "Second Song"), songs.map { it.title }); assertEquals("Ană Band", songs[0].artist)
        val line = URL(Shares.address(songs[0].source)).openConnection() as HttpURLConnection
        line.setRequestProperty("Range", "bytes=100-199")
        assertEquals(206, line.responseCode); assertArrayEquals(whole.copyOfRange(100, 200), line.inputStream.readBytes()); assertEquals("bytes 100-199/${whole.size}", line.getHeaderField("Content-Range"))
        assertNull(songs[0].videoId)
    }

    @Test fun dav() {
        val song = System.getProperty("dav").orEmpty(); assumeTrue(song.isNotEmpty())
        val url = "http://127.0.0.1:8124/dav"
        runBlocking {
            assertNotNull(WebDav.test(url, "me", "wrong")); assertNotNull(WebDav.test("http://127.0.0.1:1/dav", "me", "pw12")); assertNull(WebDav.test(url, "me", "pw12"))
            WebDav.save(url, "me", "pw12")
        }
        until("listed") { WebDav.state == WebDav.State.Loaded }
        val one = WebDav.albums.flatMap { it.songs }.first { it.title == "One song" }
        assertEquals("Artist", one.artist); assertEquals("Album", one.albumName); assertTrue(one.isLocal); assertTrue(one.thumbnailUrl!!.endsWith("cover.jpg"))
        assertTrue(WebDav.albums.flatMap { it.songs }.first { it.title == "loose" }.thumbnailUrl!!.startsWith(WebDav.INSIDE))
        val before = WebDav.count
        // Off this thread: the page is told on the main one, which is this.
        val sent = CompletableFuture.supplyAsync { runBlocking { WebDav.upload(song, "Sent ${System.nanoTime()}", "Me") }.orEmpty() }
        until("answered") { sent.isDone }; assertEquals("", sent.get())
        until("sent") { WebDav.state == WebDav.State.Loaded && WebDav.count == before + 1 }
    }

    @Test fun messages() {
        val one = CastMessage("a", "b", CastMessage.MEDIA, "ș".repeat(300)); val back = CastMessage.decode(one.encode())!!
        assertEquals(one.payload, back.payload); assertEquals("a", back.source); assertEquals(CastMessage.MEDIA, back.namespace)
        assertNull(CastMessage.decode(byteArrayOf(0x12, 0x7F, 1)))
        assertEquals(0L..9L, CastServer.span(null, 10)); assertEquals(3L..9L, CastServer.span("bytes=3-", 10)); assertEquals(8L..9L, CastServer.span("bytes=-2", 10)); assertEquals(0L..9L, CastServer.span("bytes=0-99", 10)); assertNull(CastServer.span("bytes=10-", 10))
    }

    @Test fun receiver() {
        val song = System.getProperty("cast").orEmpty(); assumeTrue(song.isNotEmpty())
        val line = CastConnection(CastDevice("1", "TV", "", InetAddress.getByName("127.0.0.1"), 8009), "sender-1"); val talk = CastSession("sender-1", System::currentTimeMillis)
        val events = ArrayList<CastSession.Event>(); talk.onEvent = { events += it }
        line.start(); talk.open(line)
        until("ready") { talk.ready }; assertEquals(0.4f, talk.volume, 0.01f)
        val server = CastServer(); val url = "http://${line.localAddress}:${server.port}" + server.serve(CastServer.Track(song, null, emptyMap(), "audio/mp4"))
        talk.load(url, "audio/mp4", "Title", "Artist", null, null, null, 12.0, true)
        until("playing") { talk.play == CastSession.Play.Playing }; assertEquals(100.0, talk.duration, 0.0); Thread.sleep(300); assertTrue(talk.position in 12.2..13.5)
        talk.pause(); until("paused") { talk.play == CastSession.Play.Paused }
        talk.seek(50.0); assertEquals(50.0, talk.position, 0.01); talk.play(); until("on") { talk.play == CastSession.Play.Playing }; assertTrue(talk.position in 50.0..52.0)
        talk.changeVolume(0.7f); until("louder") { talk.volume == 0.7f }
        talk.seek(99.5); until("finished") { events.any { it == CastSession.Event.Finished } }
        talk.load("http://127.0.0.1:1/none", "audio/mp4", "T", null, null, null, null, 0.0, true); until("refused") { events.any { it == CastSession.Event.TrackFailed } }
        talk.close(); server.stop()
    }

    @Test fun pictures() {
        fun act(song: Double, video: Double, playing: Boolean = true, rate: Float = 1f, since: Double = 9.0) = VideoSync.decide(song, video, playing, 1.0, rate, since, 0.3)
        assertEquals(VideoSync.Act.None, act(10.0, 10.03)); assertEquals(10.8, (act(10.5, 10.0) as VideoSync.Act.Seek).to, 0.001); assertTrue(act(10.5, 10.0, since = 0.1) is VideoSync.Act.Play)
        assertEquals(1.08f, (act(10.1, 10.0) as VideoSync.Act.Play).rate, 0.001f); assertEquals(VideoSync.Act.Pause, act(10.0, 10.0, false)); assertEquals(VideoSync.Act.None, act(10.0, 10.0, false, 0f)); assertEquals(1f, (act(10.0, 10.0, rate = 0f) as VideoSync.Act.Play).rate, 0f)
        val rows = IntArray(200) { if (it in 26 until 174) 200 else 3 }
        assertEquals(0.13f, VideoBars.bar(rows)!!, 0.001f); assertEquals(1 - 2 * 0.133f, VideoBars.share(listOf(0.13f, 0.13f, 0.3f))!!, 0.001f); assertEquals(1f, VideoBars.share(listOf(0f, 0.001f))!!, 0f); assertNull(VideoBars.share(listOf(0.1f, 0.2f)))
        assertNotNull(VideoBars.bar(IntArray(200) { 200 }))
    }
}
