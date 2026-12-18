package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachPreviewTest {
    @Test
    fun shortRepliesAreNotFolded() {
        assertNull(coachPreview("**Train easy today.** Charge is 41."))
    }

    @Test
    fun longRepliesKeepWholeOpeningParagraphs() {
        val text = "**Bottom line: rest today.**\n\n" + "- reason one ".repeat(5) + "\n\n" + "More detail. ".repeat(60)
        val p = coachPreview(text)!!
        assertTrue(p.startsWith("**Bottom line: rest today.**"))
        assertTrue(p.endsWith(" …"))
        assertTrue(p.length < text.length)
    }

    @Test
    fun aHugeSingleParagraphIsCutAtAWord() {
        val text = "word ".repeat(200).trim()
        val p = coachPreview(text)!!
        assertTrue(p.length <= 285)
        assertEquals(" …", p.takeLast(2))
        assertTrue(!p.dropLast(2).endsWith(" "))
    }
}
