package com.nuvio.tv.ui.screens.home

import org.junit.Assert.*
import org.junit.Test

class HomeXlFeaturedExposureTest {
    private data class Row(
        val key: String,
        val xl: Boolean = false,
        val empty: Boolean = false
    )

    private fun targets(rows: List<Row>, index: Int) =
        homeXlFeaturedExposureRows(
            rows, index,
            isXl = { it.xl },
            canPrewarm = { !it.empty }
        ).map { it.key }

    @Test
    fun `featured poster is prepared before reaching preceding row`() {
        val rows = listOf(Row("start"), Row("above"), Row("xl", true))
        assertEquals(listOf("xl"), targets(rows, 0))
        assertEquals(listOf("xl"), targets(rows, 1))
        assertEquals(listOf("xl"), targets(rows, 2))
    }

    @Test
    fun `featured lookahead is bounded to two windows and three rows ahead`() {
        val rows = listOf(
            Row("start"), Row("one", true), Row("two", true),
            Row("three", true), Row("tooFar", true)
        )
        assertEquals(listOf("one", "two"), targets(rows, 0))
        assertTrue(targets(rows, -1).isEmpty())
        assertTrue(
            targets(
                listOf(
                    Row("a"), Row("b"), Row("c"), Row("d"),
                    Row("tooFar", true)
                ), 0
            ).isEmpty()
        )
    }

    @Test
    fun `ordinary and empty rows add no featured work`() {
        assertTrue(
            targets(
                listOf(Row("ordinary"), Row("emptyXL", true, true)), 0
            ).isEmpty()
        )
    }

    @Test
    fun `selection matches the XL renderer restoration priority`() {
        assertEquals(0, homeXlFeaturedItemIndex(10, null, null))
        assertEquals(4, homeXlFeaturedItemIndex(10, null, 4))
        assertEquals(6, homeXlFeaturedItemIndex(10, 6, 4))
        assertEquals(9, homeXlFeaturedItemIndex(10, 70, null))
        assertNull(homeXlFeaturedItemIndex(0, null, null))
    }

    @Test
    fun `queued XL exposure cannot start during active scrolling`() {
        assertTrue(shouldStartXlFeaturedExposure(false, false))
        assertFalse(shouldStartXlFeaturedExposure(true, false))
        assertFalse(shouldStartXlFeaturedExposure(false, true))
        assertFalse(shouldStartXlFeaturedExposure(true, true))
    }
}
