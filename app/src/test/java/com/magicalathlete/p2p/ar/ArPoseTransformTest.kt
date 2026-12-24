package com.magicalathlete.p2p.ar

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.sqrt

class ArPoseTransformTest {
    @Test
    fun aprilTagCornersAreReorderedToIppeSquareObjectPointOrder() {
        // Detector order is BL, BR, TR, TL. IPPE_SQUARE object points are
        // TL, TR, BR, BL. Use distinct coordinates to verify identity exactly.
        val detectorCorners = listOf(
            org.opencv.core.Point(10.0, 90.0),  // BL
            org.opencv.core.Point(90.0, 90.0),  // BR
            org.opencv.core.Point(90.0, 10.0),  // TR
            org.opencv.core.Point(10.0, 10.0)   // TL
        )

        val ordered = ArPoseTransform.aprilTagCornersToIppeSquareOrder(detectorCorners)

        assertEquals(detectorCorners[3], ordered[0]) // TL
        assertEquals(detectorCorners[2], ordered[1]) // TR
        assertEquals(detectorCorners[1], ordered[2]) // BR
        assertEquals(detectorCorners[0], ordered[3]) // BL
    }

    @Test
    fun markerBasisMapsToCanonicalBoardAxesWithoutReflection() {
        // Frontal AprilTag pose: marker +X is camera-right, marker +Y is
        // camera-up on the print, and marker +Z points toward the camera.
        val frontalMarkerRotation = arrayOf(
            doubleArrayOf(1.0, 0.0, 0.0),
            doubleArrayOf(0.0, -1.0, 0.0),
            doubleArrayOf(0.0, 0.0, -1.0)
        )

        val board = ArPoseTransform.markerToBoardRotation(frontalMarkerRotation)

        // Canonical board +X -> camera +X.
        assertEquals(1.0, board[0][0], 1e-6)
        assertEquals(0.0, board[1][0], 1e-6)
        assertEquals(0.0, board[2][0], 1e-6)

        // Canonical board +Y (outward normal) -> camera -Z.
        assertEquals(0.0, board[0][1], 1e-6)
        assertEquals(0.0, board[1][1], 1e-6)
        assertEquals(-1.0, board[2][1], 1e-6)

        // Canonical board +Z (route-forward, printed bottom) -> camera -Y.
        assertEquals(0.0, board[0][2], 1e-6)
        assertEquals(1.0, board[1][2], 1e-6)
        assertEquals(0.0, board[2][2], 1e-6)

        val determinant =
            board[0][0] * (board[1][1] * board[2][2] - board[1][2] * board[2][1]) -
            board[0][1] * (board[1][0] * board[2][2] - board[1][2] * board[2][0]) +
            board[0][2] * (board[1][0] * board[2][1] - board[1][1] * board[2][0])
        assertEquals(1.0, determinant, 1e-6)
    }

    @Test
    fun canonicalBoardAxesMapToOpenGlCameraWithOnlyCameraConventionConversion() {
        // The frontal canonical board rotation is Rx(-90 degrees).
        val half = sqrt(0.5)
        val matrix = ArPoseTransform.toOpenGlModelMatrix(
            quaternion = doubleArrayOf(-half, 0.0, 0.0, half),
            tx = 0.1,
            ty = 0.2,
            tz = 0.5
        )

        // Board +X remains screen-right.
        assertEquals(1f, matrix[0], 1e-6f)
        assertEquals(0f, matrix[1], 1e-6f)
        assertEquals(0f, matrix[2], 1e-6f)

        // Board +Y is the outward normal, toward the OpenGL camera (+Z).
        assertEquals(0f, matrix[4], 1e-6f)
        assertEquals(0f, matrix[5], 1e-6f)
        assertEquals(1f, matrix[6], 1e-6f)

        // Board +Z is route-forward (toward printed bottom), screen-down (+Y in GL camera).
        assertEquals(0f, matrix[8], 1e-6f)
        assertEquals(-1f, matrix[9], 1e-6f)
        assertEquals(0f, matrix[10], 1e-6f)

        assertEquals(0.1f, matrix[12], 1e-6f)
        assertEquals(-0.2f, matrix[13], 1e-6f)
        assertEquals(-0.5f, matrix[14], 1e-6f)

        val determinant =
            matrix[0] * (matrix[5] * matrix[10] - matrix[9] * matrix[6]) -
            matrix[4] * (matrix[1] * matrix[10] - matrix[2] * matrix[5]) +
            matrix[8] * (matrix[1] * matrix[6] - matrix[2] * matrix[5])
        assertEquals(1f, determinant, 1e-6f)
    }
}
