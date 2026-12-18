package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalMyHabitsTest {
    private val imported = listOf("Meditated?", "Took a cold shower?", "Did you drink any alcohol?")

    @Test fun defaultsAreHiddenUntilChosen() {
        assertTrue(resolveJournalItems(imported, emptyList(), showDefaults = false).isEmpty())
        val mine = adoptJournalItem(emptyList(), "Stretching", null, JournalGroup.Lifestyle)
        val shown = resolveJournalItems(imported, mine, showDefaults = false)
        assertEquals(listOf("Stretching"), shown.map { it.canonical })
    }

    @Test fun suggestionsCoverStarterAndImportedWithoutDuplicates() {
        val s = journalSuggestions(imported, emptyList())
        val keys = s.map { normJournalKey(it.canonical) }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(s.any { it.label == "Alcohol" })          // starter, short label
        assertTrue(s.any { it.canonical == "Meditated?" })   // imported WHOOP question
        assertEquals(1, s.count { normJournalKey(it.canonical) == normJournalKey("Did you drink any alcohol?") })
    }

    @Test fun adoptingKeepsTheStoredQuestionSoHistoryJoins() {
        val alcohol = journalSuggestions(imported, emptyList()).first { it.label == "Alcohol" }
        val items = adoptJournalItem(emptyList(), alcohol.canonical, alcohol.label, alcohol.group)
        val item = resolveJournalItems(imported, items, showDefaults = false).single()
        assertEquals("Did you drink any alcohol?", item.canonical)
        assertEquals("Alcohol", item.display)
        assertFalse(journalSuggestions(imported, items).any { it.canonical == alcohol.canonical })
    }

    @Test fun adoptingAHiddenStarterShowsItAgain() {
        val hidden = listOf(JournalCatalogItem("Did you take magnesium?", hidden = true, custom = false))
        val items = adoptJournalItem(hidden, "Did you take magnesium?", "Magnesium", JournalGroup.Supplements)
        assertEquals(1, items.size)
        assertTrue(items[0].custom && !items[0].hidden)
    }
}
