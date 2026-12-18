package com.noop.ui

import com.noop.data.DataBackup
import com.noop.data.ReflectionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalReflectTest {

    @Test fun reflectionsRoundTripThroughJson() {
        val entries = listOf(
            ReflectionStore.Entry("2026-12-13", mapOf("learned" to "HRV dips after late coffee", "note" to "Good day")),
            ReflectionStore.Entry("2026-12-12", mapOf("grateful" to "Sunny walk")),
        )
        val back = ReflectionStore.decode(ReflectionStore.encode(entries))
        assertEquals(2, back.size)
        assertEquals("HRV dips after late coffee", back["2026-12-13"]!!.text(ReflectionStore.Prompt.LEARNED))
        assertEquals("Sunny walk", back["2026-12-12"]!!.text(ReflectionStore.Prompt.GRATEFUL))
        assertEquals("", back["2026-12-12"]!!.text(ReflectionStore.Prompt.LEARNED))
    }

    @Test fun blankAnswersAreDroppedAndBadJsonIsEmpty() {
        val back = ReflectionStore.decode(ReflectionStore.encode(listOf(ReflectionStore.Entry("2026-12-13", mapOf("learned" to "  ")))))
        assertTrue(back["2026-12-13"]?.isEmpty ?: true)
        assertTrue(ReflectionStore.decode("not json").isEmpty())
    }

    @Test fun emptyReflectionsEntryIsSkippedOnRestore() {
        assertTrue(DataBackup.isEmptyTrackerJson(DataBackup.EMPTY_REFLECTIONS_JSON, "days"))
    }

    @Test fun tileIconsMatchCommonHabits() {
        assertEquals("alcohol", journalTileIconKey("Did you drink any alcohol?"))
        assertEquals("caffeine", journalTileIconKey("Did you have caffeine late in the day?"))
        assertEquals("breath", journalTileIconKey("Did you do Wim Hof breathing?"))
        assertEquals("screen", journalTileIconKey("Did you view a screen in bed?"))
        assertEquals("bed", journalTileIconKey("Did you share your bed?"))
        assertEquals("food", journalTileIconKey("Did you eat close to bedtime?"))
        assertEquals("other", journalTileIconKey("Masturbated?"))
        assertEquals("read", journalTileIconKey("Read (non-screened device) while in bed?"))
        assertEquals("cold", journalTileIconKey("Took a cold shower?"))
        assertEquals("read", journalTileIconKey("Did you read before bed?"))
    }

    @Test fun wimHofIsAStarterInLifestyle() {
        assertTrue("Did you do Wim Hof breathing?" in STARTER_JOURNAL_QUESTIONS)
        assertEquals(JournalGroup.Lifestyle, STARTER_JOURNAL_GROUPS["Did you do Wim Hof breathing?"])
    }
}
