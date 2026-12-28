package com.bitchord.app.data

import com.music.bitchord.data.http.Http
import java.net.URLEncoder
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject

/** An artist's portrait and the drawing of their name, as Apple Music shows them. */
@Serializable
class ArtistArt(val hero: Picture, val logo: Picture? = null, val key: Int? = null, val video: String? = null) {
    @Serializable
    class Picture(val template: String, val width: Int, val height: Int, val background: Int? = null) {
        val aspect: Float get() = width / height.toFloat()
        fun url(pixels: Int, format: String): String { val w = minOf(pixels, width); return template.replace("{w}", "$w").replace("{h}", "${maxOf(1, Math.round(w / aspect))}").replace("{c}", "bb").replace("{f}", format) }
    }

    @Serializable private class Entry(val art: ArtistArt?, val saved: Long) { val fresh get() = System.currentTimeMillis() - saved < (if (art == null) 3 else 14) * 86_400_000L }

    companion object {
        private const val KEPT = "artist-art-2.json"
        private const val AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Safari/537.36"
        private val kind = kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), Entry.serializer())
        private val known by lazy { LinkedHashMap(Files.read(KEPT, kind).orEmpty()) }

        fun cached(id: String) = known[id]?.art

        /** Only an artist whose songs on Apple Music are those on the page is the same artist. */
        suspend fun find(id: String, name: String, titles: List<String>): ArtistArt? {
            known[id]?.let { if (it.fresh) return it.art }
            val key = key(name); val wanted = titles.mapNotNull(::titleKey).toSet()
            if (key.isEmpty() || wanted.isEmpty()) return cached(id)
            return try {
                val art = look(name, key, wanted)
                known[id] = Entry(art, System.currentTimeMillis())
                while (known.size > 200) known.remove(known.minBy { it.value.saved }.key)
                Files.write(KEPT, kind, known); art
            } catch (e: CancellationException) { throw e } catch (_: Exception) { cached(id) }
        }

        private suspend fun get(url: String) = Http.getText(url, mapOf("User-Agent" to AGENT))
        private suspend fun look(name: String, key: String, titles: Set<String>): ArtistArt? {
            val rows = JSONObject(get("https://itunes.apple.com/search?term=${URLEncoder.encode(name, "UTF-8")}&entity=musicArtist&limit=5")).getJSONArray("results")
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i); val id = row.optLong("artistId")
                if (id <= 0 || key(row.optString("artistName")) != key) continue
                val songs = JSONObject(get("https://itunes.apple.com/lookup?id=$id&entity=song&limit=200")).getJSONArray("results")
                if ((0 until songs.length()).none { n -> songs.getJSONObject(n).let { listOf(it.optString("trackName"), it.optString("collectionName")) }.any { titleKey(it) in titles } }) continue
                val page = row.optString("artistLinkUrl").substringBefore('?').ifEmpty { "https://music.apple.com/us/artist/$id" }
                if (!page.startsWith("https://music.apple.com/")) continue
                return parse(get(page))
            }
            return null
        }

        fun parse(html: String): ArtistArt? {
            val at = html.indexOf("id=\"serialized-server-data\""); if (at < 0) return null
            val open = html.indexOf('>', at) + 1; val close = html.indexOf("</script>", open); if (open <= 0 || close < 0) return null
            val text = html.substring(open, close).trim()
            val header = header(if (text.startsWith("[")) JSONArray(text) else JSONObject(text)) ?: return null
            val hero = picture(header.opt("artwork")) ?: picture(header.opt("colorBackdropArtwork")) ?: return null
            return ArtistArt(hero, picture(header.opt("artistLogo")), header.optString("keyColor").takeIf { it.length == 6 }?.toIntOrNull(16),
                header.optJSONObject("videoArtwork")?.let { it.optJSONObject("dictionary") ?: it }?.optJSONObject("motionArtistSquare1x1")?.optString("video")?.takeIf { it.startsWith("https://") })
        }
        private fun header(node: Any?): JSONObject? = when (node) {
            is JSONObject -> if (node.has("artistLogo")) node else node.keys().asSequence().firstNotNullOfOrNull { header(node.opt(it)) }
            is JSONArray -> (0 until node.length()).firstNotNullOfOrNull { header(node.opt(it)) }
            else -> null
        }
        private fun picture(node: Any?): Picture? {
            val art = (node as? JSONObject)?.optJSONObject("dictionary") ?: return null
            val url = art.optString("url"); val w = art.optInt("width"); val h = art.optInt("height")
            return if (url.startsWith("https://") && "{w}" in url && w > 0 && h > 0) Picture(url, w, h, art.optString("bgColor").takeIf { it.length == 6 }?.toIntOrNull(16)) else null
        }
        private fun key(name: String) = Normalizer.normalize(name.lowercase().replace('$', 's'), Normalizer.Form.NFD).filter { it.isLetterOrDigit() }
        private fun titleKey(title: String): String? = key(title.substringBefore(" (").substringBefore(" [").removeSuffix(" - Single").removeSuffix(" - EP")).takeIf { it.length >= 4 }
    }
}
