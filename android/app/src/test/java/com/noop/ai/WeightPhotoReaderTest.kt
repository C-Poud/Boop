package com.noop.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WeightPhotoReaderTest {
    @Test fun readsKgAndPounds() {
        assertEquals(82.4, WeightPhotoReader.parseReply("""{"weight": 82.4, "unit": "kg"}""", false).kg, 0.01)
        assertEquals(81.65, WeightPhotoReader.parseReply("""Sure: {"weight": "180.0", "unit": "lb"}""", false).kg, 0.02)
    }

    @Test fun missingUnitFollowsThePreferredUnits() {
        assertEquals("lb", WeightPhotoReader.parseReply("""{"weight": 180, "unit": null}""", true).shownUnit)
        assertEquals("kg", WeightPhotoReader.parseReply("""{"weight": 80, "unit": null}""", false).shownUnit)
    }

    @Test fun unreadableOrImplausibleIsRejected() {
        assertThrows(Exception::class.java) { WeightPhotoReader.parseReply("""{"error": "unreadable"}""", false) }
        assertThrows(Exception::class.java) { WeightPhotoReader.parseReply("no json here", false) }
        assertThrows(Exception::class.java) { WeightPhotoReader.parseReply("""{"weight": 2.1, "unit": "kg"}""", false) }
    }
}
