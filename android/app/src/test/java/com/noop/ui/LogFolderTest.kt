package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LogFolderTest {
    @Test fun keepsTheNewestDaysAndLeavesOtherFilesAlone() {
        val names = listOf(
            "noop-straplog-20261210-070000.txt", "noop-straplog-20261211-070000.txt",
            "noop-straplog-20261211-070000.bin", "noop-straplog-20261212-070000.txt",
            "holiday.jpg", "noop-backup-20261212.noopbak",
        )
        assertEquals(
            listOf("noop-straplog-20261210-070000.txt"),
            LogFolder.namesToPrune(names, keepDays = 2),
        )
        assertEquals(emptyList<String>(), LogFolder.namesToPrune(names, keepDays = 14))
    }
}
