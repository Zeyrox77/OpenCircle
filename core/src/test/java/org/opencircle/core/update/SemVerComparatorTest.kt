package org.opencircle.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SemVerComparatorTest {
    @Test
    fun isNewer_comparesNumericSegmentsProperly() {
        assertTrue(SemVerComparator.isNewer("v0.1.10", "0.1.9"))
        assertTrue(SemVerComparator.isNewer("0.2.0", "0.1.9"))
        assertTrue(SemVerComparator.isNewer("1.0.0", "0.9.99"))
        assertTrue(SemVerComparator.isNewer("v0.1.7.1", "0.1.7"))
    }

    @Test
    fun isNewer_handlesEqualPrefixSuffixAndDowngrades() {
        assertFalse(SemVerComparator.isNewer("v0.1.7", "0.1.7"))
        assertFalse(SemVerComparator.isNewer("0.1.7-debug", "0.1.7"))
        assertFalse(SemVerComparator.isNewer("0.1.6", "0.1.7"))
        assertFalse(SemVerComparator.isNewer("v0.1.9", "0.1.10"))
    }

    @Test
    fun formatFileSize_formatsBytesKbAndMb() {
        assertEquals("", SemVerComparator.formatFileSize(0L))
        assertEquals("512 B", SemVerComparator.formatFileSize(512L))
        assertEquals("420 KB", SemVerComparator.formatFileSize(420L * 1024L))
        assertEquals("71.2 MB", SemVerComparator.formatFileSize((71.2 * 1024 * 1024).toLong()))
    }
}
