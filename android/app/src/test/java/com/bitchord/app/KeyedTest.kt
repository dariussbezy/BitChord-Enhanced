package com.bitchord.app

import com.bitchord.app.ui.kit.keyed
import org.junit.Assert.assertEquals
import org.junit.Test

/** No two rows of a list go by the same key, whatever was sent. */
class KeyedTest {
    @Test fun twice() = assertEquals(
        listOf("Trending" to 1, "Trending#2" to 2, "New" to 3, "" to 4, "#2" to 5),
        listOf("Trending" to 1, "Trending" to 2, "New" to 3, null to 4, null to 5).keyed { it.first }.map { (key, row) -> key to row.second },
    )
}
