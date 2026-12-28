package com.bitchord.app.ui.root

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.data.Look
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.data.Prefs
import com.bitchord.app.ui.kit.Menus
import com.bitchord.app.ui.kit.Sheets

enum class Tab(val word: String, val symbol: String) {
    Home("Home", "house.fill"), Explore("Explore", "square.grid.2x2.fill"), Radio("Radio", "dot.radiowaves.left.and.right"), Library("Library", "square.stack.fill"), Search("Search", "magnifyingglass")
}

/** A page on a stack. What it shows is made once, when it is opened, so that coming back finds it as it was. */
class Page(val content: @Composable () -> Unit)

/** A tab's pages, one over the other. */
class Stack {
    val pages = mutableStateListOf<Page>()
    /** Goes up when the tab is tapped again at its first page: to the top. */
    var again by mutableIntStateOf(0)
    fun push(content: @Composable () -> Unit) { pages.add(Page(content)) }
    fun pop() { if (pages.isNotEmpty()) pages.removeAt(pages.size - 1) }
}

/** Where the listener is. */
object Navigation {
    var tab by mutableStateOf(Tab.Home); private set
    val stacks = Tab.entries.associateWith { Stack() }
    var player by mutableStateOf(false)
    var settings by mutableStateOf(false)
    val settingsStack = Stack()
    /** Which of the player's sides it opens with; null for the one it was left on. */
    var pane by mutableStateOf<String?>(null)
    /** The search field is to be written in. */
    var focusSearch by mutableIntStateOf(0)

    val tabs: List<Tab> get() = Tab.entries.filter { it != Tab.Search && (it != Tab.Explore || Look.on(PlayerSwitch.ExploreTab)) && (it != Tab.Radio || Look.on(PlayerSwitch.RadioTab)) }

    fun load() { tab = Tab.entries.firstOrNull { it.name == Prefs.string("selected_tab") }?.takeIf { it in tabs } ?: Tab.Home }

    fun choose(to: Tab) {
        if (to == tab) { val stack = stacks.getValue(to); if (stack.pages.isNotEmpty()) stack.pages.clear() else stack.again++; if (to == Tab.Search) focusSearch++; return }
        tab = to
        if (to != Tab.Search) Prefs.put("selected_tab", to.name)
    }

    fun openPlayer(pane: String? = null) { this.pane = pane; Menus.open = null; player = true }

    /** Onto the pages of the tab, out from under whatever covers them. */
    fun push(content: @Composable () -> Unit) {
        player = false; settings = false; Sheets.closeAll()
        stacks.getValue(tab).push(content)
    }
}
