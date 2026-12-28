package com.bitchord.app.ui.root

/** The way to every page. */
object Pages {
    fun browse(id: String, title: String) = Unit
    fun artist(name: String, id: String?) = Unit
}
object PlaylistSheets {
    fun pick(videoIds: List<String>, title: String) = Unit
    fun rename(id: String, title: String) = Unit
}
object SongSheets {
    fun info(entry: com.bitchord.app.player.QueueEntry) = Unit
    fun log(entry: com.bitchord.app.player.QueueEntry) = Unit
}
