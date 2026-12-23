package com.magicalathlete.p2p.ar

import org.junit.Assert.assertEquals
import org.junit.Test

class ArPoseTransformTest {
    @Test
    fun runnerUpAxisFollowsOutwardBoardNormal() {
        // Frontal marker pose after the corrected 180-degree Z board-frame
        // conversion: the marker's +Z normal points toward the camera.
        val matrix = ArPoseTransform.toOpenGlModelMatrix(
            quaternion = doubleArrayOf(0.0, 1.0, 0.0, 0.0),
            tx = 0.1,
            ty = 0.2,
            tz = 0.5
        )

        // Column 1 is the transformed GLB local +Y axis (the board top normal).
        assertEquals(0f, matrix[4], 0.000001f)
        assertEquals(0f, matrix[5], 0.000001f)
        assertEquals(1f, matrix[6], 0.000001f)

        // Translation follows the OpenCV -> OpenGL camera convention.
        assertEquals(0.1f, matrix[12], 0.000001f)
        assertEquals(-0.2f, matrix[13], 0.000001f)
        assertEquals(-0.5f, matrix[14], 0.000001f)

        // A valid rigid rotation must remain right-handed (determinant +1).
        val determinant =
            matrix[0] * (matrix[5] * matrix[10] - matrix[9] * matrix[6]) -
            matrix[4] * (matrix[1] * matrix[10] - matrix[2] * matrix[9]) +
            matrix[8] * (matrix[1] * matrix[6] - matrix[2] * matrix[5])
        assertEquals(1f, determinant, 0.000001f)
    }
}
