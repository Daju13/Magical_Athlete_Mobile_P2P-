package com.magicalathlete.p2p.ar

/**
 * Converts the raw OpenCV AprilTag pose into the canonical GLB board frame.
 *
 * Canonical board/asset frame (right-handed):
 *   +X = right across the printed board
 *   +Y = outward from the board surface (surface normal)
 *   +Z = forward along the route (toward the printed bottom in this board layout)
 *
 * OpenCV camera frame: +X right, +Y down, +Z forward.
 * OpenGL camera frame: +X right, +Y up, -Z forward.
 */
internal object ArPoseTransform {
    /**
     * OpenFTC/libapriltag supplies image corners counter-clockwise starting at
     * the tag's bottom-left: BL, BR, TR, TL. SOLVEPNP_IPPE_SQUARE requires
     * TL, TR, BR, BL to correspond to object points
     * (-s/2,+s/2), (+s/2,+s/2), (+s/2,-s/2), (-s/2,-s/2).
     *
     * Reversing the detector's cyclic order preserves physical corner identity
     * and gives IPPE_SQUARE the exact required correspondence. No image-space
     * sorting or temporal corner guessing is involved.
     */
    fun aprilTagCornersToIppeSquareOrder(corners: List<org.opencv.core.Point>): List<org.opencv.core.Point> {
        require(corners.size == 4) { "AprilTag pose requires exactly four corners" }
        return listOf(corners[3], corners[2], corners[1], corners[0])
    }

    /**
     * Maps the canonical board basis into the AprilTag object basis.
     *
     * AprilTag object basis: +X right, +Y toward printed top, +Z outward.
     * Board basis:           +X right, +Y outward, +Z route-forward (printed bottom).
     *
     * This is one proper +90 degree X rotation, not a reflection.
     */
    fun markerToBoardRotation(rawRotation: Array<DoubleArray>): Array<DoubleArray> {
        require(rawRotation.size == 3 && rawRotation.all { it.size == 3 })
        // Columns are canonical board axes expressed in AprilTag coordinates:
        // board +X -> marker +X; board +Y -> marker +Z; board +Z -> marker -Y.
        val boardToMarker = arrayOf(
            doubleArrayOf(1.0, 0.0, 0.0),
            doubleArrayOf(0.0, 0.0, -1.0),
            doubleArrayOf(0.0, 1.0, 0.0)
        )
        return Array(3) { row ->
            DoubleArray(3) { col ->
                (0..2).sumOf { k -> rawRotation[row][k] * boardToMarker[k][col] }
            }
        }
    }

    /**
     * Builds camera-from-board in OpenGL camera coordinates.
     * Input quaternion represents camera-from-canonical-board in OpenCV camera
     * coordinates. The only camera convention conversion is C=diag(1,-1,-1),
     * a proper 180 degree rotation about camera X.
     */
    fun toOpenGlModelMatrix(
        quaternion: DoubleArray,
        tx: Double,
        ty: Double,
        tz: Double
    ): FloatArray {
        require(quaternion.size == 4)
        val norm = kotlin.math.sqrt(quaternion.sumOf { it * it }).coerceAtLeast(1e-12)
        val x = quaternion[0] / norm
        val y = quaternion[1] / norm
        val z = quaternion[2] / norm
        val w = quaternion[3] / norm

        val r00 = 1.0 - 2.0 * (y * y + z * z)
        val r01 = 2.0 * (x * y - z * w)
        val r02 = 2.0 * (x * z + y * w)
        val r10 = 2.0 * (x * y + z * w)
        val r11 = 1.0 - 2.0 * (x * x + z * z)
        val r12 = 2.0 * (y * z - x * w)
        val r20 = 2.0 * (x * z - y * w)
        val r21 = 2.0 * (y * z + x * w)
        val r22 = 1.0 - 2.0 * (x * x + y * y)

        // Left-multiply by OpenCV-camera -> OpenGL-camera C=diag(1,-1,-1).
        val result = FloatArray(16)
        result[0] = r00.toFloat()
        result[1] = (-r10).toFloat()
        result[2] = (-r20).toFloat()
        result[3] = 0f
        result[4] = r01.toFloat()
        result[5] = (-r11).toFloat()
        result[6] = (-r21).toFloat()
        result[7] = 0f
        result[8] = r02.toFloat()
        result[9] = (-r12).toFloat()
        result[10] = (-r22).toFloat()
        result[11] = 0f
        result[12] = tx.toFloat()
        result[13] = (-ty).toFloat()
        result[14] = (-tz).toFloat()
        result[15] = 1f
        return result
    }
}
