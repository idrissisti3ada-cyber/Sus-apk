package com.example

import com.example.ocr.CodeExtractor
import com.example.overlay.OverlayStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class CodeDistributionTest {

    @Before
    fun resetStore() {
        OverlayStateStore.clearHistoryAndRearm()
    }

    @Test
    fun extractsOnlyStrictTwelveCharUppercaseAlphanumericCodes() {
        val ocrSample = """
            Your reward code is AB12CD34EF56 and backup ZX90CV87BN65.
            Ignore lowercase ab12cd34ef56 and too-short ABC12345678 and too-long ABCDEFGHIJKLM1.
            Also in photo text: 99887766AABB!
        """.trimIndent()

        val extracted = CodeExtractor.extractTwelveCharCodes(ocrSample)
        assertEquals(
            listOf("AB12CD34EF56", "ZX90CV87BN65", "99887766AABB"),
            extracted
        )
    }

    @Test
    fun distributesDistinctCodesOnePerPageUntilPagesEnd() {
        val codes = listOf("AAAA1111BBBB", "CCCC2222DDDD", "EEEE3333FFFF")
        // Default store has 2 pages (Page 1, Page 2)
        val assignments = OverlayStateStore.ingestDetectedCodes(codes)

        assertEquals(2, assignments.size)
        assertEquals(1, assignments[0].first.pageNumber)
        assertEquals("AAAA1111BBBB", assignments[0].second)
        assertEquals(2, assignments[1].first.pageNumber)
        assertEquals("CCCC2222DDDD", assignments[1].second)

        val logs = OverlayStateStore.detectedCodes.value
        val thirdEntry = logs.firstOrNull { it.code == "EEEE3333FFFF" }
        assertNull(thirdEntry?.assignedPageNumber)
    }
}
