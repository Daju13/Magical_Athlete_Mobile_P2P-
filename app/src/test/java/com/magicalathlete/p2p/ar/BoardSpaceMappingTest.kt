package com.magicalathlete.p2p.ar

import org.junit.Assert.assertEquals
import org.junit.Test

class BoardSpaceMappingTest {
    @Test
    fun logicalSpacesMapToSameNumberedGlbNodes() {
        assertEquals("SPACE_00", BoardSpaceMapping.nodeName(0))
        assertEquals("SPACE_02", BoardSpaceMapping.nodeName(2))
        assertEquals("SPACE_10", BoardSpaceMapping.nodeName(10))
        assertEquals("SPACE_12", BoardSpaceMapping.nodeName(12))
        assertEquals("SPACE_30", BoardSpaceMapping.nodeName(30))
    }

    @Test
    fun nodeListIsCompleteAndInLogicalOrder() {
        val names = BoardSpaceMapping.orderedNodeNames()
        assertEquals(31, names.size)
        assertEquals("SPACE_00", names.first())
        assertEquals("SPACE_30", names.last())
        assertEquals((0..30).toList(), names.map { it.substringAfter('_').toInt() })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPositionsOutsideTheRaceTrack() {
        BoardSpaceMapping.nodeName(31)
    }
}
