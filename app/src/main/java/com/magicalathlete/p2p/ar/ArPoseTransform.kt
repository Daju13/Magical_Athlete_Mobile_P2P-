package com.magicalathlete.p2p.ar

/**
 * Converts the accepted OpenCV pose into an OpenGL camera-space model matrix.
 *
 * OpenCV camera coordinates: +X right, +Y down, +Z forward.
 * OpenGL camera coordinates: +X right, +Y up, -Z forward.
 *
 * The marker pose quaternion is the corrected board-frame orientation:
 * marker +Y points down the printed face and marker +Z points outward toward
 * the camera. The board GLB uses local +Y as its top-face normal.
 */
internal object ArPoseTransform {
    /**
     * Converts OpenCV's marker frame (+Y up, +Z outward) to the board frame
     * (+Y down, +Z outward). The 180-degree Z rotation flips X and Y together,
     * preserving a right-handed coordinate system.
     */
    fun correctAprilTagBoardRotation(rawRotation: Array<DoubleArray>): Array<DoubleArray> {
        require(rawRotation.size == 3 && rawRotation.all { it.size == 3 })
        return Array(3) { row ->
            doubleArrayOf(-rawRotation[row][0], -rawRotation[row][1], rawRotation[row][2])
        }
    }

    fun toOpenGlModelMatrix(
        quaternion: DoubleArray,
        tx: Double,
        ty: Double,
        tz: Double
    ): FloatArray {
        require(quaternion.size == 4)
        val x = quaternion[0]
        val y = quaternion[1]
        val z = quaternion[2]
        val w = quaternion[3]

        // Rotation matrix from the normalized app-frame quaternion.
        val r00 = 1.0 - 2.0 * (y * y + z * z)
        val r01 = 2.0 * (x * y - z * w)
        val r02 = 2.0 * (x * z + y * w)
        val r10 = 2.0 * (x * y + z * w)
        val r11 = 1.0 - 2.0 * (x * x + z * z)
        val r12 = 2.0 * (y * z - x * w)
        val r20 = 2.0 * (x * z - y * w)
        val r21 = 2.0 * (y * z + x * w)
        val r22 = 1.0 - 2.0 * (x * x + y * y)

        // GLB local axes -> corrected board axes:
        // local +X -> marker -X; local +Y -> marker +Z (outward);
        // local +Z -> marker +Y (down the printed face).
        // This is a proper rotation. Then convert OpenCV camera coordinates
        // (+X right, +Y down, +Z forward) to OpenGL (+X right, +Y up, -Z forward).
        val c0x = -r00
        val c0y = r10
        val c0z = r20

        val c1x = r02
        val c1y = -r12
        val c1z = -r22

        val c2x = r01
        val c2y = -r11
        val c2z = -r21

        val result = FloatArray(16)
        // Column-major OpenGL matrix.
        result[0] = c0x.toFloat()
        result[1] = c0y.toFloat()
        result[2] = c0z.toFloat()
        result[3] = 0f

        result[4] = c1x.toFloat()
        result[5] = c1y.toFloat()
        result[6] = c1z.toFloat()
        result[7] = 0f

        result[8] = c2x.toFloat()
        result[9] = c2y.toFloat()
        result[10] = c2z.toFloat()
        result[11] = 0f

        result[12] = tx.toFloat()
        result[13] = (-ty).toFloat()
        result[14] = (-tz).toFloat()
        result[15] = 1f
        return result
    }
}
