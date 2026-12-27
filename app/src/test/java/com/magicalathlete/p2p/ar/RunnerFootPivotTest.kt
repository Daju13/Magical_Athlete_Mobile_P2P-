package com.magicalathlete.p2p.ar

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RunnerFootPivotTest {
    @Test
    fun findsLowestFootPlaneAndCentersItsContactVertices() {
        val positions = floatArrayOf(
            -0.10f, 0.20f, -0.04f,
             0.10f, 0.20f,  0.04f,
            -0.12f, 0.01f, -0.03f,
            -0.08f, 0.01005f, 0.01f,
             0.12f, 0.01002f, -0.03f,
             0.08f, 0.01001f, 0.01f
        )

        val pivot = RunnerFootPivot.fromPositions(positions, contactToleranceMeters = 0.0001f)

        assertEquals(0.01f, pivot[1], 0.000001f)
        assertArrayEquals(floatArrayOf(0f, 0.01f, -0.01f), pivot, 0.0001f)
    }

    @Test
    fun translationPlacesFootPivotAtRequestedSurfaceClearance() {
        val pivot = floatArrayOf(-0.125744f, 0.009091f, 0.044112f)

        val translation = RunnerFootPivot.translationToSurface(
            pivotPosition = pivot,
            surfaceY = 0.009866f,
            clearanceMeters = 0.0005f
        )

        assertArrayEquals(
            floatArrayOf(0f, 0.010366f, 0f),
            floatArrayOf(
                pivot[0] + translation[0],
                pivot[1] + translation[1],
                pivot[2] + translation[2]
            ),
            0.000001f
        )
    }

    @Test
    fun rejectsEmptyOrMalformedVertexArrays() {
        try {
            RunnerFootPivot.fromPositions(floatArrayOf(0f, 1f))
            throw AssertionError("Expected malformed positions to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
